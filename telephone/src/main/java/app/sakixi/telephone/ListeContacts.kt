package app.sakixi.telephone

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.graphics.RectF
import app.sakixi.Accessible
import app.sakixi.Couleurs
import app.sakixi.Zone
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.sin

/**
 * La liste des contacts, avec la ROUE UNIQUE du lanceur, mais des LETTRES sur le tambour.
 * Un seul état : la position de la liste (defil). La ligne de lecture est en haut de la liste
 *. Le tambour affiche la lettre du contact lu ;
 * tourner le tambour avance d'une lettre par cran, faire défiler la liste avance d'un contact.
 *
 * Note : la physique est reprise du lanceur (Accueil.kt). À mettre en commun quand les deux seront
 * stabilisés, pour ne pas toucher au lanceur validé en plein chantier.
 */
@SuppressLint("ViewConstructor")
class ListeContacts(
    ctx: Context,
    private val mono: Typeface,
    private val ouvrir: (Contact) -> Unit,
) : View(ctx) {

    private fun dp(v: Float) = v * resources.displayMetrics.density
    /** Taille de texte qui suit le réglage d'Android, plafonnée à +30 % (voir TexteSysteme). */
    private fun sp(v: Float) = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, v, resources.displayMetrics)

    var contacts: List<Contact> = emptyList()
        set(v) {
            field = v
            groupes = v.indices.groupBy { v[it].lettre }.map { (l, ix) -> Groupe(l, ix.first(), ix.size) }
            arreter()
            defil = defil.coerceIn(0f, defilMax)
            derniereSelection = selection
            invalidate()
        }
    /** Texte à la place de la liste (pas d'autorisation, aucun contact). Toucher = action. */
    var vide: String? = null
        set(v) { field = v; invalidate() }
    var toucherVide: () -> Unit = {}
    /** Tirer la liste vers le bas quand elle est déjà tout en haut : ouvre la recherche (même geste que l'accueil). */
    var ouvrirRecherche: () -> Unit = {}
    /** Lien discret en haut à droite, au-dessus de la liste (« + NOUVEAU »). */
    var lien: String? = null
        set(v) { field = v; invalidate() }
    var surLien: () -> Unit = {}
    private var surLe = false
    private val pLien by lazy { android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        typeface = mono; textSize = sp(11f); letterSpacing = 0.12f; color = Couleurs.GRIS; textAlign = android.graphics.Paint.Align.RIGHT } }
    private var rechercheLancee = false

    private class Groupe(val lettre: String, val debut: Int, val taille: Int)
    private var groupes = listOf<Groupe>()

    // --- Pinceaux
    private val pTitre = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = mono; textSize = sp(12f); letterSpacing = 0.12f }
    private val pLettre = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = mono; textSize = sp(14f) }
    private val pNom = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = mono; textSize = sp(18f); letterSpacing = 0.06f }
    private val pAppui = Paint().apply { color = Couleurs.SANG }
    private val pTambour = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = mono; textAlign = Paint.Align.CENTER }
    private val pBarre = Paint().apply { color = Couleurs.LAQUE; strokeWidth = dp(1.5f) }
    private val pTrait = Paint().apply { color = Couleurs.LAQUE }

    // --- Géométrie
    private val marge = dp(28f)
    private var hautListe = 0f
    private var basListe = 0f
    private val hLigne = dp(54f)
    private var zoneTambourX = 0f
    private var centreTambourX = 0f
    private val pas = dp(46f)
    private val rayon = pas * 2.3f

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        hautListe = dp(170f)
        basListe = h - dp(40f)
        zoneTambourX = w - dp(120f)
        centreTambourX = w - dp(58f)
        defil = defil.coerceIn(0f, defilMax)
    }

    // --- L'état unique
    private var defil = 0f
    private val n get() = contacts.size
    private val defilMax get() = hLigne * maxOf(0, n - 1)
    private val defilMaxListe get() = maxOf(0f, hLigne * n - (basListe - hautListe))
    private val defilReel get() = when {
        defil < 0f -> defil
        defil > defilMax -> minOf(defilMax, defilMaxListe) + (defil - defilMax)
        else -> minOf(defil, defilMaxListe)
    }
    private val yLecture get() = hautListe + (defil - defilReel) + hLigne / 2f
    val selection get() = Math.round(defil / hLigne).coerceIn(0, maxOf(0, n - 1))
    private fun groupeDe(i: Int) = groupes.indexOfLast { it.debut <= i }.coerceAtLeast(0)

    /**
     * Position du tambour (en crans de lettre) tirée de la liste : la lettre reste centrée pendant tout
     * son groupe, et roule vers la suivante pendant que la dernière ligne du groupe passe la ligne de lecture.
     */
    private fun crans(): Float {
        if (groupes.isEmpty()) return 0f
        val x = defil / hLigne
        val xc = x.coerceIn(0f, (n - 1).toFloat())
        val g = groupeDe(floor(xc).toInt())
        val gr = groupes[g]
        return g + maxOf(0f, xc - (gr.debut + gr.taille - 1)) + (x - xc)
    }
    private var tambourEnMain = false
    private var cransMain = 0f        // position du tambour pendant qu'on le tourne au doigt
    private var cransAffiches = 0f
    private var lisser = false    // ce qui est dessiné : suit la cible en douceur (pas de saut au lâcher)

    private var derniereSelection = 0
    private var dernierTic = 0L

    // --- Physique (reprise du lanceur)
    private var vitesse = 0f
    private var lancee = false
    private var dernierPas = 0L
    private var cible = Float.NaN
    private val FROTTEMENT = 2.2f
    private val OMEGA = 22f
    private val OMEGA_CALAGE = 14f
    private val VITESSE_CALAGE get() = dp(380f)

    private fun lancer(v: Float) { vitesse = v; cible = Float.NaN; lancee = true; dernierPas = System.nanoTime(); postInvalidateOnAnimation() }
    private fun arreter() { lancee = false; vitesse = 0f; cible = Float.NaN }
    private fun allerA(i: Int) {
        vitesse = 0f; cible = (i * hLigne).coerceIn(0f, defilMax); lancee = true; dernierPas = System.nanoTime()
        postInvalidateOnAnimation()
    }
    private fun ressort(vers: Float, omega: Float, dt: Float) {
        val x = defil - vers
        vitesse += (-omega * omega * x - 2f * omega * vitesse) * dt
        defil += vitesse * dt
        if (abs(defil - vers) < 0.5f && abs(vitesse) < 15f) { defil = vers; arreter() }
    }
    private fun avancer() {
        val now = System.nanoTime()
        val dt = ((now - dernierPas) / 1e9f).coerceIn(0f, 0.033f)
        dernierPas = now
        val bord = when { defil < 0f -> 0f; defil > defilMax -> defilMax; else -> Float.NaN }
        if (!bord.isNaN()) { cible = Float.NaN; ressort(bord, OMEGA, dt); return }
        if (cible.isNaN()) {
            if (abs(vitesse) > VITESSE_CALAGE) { vitesse *= exp(-FROTTEMENT * dt); defil += vitesse * dt; return }
            cible = (Math.round((defil + vitesse / FROTTEMENT) / hLigne) * hLigne).coerceIn(0f, defilMax)
        }
        ressort(cible, OMEGA_CALAGE, dt)
    }
    private fun verifierTic() {
        val s = selection
        if (s != derniereSelection) {
            derniereSelection = s
            val now = System.currentTimeMillis()
            if (now - dernierTic > 28) { dernierTic = now; performHapticFeedback(HapticFeedbackConstants.SEGMENT_FREQUENT_TICK) }
        }
    }

    override fun computeScroll() {
        if (lancee) { avancer(); verifierTic(); postInvalidateOnAnimation() }
        val vise = if (tambourEnMain) cransMain else crans()
        if (abs(vise - cransAffiches) > 0.002f) {
            // Collé au doigt et à la liste ; en douceur seulement juste après avoir lâché le tambour.
            cransAffiches += (vise - cransAffiches) * if (lisser && !tambourEnMain) 0.3f else 1f
            postInvalidateOnAnimation()
        } else { cransAffiches = vise; lisser = false }
    }

    // --- Doigt (un seul suivi, comme le lanceur)
    private val seuil = maxOf(ViewConfiguration.get(context).scaledTouchSlop.toFloat(), dp(10f))
    private val vitesseMin = ViewConfiguration.get(context).scaledMinimumFlingVelocity
    private var suivi: VelocityTracker? = null
    private var idDoigt = -1
    private var departX = 0f; private var departY = 0f; private var dernierY = 0f
    private var bouge = false
    private var surTambour = false
    private var defilAuDepart = 0f
    private var ligneAppuyee = -1
    private var appuiVisible = false
    private val montrerAppui = Runnable { if (!bouge && ligneAppuyee >= 0) { appuiVisible = true; invalidate() } }

    private fun ligneA(y: Float): Int {
        if (y < hautListe || y > basListe) return -1
        val i = floor((y - hautListe + defilReel) / hLigne).toInt()
        return if (i in 0 until n) i else -1
    }

    /** Tambour tourné au doigt : un cran = une lettre ; la liste parcourt le groupe en continu. */
    private fun defilDepuisCrans(c: Float): Float {
        if (groupes.isEmpty()) return 0f
        val cc = c.coerceIn(0f, (groupes.size - 1).toFloat())
        val g = floor(cc).toInt().coerceAtMost(groupes.size - 1)
        val f = cc - g
        val gr = groupes[g]
        return (gr.debut + f * gr.taille) * hLigne
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_DOWN) surLe = lien != null && e.x > width / 2f && e.y > hautListe - dp(52f) && e.y < hautListe - dp(12f)
        if (surLe) {
            if (e.actionMasked == MotionEvent.ACTION_UP) { performHapticFeedback(android.view.HapticFeedbackConstants.SEGMENT_TICK); surLien() }
            return true
        }
        if (vide != null) { if (e.actionMasked == MotionEvent.ACTION_UP) toucherVide(); return true }
        if (e.actionMasked == MotionEvent.ACTION_POINTER_DOWN) return true
        if (e.actionMasked == MotionEvent.ACTION_POINTER_UP) {
            if (e.getPointerId(e.actionIndex) == idDoigt) { idDoigt = -1; finir(); lancer(0f) }
            return true
        }
        if (e.actionMasked != MotionEvent.ACTION_DOWN && idDoigt == -1) return true
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                arreter()
                idDoigt = e.getPointerId(0)
                suivi = VelocityTracker.obtain().also { it.addMovement(e) }
                departX = e.x; departY = e.y; dernierY = e.y; bouge = false
                defilAuDepart = defil
                rechercheLancee = false
                surTambour = e.x >= zoneTambourX && e.y >= hautListe - dp(40f) && e.y <= basListe && groupes.isNotEmpty()
                if (surTambour) { tambourEnMain = true; cransMain = crans() }
                ligneAppuyee = if (!surTambour) ligneA(e.y) else -1
                appuiVisible = false
                removeCallbacks(montrerAppui)
                if (ligneAppuyee >= 0) postDelayed(montrerAppui, ViewConfiguration.getTapTimeout().toLong())   // 100 ms : le temps de savoir si on glisse
            }
            MotionEvent.ACTION_MOVE -> {
                val k = e.findPointerIndex(idDoigt)
                if (k < 0) return true
                val ex = e.getX(k); val ey = e.getY(k)
                suivi?.addMovement(e)
                if (!bouge && (abs(ex - departX) > seuil || abs(ey - departY) > seuil)) {
                    bouge = true; ligneAppuyee = -1; invalidate()
                }
                if (bouge) {
                    if (surTambour) {
                        cransMain = (cransMain + (dernierY - ey) / pas).coerceIn(-0.4f, groupes.size - 0.6f)
                        defil = defilDepuisCrans(cransMain)
                    } else {
                        val voulu = defilAuDepart + (departY - ey)
                        defil = when {
                            voulu > defilMax -> defilMax + (voulu - defilMax) * 0.3f
                            voulu < 0f -> voulu * 0.45f
                            else -> voulu
                        }
                        if (!rechercheLancee && defilAuDepart <= 1f && defil < -dp(45f) && ey - departY > abs(ex - departX) * 1.5f) {
                            rechercheLancee = true
                            performHapticFeedback(HapticFeedbackConstants.SEGMENT_TICK)
                            arreter(); defil = 0f
                            ouvrirRecherche()
                        }
                    }
                    verifierTic(); invalidate()
                }
                dernierY = ey
            }
            MotionEvent.ACTION_UP -> {
                val t = suivi
                t?.computeCurrentVelocity(1000)
                val vy = t?.yVelocity ?: 0f
                if (surTambour) {
                    if (!bouge) ouvrirSiPresent(selection)
                    else {
                        // Calage sur une lettre : celle où l'élan mènerait.
                        val elan = if (abs(vy) > vitesseMin * 2) -vy / pas * 0.18f else 0f
                        val g = Math.round(cransMain + elan).coerceIn(0, groupes.size - 1)
                        lisser = true
                        allerA(groupes[g].debut)
                    }
                } else if (rechercheLancee) {
                    defil = 0f
                } else if (bouge) {
                    lancer(if (abs(vy) > vitesseMin * 2) -vy else 0f)
                } else if (ligneAppuyee >= 0) {
                    appuiVisible = true
                    ouvrirSiPresent(ligneAppuyee)
                }
                finir()
            }
            MotionEvent.ACTION_CANCEL -> { finir(); lancer(0f) }
        }
        return true
    }

    private fun finir() {
        removeCallbacks(montrerAppui)
        tambourEnMain = false; idDoigt = -1; ligneAppuyee = -1
        suivi?.recycle(); suivi = null
        postInvalidateOnAnimation()
    }

    private fun ouvrirSiPresent(i: Int) {
        if (i in contacts.indices) ouvrir(contacts[i])
        postDelayed({ appuiVisible = false; invalidate() }, 250)
    }

    // --- Dessin
    // --- Lecteur d'écran (TalkBack) : description en coulisse, rien ne change à l'écran.
    private fun zonesAccessibles(): List<Zone> = buildList {
        lien?.let { add(Zone(RectF(width / 2f, hautListe - dp(52f), width.toFloat(), hautListe - dp(12f)), if (it.trimStart().startsWith("+")) context.getString(R.string.lc_nouveau_parle) else it, toucher = { surLien() })) }
        vide?.let { add(Zone(RectF(0f, hautListe, width.toFloat(), hautListe + hLigne), it.lowercase(java.util.Locale.FRENCH), toucher = { toucherVide() })); return@buildList }
        for (i in 0 until n) {
            val haut = hautListe + i * hLigne - defilReel
            if (haut + hLigne <= hautListe || haut >= basListe) continue
            val ct = contacts[i]
            add(Zone(RectF(0f, maxOf(haut, hautListe), zoneTambourX, minOf(haut + hLigne, basListe)),
                ct.nom + if (ct.lettre == "★") context.getString(R.string.lc_favori) else "", toucher = { ouvrir(ct) }))
        }
    }
    private val acces = Accessible(this, ::zonesAccessibles) { sens ->
        val parPage = maxOf(1, ((basListe - hautListe) / hLigne).toInt() - 1)
        val avant = selection
        val cibleI = (avant + sens * parPage).coerceIn(0, maxOf(0, n - 1))
        if (cibleI == avant) false else { allerA(cibleI); true }
    }
    override fun getAccessibilityNodeProvider() = acces
    override fun dispatchHoverEvent(e: MotionEvent) = acces.survol(e) || super.dispatchHoverEvent(e)

    override fun onDraw(c: Canvas) {
        acces.dessine()
        c.drawColor(Couleurs.FOND)
        // (L'en-tête, les onglets, est dessiné par la vue Onglets posée par-dessus.)
        lien?.let { c.drawText(it, width - marge, hautListe - dp(22f), pLien) }

        vide?.let {
            pNom.color = Couleurs.GRIS
            c.drawText(it, marge, hautListe + hLigne / 2f + dp(6f), pNom)
            return
        }

        val sel = selection
        val gSel = groupeDe(sel)
        val vue = if (appuiVisible) ligneAppuyee else -1
        val fm = pNom.fontMetrics
        c.save()
        c.clipRect(0f, hautListe, zoneTambourX, basListe)
        for (i in 0 until n) {
            val haut = hautListe + i * hLigne - defilReel
            if (haut + hLigne < hautListe || haut > basListe) continue
            if (i == vue) c.drawRect(0f, haut, zoneTambourX, haut + hLigne, pAppui)
            val base = haut + hLigne / 2f - (fm.ascent + fm.descent) / 2f
            val ct = contacts[i]
            val g = groupeDe(i)
            // La lettre : en rouge sur la ligne allumée (toujours visible), en charbon en tête des autres groupes.
            if (i == sel) {
                pLettre.color = Couleurs.SELECTION
                c.drawText(ct.lettre, marge, base, pLettre)
            } else if (groupes[g].debut == i && g != gSel) {
                pLettre.color = Couleurs.DISCRET
                c.drawText(ct.lettre, marge, base, pLettre)
            }
            pNom.color = if (i == sel || i == vue) Couleurs.BLANC else Couleurs.GRIS
            // Nom trop long : raccourci avant le tambour.
            val nom = Reglages.nomAffiche(context, ct.nom)
            val place = zoneTambourX - marge - dp(40f) - dp(8f)
            val nb = pNom.breakText(nom, true, place, null)
            val t = if (nb < nom.length) nom.take(pNom.breakText(nom, true, place - pNom.measureText("…"), null)).trimEnd() + "…" else nom
            c.drawText(t, marge + dp(40f), base, pNom)
        }
        c.restore()

        // Tambour à lettres
        val cy = yLecture
        for ((gi, gr) in groupes.withIndex()) {
            val ecart = (gi - cransAffiches) * pas
            val angle = ecart / rayon
            if (abs(angle) > 1.45f) continue
            val y = cy + rayon * sin(angle)
            val k = cos(angle)
            val centre = abs(ecart) < pas / 2f
            pTambour.textSize = dp(22f) * (0.55f + 0.45f * k)
            pTambour.color = if (centre) Couleurs.SELECTION else Couleurs.GRIS
            pTambour.alpha = if (centre) 255 else (255 * k * k * 0.8f).toInt()
            val tfm = pTambour.fontMetrics
            c.save()
            c.scale(1f, k.coerceAtLeast(0.2f), centreTambourX, y)
            c.drawText(gr.lettre, centreTambourX, y - (tfm.ascent + tfm.descent) / 2f, pTambour)
            c.restore()
        }
        if (groupes.isNotEmpty()) {
            val l = dp(13f); val eb = pas * 0.48f
            c.drawLine(centreTambourX - l, cy - eb, centreTambourX + l, cy - eb, pBarre)
            c.drawLine(centreTambourX - l, cy + eb, centreTambourX + l, cy + eb, pBarre)
        }
    }
}
