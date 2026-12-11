package app.sakixi.telephone

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.graphics.RectF
import app.sakixi.Accessible
import app.sakixi.Couleurs
import app.sakixi.Zone
import kotlin.math.abs

/**
 * Fiche d'un contact : son nom, ses numéros. Toucher un numéro = l'appeler.
 * Règle de sécurité : dans la liste, toucher un contact ouvre sa fiche, jamais d'appel direct
 * (un toucher par erreur ne doit pas appeler quelqu'un).
 */
@SuppressLint("ViewConstructor")
class FicheContact(
    ctx: Context,
    private val mono: Typeface,
    private val monoLeger: Typeface,
    private val retour: () -> Unit,
    private val appeler: (String) -> Unit,
    private val ecrire: (String) -> Unit,
    private val ouvrirLigne: (Pair<Long, String>, String) -> Unit,
) : View(ctx) {
    /** D'où on vient : le libellé du retour dit où le geste ramène ("‹ CONTACTS", "‹ RÉCENTS"). */
    var origine = context.getString(R.string.tab_contacts)
        set(v) { field = v; invalidate() }
    private fun dp(v: Float) = v * resources.displayMetrics.density
    /** Taille de texte qui suit le réglage d'Android, plafonnée à +30 % (voir TexteSysteme). */
    private fun sp(v: Float) = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, v, resources.displayMetrics)

    var contact: Contact? = null
    /** Étoile : en haut à droite, sur la ligne du retour. */
    var favori = false
        set(v) { field = v; invalidate() }
    var basculerFavori: () -> Unit = {}
    /** « MODIFIER » : ouvre la fiche dans l'appli de contacts du téléphone. */
    var modifier: () -> Unit = {}
    private val xModifier get() = width - marge - pFavori.measureText("★  " + context.getString(R.string.fc_favori)) - dp(28f)
    private val pFavori by lazy { Paint(pRetour).apply { textAlign = Paint.Align.RIGHT } }
    var numeros: List<Numero> = emptyList()
        set(v) { field = v; invalidate() }
    var messageries: List<Messagerie> = emptyList()
        set(v) { field = v; invalidate() }
    /** Ses réseaux (Discord, VRChat, Bluesky…, e-mail). Un toucher ouvre le profil, ou copie le pseudo. */
    var reseaux: List<Reseau> = emptyList()
        set(v) { field = v; invalidate() }
    var ouvrirReseau: (Reseau) -> Unit = {}
    private val hReseau get() = dp(60f)
    private val pValeur by lazy { Paint(pNumero).apply { textSize = sp(17f) } }
    private val finMessageries get() = if (messageries.isNotEmpty()) hautMessageries + messageries.size * hMessagerie else hautNumeros + numeros.size * hNumero
    private val hautReseaux get() = finMessageries + dp(44f)
    /** Les derniers appels avec ce contact : (texte, manqué). */
    var historique: List<Pair<String, Boolean>> = emptyList()
        set(v) { field = v; invalidate() }
    private val pHisto by lazy { Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = mono; textSize = sp(12f); letterSpacing = 0.1f } }

    private val marge = dp(28f)
    private val pRetour = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = mono; textSize = dp(12f); letterSpacing = 0.12f; color = Couleurs.SELECTION }
    private val pNom = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = monoLeger; textSize = dp(30f); letterSpacing = 0.02f; color = Couleurs.BLANC }
    private val pEtiquette = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = mono; textSize = sp(12f); letterSpacing = 0.12f; color = Couleurs.GRIS }
    private val pNumero = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = mono; textSize = dp(20f); letterSpacing = 0.04f; color = Couleurs.BLANC }
    private val pAction = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = mono; textSize = dp(13f); letterSpacing = 0.12f; color = Couleurs.SELECTION; textAlign = Paint.Align.RIGHT }
    private val pAppui = Paint().apply { color = Couleurs.SANG }
    private val pTrait = Paint().apply { color = Couleurs.LAQUE }

    private val yRetour get() = dp(110f)
    private val yNom get() = dp(176f)
    private var decalageNom = 0f
    private val hautNumeros get() = dp(230f) + decalageNom

    private fun lignesDuNom(nom: String, place: Float): List<String> {
        if (pNom.measureText(nom) <= place) return listOf(nom)
        val mots = nom.split(" ")
        var premiere = ""
        var k = 0
        while (k < mots.size && pNom.measureText((premiere + " " + mots[k]).trim()) <= place) { premiere = (premiere + " " + mots[k]).trim(); k++ }
        if (premiere.isEmpty()) { premiere = nom.take(pNom.breakText(nom, true, place, null)); return listOf(premiere, raccourci(nom.drop(premiere.length), place)) }
        return listOf(premiere, raccourci(mots.drop(k).joinToString(" "), place))
    }
    private fun raccourci(t: String, place: Float): String =
        if (pNom.measureText(t) <= place) t else t.take(pNom.breakText(t, true, place - pNom.measureText("…"), null)).trimEnd() + "…"
    private val hNumero = dp(76f)

    private var appuye = -1
    private var surSms = false
    private var surGauche = false   // messagerie : côté MESSAGE (sinon APPEL)
    private val hMessagerie = dp(64f)
    private val hautMessageries get() = hautNumeros + numeros.size * hNumero + dp(44f)
    private val xMessage get() = width - marge - pAction.measureText(context.getString(R.string.fc_appel)) - dp(28f)
    // "SMS" à gauche de "APPELER" ; sa zone de toucher va jusqu'à mi-chemin entre les deux mots.
    private val xSms get() = width - marge - pAction.measureText(context.getString(R.string.fc_appeler)) - dp(28f)
    private val limiteSms get() = xSms + dp(14f)
    private var departX = 0f; private var departY = 0f
    private val seuil = ViewConfiguration.get(context).scaledTouchSlop

    // --- Lecteur d'écran (TalkBack) : description en coulisse, rien ne change à l'écran.
    private fun bas(t: String) = t.lowercase(java.util.Locale.FRENCH)
    private fun zonesAccessibles(): List<Zone> = buildList {
        val ct = contact ?: return@buildList
        val h1 = yRetour - dp(40f); val h2 = yRetour + dp(24f)
        add(Zone(RectF(0f, h1, width / 2f, h2), context.getString(R.string.retour_a, bas(origine)), toucher = { retour() }))
        add(Zone(RectF(width / 2f, h1, xModifier + dp(14f), h2), context.getString(R.string.fc_modifier_parle), toucher = { modifier() }))
        add(Zone(RectF(xModifier + dp(14f), h1, width.toFloat(), h2), context.getString(R.string.fc_favori_parle), toucher = { basculerFavori() }, coche = favori))
        add(Zone(RectF(marge, yNom - dp(36f), width - marge, yNom + decalageNom + dp(10f)), ct.nom, titre = true))
        for ((i, nu) in numeros.withIndex()) {
            val haut = hautNumeros + i * hNumero
            add(Zone(RectF(0f, haut, width.toFloat(), haut + hNumero), context.getString(R.string.fc_numero_parle, bas(nu.etiquette), nu.numero),
                toucher = { appeler(nu.numero) }, appuiLong = { ecrire(nu.numero) }, nomAppuiLong = context.getString(R.string.fc_sms_parle)))
        }
        for ((j, m) in messageries.withIndex()) {
            val haut = hautMessageries + j * hMessagerie
            val principal = m.message ?: m.appel ?: continue
            add(Zone(RectF(0f, haut, width.toFloat(), haut + hMessagerie), m.nom + context.getString(if (m.message != null) R.string.fc_msg_parle else R.string.fc_appel_parle),
                toucher = { ouvrirLigne(principal, m.paquet) },
                appuiLong = if (m.message != null && m.appel != null) ({ ouvrirLigne(m.appel, m.paquet) }) else null,
                nomAppuiLong = context.getString(R.string.fc_appel_de, m.nom)))
        }
        for ((k, r) in reseaux.withIndex()) {
            val haut = hautReseaux + k * hReseau
            val action = context.getString(if (Reseaux.lien(r.service, r.valeur) != null) R.string.fc_ouvrir else R.string.fc_copier).lowercase()
            add(Zone(RectF(0f, haut, width.toFloat(), haut + hReseau), "${r.service}, ${r.valeur}. ${action.replaceFirstChar { it.uppercase() }}", toucher = { ouvrirReseau(r) }))
        }
        if (historique.isNotEmpty()) {
            var y = (if (reseaux.isNotEmpty()) hautReseaux + reseaux.size * hReseau else finMessageries) + dp(44f) + dp(18f)
            for ((t, _) in historique) {
                if (y > height - dp(24f)) break
                add(Zone(RectF(marge, y - dp(20f), width - marge, y + dp(10f)), bas(t)))
                y += dp(30f)
            }
        }
    }
    private val acces = Accessible(this, ::zonesAccessibles)
    override fun getAccessibilityNodeProvider() = acces
    override fun dispatchHoverEvent(e: MotionEvent) = acces.survol(e) || super.dispatchHoverEvent(e)

    override fun onDraw(c: Canvas) {
        acces.dessine()
        c.drawColor(Couleurs.FOND)
        val ct = contact ?: return
        c.drawText("‹  $origine", marge, yRetour, pRetour)
        pFavori.color = if (favori) Couleurs.SELECTION else Couleurs.GRIS
        c.drawText((if (favori) "★  " else "☆  ") + context.getString(R.string.fc_favori), width - marge, yRetour, pFavori)
        pFavori.color = Couleurs.SELECTION
        c.drawText(context.getString(R.string.g_modifier), xModifier, yRetour, pFavori)
        // Le nom en entier, sur deux lignes au besoin (coupé aux espaces) ; au-delà, raccourci.
        val lignes = lignesDuNom(Reglages.nomAffiche(context, ct.nom), width - 2 * marge)
        for ((k, l) in lignes.withIndex()) c.drawText(l, marge - dp(2f), yNom + k * dp(38f), pNom)
        decalageNom = (lignes.size - 1) * dp(38f)
        val yt = yNom + decalageNom
        c.drawRect(marge, yt + dp(18f), marge + dp(28f), yt + dp(20f), pTrait)
        for ((i, nu) in numeros.withIndex()) {
            val haut = hautNumeros + i * hNumero
            if (i == appuye) c.drawRect(0f, haut, width.toFloat(), haut + hNumero, pAppui)
            c.drawText(nu.etiquette, marge, haut + dp(28f), pEtiquette)
            c.drawText(nu.numero, marge, haut + dp(56f), pNumero)
            c.drawText(context.getString(R.string.fc_appeler), width - marge, haut + dp(56f), pAction)
            c.drawText("SMS", xSms, haut + dp(56f), pAction)
        }
        // Messageries où le contact se trouve : MESSAGE ouvre la conversation, APPEL l'appel dans l'appli.
        if (messageries.isNotEmpty()) {
            c.drawText(context.getString(R.string.fc_messageries), marge, hautMessageries - dp(10f), pEtiquette)
            for ((j, m) in messageries.withIndex()) {
                val haut = hautMessageries + j * hMessagerie
                if (numeros.size + j == appuye) c.drawRect(0f, haut, width.toFloat(), haut + hMessagerie, pAppui)
                val base = haut + hMessagerie / 2f + dp(7f)
                c.drawText(m.nom, marge, base, pNumero)
                pAction.alpha = if (m.appel != null) 255 else 60
                c.drawText(context.getString(R.string.fc_appel), width - marge, base, pAction)
                pAction.alpha = if (m.message != null) 255 else 60
                c.drawText(context.getString(R.string.fc_message), xMessage, base, pAction)
                pAction.alpha = 255
            }
        }
        // Réseaux : service en petit, identifiant dessous ; à droite OUVRIR (profil) ou COPIER (pseudo).
        if (reseaux.isNotEmpty()) {
            c.drawText(context.getString(R.string.ed_reseaux), marge, hautReseaux - dp(10f), pEtiquette)
            for ((k, r) in reseaux.withIndex()) {
                val haut = hautReseaux + k * hReseau
                if (numeros.size + messageries.size + k == appuye) c.drawRect(0f, haut, width.toFloat(), haut + hReseau, pAppui)
                c.drawText(r.service, marge, haut + dp(22f), pEtiquette)
                val action = context.getString(if (Reseaux.lien(r.service, r.valeur) != null) R.string.fc_ouvrir else R.string.fc_copier)
                val place = width - 2 * marge - pAction.measureText(action) - dp(20f)
                var v = r.valeur
                while (pValeur.measureText(v) > place && v.length > 2) v = v.dropLast(2) + "…"
                c.drawText(v, marge, haut + dp(46f), pValeur)
                c.drawText(action, width - marge, haut + dp(46f), pAction)
            }
        }
        // Historique : les derniers appels avec ce contact (lecture seule ; les actions sont au-dessus).
        if (historique.isNotEmpty()) {
            var y = (if (reseaux.isNotEmpty()) hautReseaux + reseaux.size * hReseau else finMessageries) + dp(44f)
            c.drawText(context.getString(R.string.fc_historique), marge, y - dp(10f), pEtiquette)
            y += dp(18f)
            for ((t, manque) in historique) {
                if (y > height - dp(24f)) break
                pHisto.color = if (manque) Couleurs.SELECTION else Couleurs.BLANC
                c.drawText(t, marge, y, pHisto)
                y += dp(30f)
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                departX = e.x; departY = e.y
                val i = ((e.y - hautNumeros) / hNumero).toInt()
                val j = ((e.y - hautMessageries) / hMessagerie).toInt()
                val k = ((e.y - hautReseaux) / hReseau).toInt()
                appuye = when {
                    reseaux.isNotEmpty() && e.y >= hautReseaux && k in reseaux.indices -> numeros.size + messageries.size + k
                    e.y >= hautNumeros && i in numeros.indices -> i
                    e.y >= hautMessageries && j in messageries.indices -> numeros.size + j
                    else -> -1
                }
                surGauche = e.x < xMessage + dp(14f)
                surSms = e.x > xSms - pAction.measureText("SMS") - dp(20f) && e.x < limiteSms
                invalidate()
            }
            MotionEvent.ACTION_MOVE -> if (appuye >= 0 && (abs(e.x - departX) > seuil || abs(e.y - departY) > seuil)) { appuye = -1; invalidate() }
            MotionEvent.ACTION_UP -> {
                when {
                    appuye >= numeros.size + messageries.size -> reseaux.getOrNull(appuye - numeros.size - messageries.size)?.let {
                        performHapticFeedback(android.view.HapticFeedbackConstants.SEGMENT_TICK); ouvrirReseau(it)
                    }
                    appuye >= numeros.size -> messageries[appuye - numeros.size].let { m ->
                        // Côté gauche (nom, MESSAGE) = la conversation ; côté droit = l'appel. À défaut, ce qui existe.
                        (if (surGauche) m.message ?: m.appel else m.appel ?: m.message)?.let { ouvrirLigne(it, m.paquet) }
                    }
                    appuye >= 0 && surSms -> ecrire(numeros[appuye].numero)
                    appuye >= 0 -> appeler(numeros[appuye].numero)
                    e.y < yRetour + dp(24f) && e.y > yRetour - dp(40f) && e.x > width / 2f && e.x < xModifier + dp(14f) -> {
                        performHapticFeedback(android.view.HapticFeedbackConstants.SEGMENT_TICK); modifier()
                    }
                    e.y < yRetour + dp(24f) && e.y > yRetour - dp(40f) && e.x > width / 2f -> {
                        performHapticFeedback(android.view.HapticFeedbackConstants.SEGMENT_TICK); basculerFavori()
                    }
                    e.y < yRetour + dp(24f) && e.y > yRetour - dp(40f) -> retour()
                }
                postDelayed({ appuye = -1; invalidate() }, 200)
            }
            MotionEvent.ACTION_CANCEL -> { appuye = -1; invalidate() }
        }
        return true
    }
}
