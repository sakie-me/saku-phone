package app.sakixi.telephone

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.graphics.RectF
import app.sakixi.Accessible
import app.sakixi.Couleurs
import app.sakixi.Zone
import kotlin.math.abs

/**
 * Clavier d'appel : le numéro en grand, les touches 1-9 * 0 #, le bouton d'appel vert et l'effacement.
 * Appui long sur 0 = "+", appui long sur l'effacement = tout effacer.
 */
/** Couleurs d'appel (piste D) : vert et rouge sourds, partagés avec l'écran d'appel. */
const val VERT_APPEL = 0xFF3F6B52.toInt()
const val ROUGE_APPEL = 0xFF992E31.toInt()   // = rouge laque de la palette

@SuppressLint("ViewConstructor")
class Clavier(
    ctx: Context,
    mono: Typeface,
    monoLeger: Typeface,
    private val appeler: (String) -> Unit,
    private val messagerie: () -> Unit,
) : View(ctx) {
    private fun dp(v: Float) = v * resources.displayMetrics.density
    /** Taille de texte qui suit le réglage d'Android, plafonnée à +30 % (voir TexteSysteme). */
    private fun sp(v: Float) = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, v, resources.displayMetrics)

    var numero = ""
        set(v) { field = v; suggerer(); invalidate() }

    // ---- Suggestions : les contacts dont un numéro contient ce qui est tapé (dès 2 chiffres).
    // Elles occupent le vide au-dessus du numéro. Un toucher REMPLIT le numéro, il n'appelle jamais.
    private data class Fiche(val nom: String, val numero: String, val chiffres: List<String>)
    private var annuaire: List<Fiche>? = null
    private var suggestions = listOf<Fiche>()

    private val pays by lazy { Indicatifs.pays(context) }
    private fun formes(n: String) = Indicatifs.formes(n, pays)

    private fun charger() {
        if (annuaire != null || context.checkSelfPermission(android.Manifest.permission.READ_CONTACTS) != android.content.pm.PackageManager.PERMISSION_GRANTED) return
        annuaire = emptyList()
        Thread {
            val l = mutableListOf<Fiche>()
            runCatching {
                context.contentResolver.query(
                    android.provider.ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                    arrayOf(android.provider.ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, android.provider.ContactsContract.CommonDataKinds.Phone.NUMBER),
                    null, null, null,
                )?.use { c -> while (c.moveToNext()) {
                    val nom = c.getString(0) ?: continue; val n = c.getString(1) ?: continue
                    l += Fiche(nom, n, formes(n))
                } }
            }
            val vus = HashSet<String>()
            val propre = l.filter { vus.add(it.nom + "|" + it.chiffres.last().takeLast(9)) }
            post { annuaire = propre; suggerer(); invalidate() }
        }.start()
    }

    private fun suggerer() {
        if (numero.count { it.isDigit() } < 2) { suggestions = emptyList(); return }
        charger()
        val a = annuaire ?: return
        // Ce qui est tapé, sous toutes ses formes ("0485" = "485" = "32485"), comparé à toutes celles du contact.
        val tape = formes(numero)
        fun debut(f: Fiche) = f.chiffres.any { c -> tape.any { c.startsWith(it) } }
        // Dès 4 chiffres, aussi ceux qui le contiennent ailleurs (on retient souvent la fin d'un numéro).
        val milieu = tape.filter { it.length >= 4 }
        suggestions = (a.filter(::debut) +
            a.filter { f -> !debut(f) && f.chiffres.any { c -> milieu.any { c.contains(it) } } }).take(3)
    }

    private val pSugNom = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = dp(20f); color = Couleurs.BLANC }
    private val pSugNum = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = sp(13f); letterSpacing = 0.04f; color = Couleurs.GRIS }
    private val hSug = dp(60f)
    private val basSug get() = yNumero - dp(44f)          // la dernière suggestion juste au-dessus du numéro
    private fun hautSug(i: Int) = basSug - (suggestions.size - i) * hSug

    private val marge = dp(28f)
    private val touches = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "*", "0", "#")
    private val lettres = listOf(context.getString(R.string.cl_messagerie), "ABC", "DEF", "GHI", "JKL", "MNO", "PQRS", "TUV", "WXYZ", "", "+", "")
    init { pSugNomInit(mono, monoLeger) }
    private fun pSugNomInit(mono: Typeface, monoLeger: Typeface) { pSugNom.typeface = monoLeger; pSugNum.typeface = mono }
    private val pNumero = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = monoLeger; textSize = dp(34f); letterSpacing = 0.04f; color = Couleurs.BLANC }
    private val pIndice = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = mono; textSize = sp(18f); letterSpacing = 0.06f; color = Couleurs.DISCRET }
    private val pTouche = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = monoLeger; textSize = dp(30f); textAlign = Paint.Align.CENTER; color = Couleurs.BLANC }
    private val pLettres = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = mono; textSize = sp(10f); letterSpacing = 0.14f; textAlign = Paint.Align.CENTER; color = Couleurs.DISCRET }
    private val pEffacer = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = dp(1.5f); color = Couleurs.GRIS; strokeJoin = Paint.Join.MITER }
    private val pAppui = Paint().apply { color = Couleurs.SANG }

    // Géométrie : tout est ancré en BAS de l'écran, à portée du pouce.
    // De bas en haut : rangée d'appel (vide · APPEL · effacer), 4 rangées de touches, puis le numéro.
    // Petit écran : le numéro remontait sous les onglets. Les touches s'aplatissent
    // juste assez pour que le numéro reste sous la ligne 170 dp (là où commencent les contacts et les récents).
    private val hTouche get() = minOf(dp(78f), (yAppel - rayonAppel - dp(14f) - dp(36f) - dp(170f)) / 4f)
    private val lTouche get() = (width - 2 * marge) / 3f
    private val rayonAppel = dp(42f)            
    private val yAppel get() = height - dp(40f) - dp(52f)            // centre du bouton d'appel (au-dessus de la barre de gestes)
    private val hautGrille get() = yAppel - rayonAppel - dp(14f) - 4 * hTouche
    private val yNumero get() = hautGrille - dp(36f)
    private val xAppel get() = width / 2f
    private val xEffacer get() = marge + 2.5f * lTouche             // sous le #
    // Vert d'appel ÉTEINT, en carré  : le code vert/rouge est universel,
    // mais un vert vif type Spotify jurait avec la palette. Même forme carrée que les tuiles.
    private val pVert = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = VERT_APPEL }
    private val pBlanc = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Couleurs.BLANC }

    private var appuyee = -1          // 0..11 touches, 12 = APPELER, 13 = effacer, 20+ = suggestion
    private var longFait = false
    private val appuiLong = Runnable {
        when (appuyee) {
            // 1 tenu = messagerie vocale (le "1" posé au départ est retiré)
            0 -> { numero = numero.dropLast(1); longFait = true; performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); messagerie() }
            10 -> { numero = numero.dropLast(1) + "+"; longFait = true; performHapticFeedback(HapticFeedbackConstants.LONG_PRESS) }
            13 -> { numero = ""; longFait = true; performHapticFeedback(HapticFeedbackConstants.LONG_PRESS) }
        }
    }

    private fun zone(x: Float, y: Float): Int {
        for (i in suggestions.indices) if (y >= hautSug(i) && y < hautSug(i) + hSug && x >= marge - dp(8f) && x < width - marge) return 20 + i
        if (y >= hautGrille && y < hautGrille + 4 * hTouche && x >= marge && x < width - marge) {
            val col = ((x - marge) / lTouche).toInt().coerceIn(0, 2)
            val lig = ((y - hautGrille) / hTouche).toInt().coerceIn(0, 3)
            return lig * 3 + col
        }
        if (abs(y - yAppel) < rayonAppel + dp(10f)) {
            if (abs(x - xAppel) < rayonAppel + dp(14f)) return 12
            if (numero.isNotEmpty() && abs(x - xEffacer) < lTouche / 2f) return 13
        }
        return -1
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                appuyee = zone(e.x, e.y); longFait = false
                if (appuyee in 0..11) {
                    // Le chiffre s'inscrit dès le doigt posé (réactivité), comme tous les claviers d'appel.
                    numero += touches[appuyee]     // (0 tenu : il devient "+")
                    performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                }
                if (appuyee == 0 || appuyee == 10 || appuyee == 13) postDelayed(appuiLong, ViewConfiguration.getLongPressTimeout().toLong())
                invalidate()
            }
            MotionEvent.ACTION_UP -> {
                removeCallbacks(appuiLong)
                when {
                    appuyee == 12 && zone(e.x, e.y) == 12 && numero.isNotEmpty() -> appeler(numero)
                    appuyee >= 20 && zone(e.x, e.y) == appuyee -> {
                        suggestions.getOrNull(appuyee - 20)?.let { numero = it.numero.filter { ch -> ch.isDigit() || ch == '+' } }
                        performHapticFeedback(HapticFeedbackConstants.SEGMENT_TICK)
                    }
                    appuyee == 13 && !longFait && zone(e.x, e.y) == 13 -> { numero = numero.dropLast(1); performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP) }
                }
                appuyee = -1; invalidate()
            }
            MotionEvent.ACTION_CANCEL -> { removeCallbacks(appuiLong); appuyee = -1; invalidate() }
        }
        return true
    }

    // --- Lecteur d'écran (TalkBack) : description en coulisse, rien ne change à l'écran.
    private fun chiffresParles(n: String) = n.map { if (it == '+') context.getString(R.string.cl_plus) else it.toString() }.joinToString(" ")
    private fun zonesAccessibles(): List<Zone> = buildList {
        add(Zone(RectF(marge, yNumero - dp(40f), width - marge, yNumero + dp(12f)), if (numero.isEmpty()) context.getString(R.string.cl_vide) else context.getString(R.string.cl_numero_parle, chiffresParles(numero))))
        for ((i, f) in suggestions.withIndex()) {
            add(Zone(RectF(marge - dp(8f), hautSug(i), width - marge, hautSug(i) + hSug), context.getString(R.string.cl_suggestion, f.nom, chiffresParles(f.numero.filter { it.isDigit() || it == '+' })),
                toucher = { numero = f.numero.filter { ch -> ch.isDigit() || ch == '+' }; acces.annoncer(context.getString(R.string.cl_numero_de, f.nom)) }))
        }
        for (i in 0 until 12) {
            val x = marge + (i % 3) * lTouche; val y = hautGrille + (i / 3) * hTouche
            val nom = when (touches[i]) { "*" -> context.getString(R.string.cl_etoile); "#" -> context.getString(R.string.cl_diese); else -> touches[i] }
            add(Zone(RectF(x, y, x + lTouche, y + hTouche), nom,
                toucher = { numero += touches[i] },
                appuiLong = when (i) { 0 -> ({ messagerie() }); 10 -> ({ numero += "+" }); else -> null },
                nomAppuiLong = when (i) { 0 -> context.getString(R.string.cl_messagerie_parle); 10 -> context.getString(R.string.cl_plus_parle); else -> null }))
        }
        add(Zone(RectF(xAppel - rayonAppel, yAppel - rayonAppel, xAppel + rayonAppel, yAppel + rayonAppel), context.getString(R.string.cl_appeler_parle),
            toucher = if (numero.isNotEmpty()) ({ appeler(numero) }) else null))
        if (numero.isNotEmpty()) add(Zone(RectF(xEffacer - lTouche / 2f, yAppel - rayonAppel, xEffacer + lTouche / 2f, yAppel + rayonAppel), context.getString(R.string.cl_effacer_parle),
            toucher = { numero = numero.dropLast(1) }, appuiLong = { numero = "" }, nomAppuiLong = context.getString(R.string.cl_tout_effacer_parle)))
    }
    private val acces = Accessible(this, ::zonesAccessibles)
    override fun getAccessibilityNodeProvider() = acces
    override fun dispatchHoverEvent(e: MotionEvent) = acces.survol(e) || super.dispatchHoverEvent(e)

    override fun onDraw(c: Canvas) {
        acces.dessine()
        c.drawColor(Couleurs.FOND)
        // Numéro (raccourci par la gauche s'il est trop long : on voit toujours la fin tapée)
        if (numero.isEmpty()) c.drawText(context.getString(R.string.cl_numero), marge, yNumero, pIndice)
        else {
            val place = width - 2 * marge
            var t = numero
            while (pNumero.measureText(t) > place && t.length > 1) t = t.drop(1)
            if (t.length < numero.length) t = "…" + t.drop(1)
            c.drawText(t, marge, yNumero, pNumero)
        }
        // Suggestions : nom en grand, numéro en gris, les chiffres tapés soulignés de rouge
        for ((i, f) in suggestions.withIndex()) {
            val y = hautSug(i)
            if (appuyee == 20 + i) c.drawRect(marge - dp(8f), y + dp(4f), width - marge + dp(8f), y + hSug - dp(4f), pAppui)
            var nom = f.nom
            while (pSugNom.measureText(nom) > width - 2 * marge && nom.length > 2) nom = nom.dropLast(2) + "…"
            c.drawText(nom, marge, y + dp(27f), pSugNom)
            val lisible = Repertoire.lisible(context, f.numero)
            c.drawText(lisible, marge, y + dp(47f), pSugNum)
        }
        // Touches
        for (i in 0 until 12) {
            val col = i % 3; val lig = i / 3
            val x = marge + col * lTouche; val y = hautGrille + lig * hTouche
            if (i == appuyee) c.drawRect(x + dp(4f), y + dp(4f), x + lTouche - dp(4f), y + hTouche - dp(4f), pAppui)
            val cx = x + lTouche / 2f
            c.drawText(touches[i], cx, y + hTouche / 2f + dp(6f), pTouche)
            if (lettres[i].isNotEmpty()) c.drawText(lettres[i], cx, y + hTouche / 2f + dp(24f), pLettres)
        }
        // Bouton d'appel : carré vert éteint, combiné blanc. Atténué tant qu'il n'y a pas de numéro.
        val actif = numero.isNotEmpty()
        val k = if (appuyee == 12 && actif) 0.94f else 1f            // s'enfonce sous le doigt
        pVert.alpha = if (actif) 255 else 90
        val r = rayonAppel * k
        c.drawRect(xAppel - r, yAppel - r, xAppel + r, yAppel + r, pVert)
        pBlanc.alpha = if (actif) 255 else 140
        dessinerCombine(c, xAppel, yAppel, dp(30f) * k)
        // Effacer, sous le # : flèche-étiquette au trait fin
        if (actif) {
            val cx = xEffacer; val cy = yAppel
            pEffacer.color = if (appuyee == 13) Couleurs.BLANC else Couleurs.GRIS
            val chemin = android.graphics.Path().apply {
                moveTo(cx - dp(14f), cy); lineTo(cx - dp(7f), cy - dp(9f)); lineTo(cx + dp(12f), cy - dp(9f))
                lineTo(cx + dp(12f), cy + dp(9f)); lineTo(cx - dp(7f), cy + dp(9f)); close()
                moveTo(cx - dp(1f), cy - dp(4f)); lineTo(cx + dp(7f), cy + dp(4f))
                moveTo(cx + dp(7f), cy - dp(4f)); lineTo(cx - dp(1f), cy + dp(4f))
            }
            c.drawPath(chemin, pEffacer)
        }
    }

    /** Le combiné téléphonique classique (forme de l'icône Material "call", Apache 2.0), taille t, centré. */
    private fun dessinerCombine(c: Canvas, cx: Float, cy: Float, t: Float) {
        val k = t / 24f
        val ox = cx - 12f * k; val oy = cy - 12f * k
        fun X(v: Float) = ox + v * k
        fun Y(v: Float) = oy + v * k
        val p = android.graphics.Path().apply {
            moveTo(X(6.62f), Y(10.79f))
            cubicTo(X(8.06f), Y(13.62f), X(10.38f), Y(15.93f), X(13.21f), Y(17.38f))
            lineTo(X(15.41f), Y(15.18f))
            cubicTo(X(15.68f), Y(14.91f), X(16.08f), Y(14.82f), X(16.43f), Y(14.94f))
            cubicTo(X(17.55f), Y(15.31f), X(18.76f), Y(15.51f), X(20f), Y(15.51f))
            cubicTo(X(20.55f), Y(15.51f), X(21f), Y(15.96f), X(21f), Y(16.51f))
            lineTo(X(21f), Y(20f))
            cubicTo(X(21f), Y(20.55f), X(20.55f), Y(21f), X(20f), Y(21f))
            cubicTo(X(10.61f), Y(21f), X(3f), Y(13.39f), X(3f), Y(4f))
            cubicTo(X(3f), Y(3.45f), X(3.45f), Y(3f), X(4f), Y(3f))
            lineTo(X(7.5f), Y(3f))
            cubicTo(X(8.05f), Y(3f), X(8.5f), Y(3.45f), X(8.5f), Y(4f))
            cubicTo(X(8.5f), Y(5.25f), X(8.7f), Y(6.45f), X(9.07f), Y(7.57f))
            cubicTo(X(9.18f), Y(7.92f), X(9.1f), Y(8.31f), X(8.82f), Y(8.59f))
            close()
        }
        c.drawPath(p, pBlanc)
    }
}
