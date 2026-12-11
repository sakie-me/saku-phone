package app.sakixi.telephone

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.net.Uri
import android.provider.CallLog
import android.provider.ContactsContract
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.widget.OverScroller
import android.graphics.RectF
import app.sakixi.Accessible
import app.sakixi.Couleurs
import app.sakixi.Zone
import java.util.Calendar
import java.util.Locale
import kotlin.math.abs

/** Une ligne des appels récents : les appels successifs du même numéro et du même type sont regroupés. */
data class Recent(val numero: String, val nom: String?, val contactId: Long?, val type: Int, val date: Long, val nombre: Int, val debut: Long = date, val bloque: Boolean = false, val filtre: Boolean = false)

object JournalAppels {
    /** Les 300 derniers appels du journal d'Android, regroupés. Vide si l'accès est refusé. */
    fun lire(ctx: Context): List<Recent> {
        val bruts = ArrayList<Recent>()
        runCatching {
            ctx.contentResolver.query(
                CallLog.Calls.CONTENT_URI.buildUpon().appendQueryParameter(CallLog.Calls.LIMIT_PARAM_KEY, "300").build(),
                arrayOf(CallLog.Calls.NUMBER, CallLog.Calls.CACHED_NAME, CallLog.Calls.TYPE, CallLog.Calls.DATE, CallLog.Calls.BLOCK_REASON),
                null, null, "${CallLog.Calls.DATE} DESC",
            )?.use { c ->
                while (c.moveToNext()) bruts += Recent(c.getString(0).orEmpty(), c.getString(1)?.takeIf { it.isNotBlank() }, null, c.getInt(2), c.getLong(3), 1,
                    // Filtré par SAKIΞ (filtre des inconnus) : Android le note « bloqué par l'appli de filtrage ».
                    filtre = c.getInt(4) == CallLog.Calls.BLOCK_REASON_CALL_SCREENING_SERVICE)
            }
        }
        // Regroupe les appels qui se suivent (même numéro, même type) : "MAMAN (3)"
        val groupes = ArrayList<Recent>()
        for (r in bruts) {
            val d = groupes.lastOrNull()
            if (d != null && d.numero == r.numero && genre(d.type) == genre(r.type)) groupes[groupes.size - 1] = d.copy(nombre = d.nombre + 1, debut = r.date)
            else groupes += r
        }
        // Rapide : le nom vient du journal lui-même (Android le
        // mémorise à chaque appel), les numéros bloqués et la messagerie sont lus UNE fois, pas par ligne.
        // La fiche du contact n'est cherchée qu'au toucher (chercher()).
        val pays = Indicatifs.pays(ctx)
        val messagerie = runCatching {
            ctx.getSystemService(android.telephony.TelephonyManager::class.java)?.voiceMailNumber
        }.getOrNull()?.takeIf { it.isNotEmpty() }
        val bloques = HashSet<String>()
        runCatching {
            ctx.contentResolver.query(android.provider.BlockedNumberContract.BlockedNumbers.CONTENT_URI,
                arrayOf(android.provider.BlockedNumberContract.BlockedNumbers.COLUMN_ORIGINAL_NUMBER,
                    android.provider.BlockedNumberContract.BlockedNumbers.COLUMN_E164_NUMBER), null, null, null)
                ?.use { c -> while (c.moveToNext()) for (k in 0..1) c.getString(k)?.let { bloques += it.filter { ch -> ch.isDigit() } } }
        }
        fun estBloque(n: String): Boolean {
            if (n.isBlank() || bloques.isEmpty()) return false
            val formes = Indicatifs.formes(n, pays)
            return bloques.any { b -> formes.any { it == b } || android.telephony.PhoneNumberUtils.areSamePhoneNumber(b, n, pays) }
        }
        val vus = HashMap<String, Pair<Boolean, Boolean>>()   // numéro → (messagerie, bloqué)
        return groupes.map { r ->
            val (vm, bl) = vus.getOrPut(r.numero) {
                (messagerie != null && android.telephony.PhoneNumberUtils.areSamePhoneNumber(messagerie, r.numero, pays)) to estBloque(r.numero)
            }
            r.copy(nom = if (vm) ctx.getString(R.string.messagerie) else r.nom, bloque = bl)
        }
    }

    /** Le dernier journal lu, gardé en mémoire : l'onglet s'affiche aussitôt, la mise à jour suit en douce. */
    @Volatile var dernier: List<Recent>? = null

    /** Retire une ligne (tout son groupe) de l'historique. */
    fun supprimer(ctx: Context, r: Recent) = runCatching {
        ctx.contentResolver.delete(CallLog.Calls.CONTENT_URI,
            "${CallLog.Calls.NUMBER} = ? AND ${CallLog.Calls.DATE} BETWEEN ? AND ?", arrayOf(r.numero, r.debut.toString(), r.date.toString()))
    }.isSuccess

    /** Manqué, entrant, sortant (les rejetés et bloqués comptent comme manqués). */
    fun genre(type: Int) = when (type) {
        CallLog.Calls.MISSED_TYPE, CallLog.Calls.REJECTED_TYPE, CallLog.Calls.BLOCKED_TYPE -> 0
        CallLog.Calls.INCOMING_TYPE, CallLog.Calls.ANSWERED_EXTERNALLY_TYPE -> 1
        else -> 2
    }

    /** La liste de blocage d'Android (partagée avec les autres applis), avec le nom quand le numéro est un contact. */
    fun bloques(ctx: Context): List<Recent> = runCatching {
        val l = ArrayList<Recent>()
        ctx.contentResolver.query(android.provider.BlockedNumberContract.BlockedNumbers.CONTENT_URI,
            arrayOf(android.provider.BlockedNumberContract.BlockedNumbers.COLUMN_ORIGINAL_NUMBER), null, null, null)
            ?.use { c -> while (c.moveToNext()) c.getString(0)?.takeIf { it.isNotBlank() }?.let { n ->
                val (nom, id) = chercher(ctx, n)
                l += Recent(n, nom, id, CallLog.Calls.INCOMING_TYPE, 0L, 1, bloque = true)
            } }
        l.sortedBy { (it.nom ?: it.numero).lowercase() }
    }.getOrDefault(emptyList())

    fun moment(ctx: Context, t: Long): String {
        val c = Calendar.getInstance(); val a = Calendar.getInstance().apply { timeInMillis = t }
        val heure = "%02d:%02d".format(a.get(Calendar.HOUR_OF_DAY), a.get(Calendar.MINUTE))
        val jours = ((c.apply { set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }.timeInMillis
            - a.clone().let { it as Calendar }.apply { set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }.timeInMillis) / 86_400_000L)
        return when {
            jours <= 0L -> heure
            jours == 1L -> ctx.getString(R.string.re_hier, heure)
            jours < 7L -> ctx.resources.configuration.locales[0].let { l -> a.getDisplayName(Calendar.DAY_OF_WEEK, Calendar.LONG, l).orEmpty().uppercase(l) } + " $heure"
            else -> "%02d/%02d".format(a.get(Calendar.DAY_OF_MONTH), a.get(Calendar.MONTH) + 1) +
                (if (a.get(Calendar.YEAR) != Calendar.getInstance().get(Calendar.YEAR)) "/" + a.get(Calendar.YEAR) % 100 else "")
        }
    }

    /** Les derniers appels avec ce contact (tous ses numéros), du plus récent au plus ancien : (texte, manqué). */
    fun historique(ctx: Context, numeros: List<String>, combien: Int = 5): List<Pair<String, Boolean>> = runCatching {
        if (numeros.isEmpty()) return emptyList()
        val pays = Indicatifs.pays(ctx)
        val formes = numeros.flatMap { Indicatifs.formes(it, pays) }.toHashSet()
        val l = ArrayList<Pair<String, Boolean>>()
        ctx.contentResolver.query(
            CallLog.Calls.CONTENT_URI.buildUpon().appendQueryParameter(CallLog.Calls.LIMIT_PARAM_KEY, "1000").build(),
            arrayOf(CallLog.Calls.NUMBER, CallLog.Calls.TYPE, CallLog.Calls.DATE, CallLog.Calls.DURATION),
            null, null, "${CallLog.Calls.DATE} DESC",
        )?.use { c ->
            while (c.moveToNext() && l.size < combien) {
                val n = c.getString(0).orEmpty(); if (n.isBlank()) continue
                val sien = Indicatifs.formes(n, pays).any { it in formes } ||
                    numeros.any { android.telephony.PhoneNumberUtils.areSamePhoneNumber(it, n, pays) }
                if (!sien) continue
                val g = genre(c.getInt(1)); val d = c.getLong(3)
                val duree = if (g == 0 || d <= 0) "" else "  ·  " + (if (d < 60) ctx.getString(R.string.re_sec, d) else ctx.getString(R.string.re_min, (d + 30) / 60))
                l += ((when (g) { 0 -> ctx.getString(R.string.re_manque); 1 -> ctx.getString(R.string.re_entrant); else -> ctx.getString(R.string.re_sortant) }) + "  ·  " + moment(ctx, c.getLong(2)) + duree) to (g == 0)
            }
        }
        l
    }.getOrDefault(emptyList())

    fun chercher(ctx: Context, n: String): Pair<String?, Long?> {
        if (n.isBlank()) return null to null
        return runCatching {
            ctx.contentResolver.query(Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(n)),
                arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME, ContactsContract.PhoneLookup._ID), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) to it.getLong(1) else null }
        }.getOrNull() ?: (null to null)
    }
}

/**
 * Onglet RÉCENTS : nom en grand (rouge si manqué), dessous le type et le moment en gris.
 * Un toucher ouvre la fiche du contact (ou le clavier avec le numéro pour un inconnu) : jamais d'appel direct.
 */
@SuppressLint("ViewConstructor")
class ListeRecents(ctx: Context, mono: Typeface, monoLeger: Typeface, private val toucher: (Recent) -> Unit) : View(ctx) {
    /** Appui long sur une ligne : le menu d'actions (bloquer, copier…). */
    var appuiLong: (Recent) -> Unit = {}
    private var longFait = false
    // La ligne ne s'allume qu'après 100 ms sans bouger : un glissé ne fait jamais clignoter la ligne touchée.
    private var appuiVisible = false
    private val montrerAppui = Runnable { if (!glisse && appuye >= 0) { appuiVisible = true; invalidate() } }
    private val long = Runnable {
        recents.getOrNull(appuye)?.let { longFait = true; performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); appuiLong(it) }
        appuye = -1; invalidate()
    }
    private fun dp(v: Float) = v * resources.displayMetrics.density
    /** Taille de texte qui suit le réglage d'Android, plafonnée à +30 % (voir TexteSysteme). */
    private fun sp(v: Float) = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, v, resources.displayMetrics)
    private val marge = dp(28f)
    private val haut = dp(170f)                // sous les onglets, comme la liste des contacts
    private val hLigne = dp(72f)

    var recents: List<Recent> = emptyList()
        set(v) { field = v; charge = true; defil = defil.coerceIn(0f, max()); invalidate() }
    /** Faux tant que le journal n'a jamais été lu : on n'affiche pas « AUCUN APPEL » à tort. */
    private var charge = false
    var vide: String? = null
        set(v) { field = v; invalidate() }
    var toucherVide: () -> Unit = {}
    var texteVide = context.getString(R.string.re_aucun)
    /** Ligne d'information sous le nom (par défaut : type et moment de l'appel). */
    var info: ((Recent) -> String)? = null
    /** Lien discret à droite, au-dessus de la liste (« BLOQUÉS (3) › »). */
    var lien: String? = null
        set(v) { field = v; invalidate() }
    var surLien: () -> Unit = {}
    /** Lien à gauche, même hauteur (l'interrupteur du filtre des inconnus), et s'il est « allumé » (rouge). */
    var lienGauche: String? = null
        set(v) { field = v; invalidate() }
    var lienGaucheAllume = false
        set(v) { field = v; invalidate() }
    var surLienGauche: () -> Unit = {}
    /** Panneau posé par-dessus les onglets : « ‹ RÉCENTS » en haut à gauche, un titre à droite. */
    var retour: String? = null
    var titre = ""
    var surRetour: () -> Unit = {}
    private val pRetour = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = mono; textSize = sp(12f); letterSpacing = 0.12f; color = Couleurs.SELECTION }
    private val pLien = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = mono; textSize = sp(11f); letterSpacing = 0.12f; color = Couleurs.GRIS; textAlign = Paint.Align.RIGHT }
    private val pLienG = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = mono; textSize = sp(11f); letterSpacing = 0.12f }
    private var downEntete = 0   // 1 = lien, 2 = retour, 3 = lien gauche

    private val pNom = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = monoLeger; textSize = dp(22f) }
    private val pInfo = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = mono; textSize = sp(11f); letterSpacing = 0.12f; color = Couleurs.GRIS }
    private val pVide = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = mono; textSize = sp(12f); letterSpacing = 0.12f; color = Couleurs.GRIS }
    private val pAppui = Paint().apply { color = Couleurs.SANG }

    private var defil = 0f
    private fun max() = (recents.size * hLigne - (height - haut - dp(40f))).coerceAtLeast(0f)
    private val defileur = OverScroller(ctx)
    private var suivi: VelocityTracker? = null
    private var yAvant = 0f; private var yDepart = 0f; private var glisse = false; private var appuye = -1
    private val seuil = ViewConfiguration.get(ctx).scaledTouchSlop


    // --- Lecteur d'écran (TalkBack) : description en coulisse, rien ne change à l'écran.
    private fun bas(t: String) = t.lowercase(Locale.FRENCH)
    private fun zonesAccessibles(): List<Zone> = buildList {
        retour?.let { add(Zone(RectF(0f, dp(70f), width / 2f, dp(140f)), context.getString(R.string.retour_a, bas(it)), toucher = { surRetour() })); if (titre.isNotEmpty()) add(Zone(RectF(width / 2f, dp(70f), width.toFloat(), dp(140f)), bas(titre), titre = true)) }
        lienGauche?.let { add(Zone(RectF(0f, haut - dp(56f), width / 2f, haut), context.getString(R.string.re_filtre_parle), toucher = { surLienGauche() }, coche = lienGaucheAllume)) }
        lien?.let { add(Zone(RectF(width / 2f, haut - dp(56f), width.toFloat(), haut), bas(it.replace("›", "").trim()), toucher = { surLien() })) }
        vide?.let { add(Zone(RectF(0f, haut, width.toFloat(), haut + hLigne), bas(it), toucher = { toucherVide() })); return@buildList }
        if (recents.isEmpty() && charge) { add(Zone(RectF(0f, haut, width.toFloat(), haut + hLigne), bas(texteVide))); return@buildList }
        for ((i, r) in recents.withIndex()) {
            val y = haut + i * hLigne - defil
            if (y + hLigne <= haut || y >= height) continue
            val nom = r.nom ?: Repertoire.lisible(context, r.numero).ifEmpty { context.getString(R.string.numero_masque) }
            val genre = bas(if (r.filtre) context.getString(R.string.re_filtre) else when (JournalAppels.genre(r.type)) { 0 -> context.getString(R.string.re_manque); 1 -> context.getString(R.string.re_entrant); else -> context.getString(R.string.re_sortant) })
            val detail = info?.invoke(r)?.let { bas(it) } ?: (context.getString(R.string.re_appel_parle, genre, bas(JournalAppels.moment(context, r.date))) + (if (r.bloque) ", " + bas(context.getString(R.string.re_bloque)) else ""))
            add(Zone(RectF(0f, maxOf(y, haut), width.toFloat(), minOf(y + hLigne, height.toFloat())),
                nom + (if (r.nombre > 1) context.getString(R.string.re_fois, r.nombre) else "") + ". " + detail,
                toucher = { toucher(r) }, appuiLong = { appuiLong(r) }, nomAppuiLong = context.getString(R.string.re_plus_actions)))
        }
    }
    private val acces = Accessible(this, ::zonesAccessibles) { sens ->
        val avant = defil
        defil = (defil + sens * (height - haut - hLigne)).coerceIn(0f, max())
        invalidate(); defil != avant
    }
    override fun getAccessibilityNodeProvider() = acces
    override fun dispatchHoverEvent(e: MotionEvent) = acces.survol(e) || super.dispatchHoverEvent(e)

    override fun onDraw(c: Canvas) {
        acces.dessine()
        c.drawColor(Couleurs.FOND)
        retour?.let { c.drawText("‹  $it", marge, dp(110f), pRetour); c.drawText(titre, width - marge, dp(110f), pLien) }
        lien?.let { c.drawText(it, width - marge, haut - dp(22f), pLien) }
        lienGauche?.let { pLienG.color = if (lienGaucheAllume) Couleurs.SELECTION else Couleurs.GRIS; c.drawText(it, marge, haut - dp(22f), pLienG) }
        vide?.let { c.drawText(it, marge, haut + dp(30f), pVide); return }
        if (recents.isEmpty()) { if (charge) c.drawText(texteVide, marge, haut + dp(30f), pVide); return }
        c.save(); c.clipRect(0f, haut - dp(10f), width.toFloat(), height.toFloat())
        val premier = (defil / hLigne).toInt().coerceAtLeast(0)
        var i = premier
        while (i < recents.size) {
            val y = haut + i * hLigne - defil
            if (y > height) break
            val r = recents[i]
            if (i == appuye && appuiVisible) c.drawRect(0f, y, width.toFloat(), y + hLigne, pAppui)
            val manque = JournalAppels.genre(r.type) == 0
            pNom.color = if (manque) Couleurs.SELECTION else Couleurs.BLANC
            // Majuscules selon l'option AFFICHAGE, comme CONTACTS et la fiche.
            var nom = r.nom?.let { Reglages.nomAffiche(context, it) } ?: Repertoire.lisible(context, r.numero).ifEmpty { context.getString(R.string.numero_masque).uppercase() }
            val suffixe = if (r.nombre > 1) "  (${r.nombre})" else ""
            while (pNom.measureText(nom + suffixe) > width - 2 * marge && nom.length > 2) nom = nom.dropLast(2) + "…"
            c.drawText(nom + suffixe, marge, y + dp(32f), pNom)
            val genre = if (r.filtre) context.getString(R.string.re_filtre) else when (JournalAppels.genre(r.type)) { 0 -> context.getString(R.string.re_manque); 1 -> context.getString(R.string.re_entrant); else -> context.getString(R.string.re_sortant) }
            c.drawText(info?.invoke(r) ?: ("$genre  ·  ${JournalAppels.moment(context, r.date)}" + (if (r.bloque) "  ·  " + context.getString(R.string.re_bloque) else "")), marge, y + dp(54f), pInfo)
            i++
        }
        c.restore()
    }

    override fun computeScroll() {
        if (defileur.computeScrollOffset()) { defil = defileur.currY.toFloat(); invalidate() }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        // En-tête : « ‹ RÉCENTS » (panneau par-dessus) ou le lien à droite.
        if (e.actionMasked == MotionEvent.ACTION_DOWN) downEntete = when {
            retour != null && e.y < dp(140f) && e.y > dp(70f) && e.x < width / 2f -> 2
            lien != null && e.y < haut && e.y > haut - dp(56f) && e.x > width / 2f -> 1
            lienGauche != null && e.y < haut && e.y > haut - dp(56f) && e.x < width / 2f -> 3
            else -> 0
        }
        if (downEntete != 0) {
            if (e.actionMasked == MotionEvent.ACTION_UP) {
                performHapticFeedback(HapticFeedbackConstants.SEGMENT_TICK)
                when (downEntete) { 2 -> surRetour(); 3 -> surLienGauche(); else -> surLien() }
            }
            return true
        }
        if (retour != null && e.y < haut - dp(10f) && e.actionMasked == MotionEvent.ACTION_DOWN) return true   // panneau : rien ne passe dessous
        if (e.y < haut - dp(40f) && e.actionMasked == MotionEvent.ACTION_DOWN) return false   // la rangée d'onglets au-dessus
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                defileur.forceFinished(true)
                suivi?.recycle(); suivi = VelocityTracker.obtain().also { it.addMovement(e) }
                yAvant = e.y; yDepart = e.y; glisse = false
                appuye = if (vide == null) ((e.y - haut + defil) / hLigne).toInt().takeIf { e.y >= haut && it in recents.indices } ?: -1 else -1
                longFait = false; appuiVisible = false
                if (appuye >= 0) {
                    postDelayed(montrerAppui, ViewConfiguration.getTapTimeout().toLong())
                    postDelayed(long, ViewConfiguration.getLongPressTimeout().toLong())
                }
                invalidate()
            }
            MotionEvent.ACTION_MOVE -> {
                suivi?.addMovement(e)
                if (!glisse && abs(e.y - yDepart) > seuil) { glisse = true; appuye = -1; appuiVisible = false; removeCallbacks(long); removeCallbacks(montrerAppui) }
                if (glisse) { defil = (defil - (e.y - yAvant)).coerceIn(0f, max()); invalidate() }
                yAvant = e.y
            }
            MotionEvent.ACTION_UP -> {
                removeCallbacks(long); removeCallbacks(montrerAppui)
                if (longFait) { longFait = false }
                else if (glisse) {
                    suivi?.apply { addMovement(e); computeCurrentVelocity(1000) }
                    defileur.fling(0, defil.toInt(), 0, -(suivi?.yVelocity ?: 0f).toInt(), 0, 0, 0, max().toInt())
                    postInvalidateOnAnimation()
                } else if (vide != null) toucherVide()
                else recents.getOrNull(appuye)?.let { performHapticFeedback(HapticFeedbackConstants.SEGMENT_TICK); toucher(it) }
                appuye = -1; suivi?.recycle(); suivi = null; invalidate()
            }
            MotionEvent.ACTION_CANCEL -> { removeCallbacks(long); removeCallbacks(montrerAppui); appuiVisible = false; appuye = -1; suivi?.recycle(); suivi = null; invalidate() }
        }
        return true
    }
}
