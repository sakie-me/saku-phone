package app.sakixi.telephone

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Bundle
import android.os.PowerManager
import android.telecom.Call
import android.telecom.CallAudioState
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.graphics.RectF
import app.sakixi.Accessible
import app.sakixi.Couleurs
import app.sakixi.Zone
import kotlin.math.abs

/**
 * L'écran d'appel de SAKIΞ Téléphone : qui, l'état, le chrono, les commandes, et raccrocher.
 * Appel entrant : REFUSER (rouge, à gauche) et RÉPONDRE (vert, à droite), positions universelles.
 * S'affiche par-dessus l'écran verrouillé et allume l'écran (appel entrant).
 */
class AppelActivity : Activity() {
    override fun attachBaseContext(base: android.content.Context) = super.attachBaseContext(app.sakixi.TexteSysteme.contexte(base))

    private lateinit var vue: VueAppel
    private var proximite: PowerManager.WakeLock? = null
    private val maj = { vue.invalidate(); suivreProximite(); if (Appels.appels.isEmpty()) vue.postDelayed({ if (Appels.appels.isEmpty()) finish() }, 1200) }

    override fun onCreate(etat: Bundle?) {
        super.onCreate(etat)
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        val mono = Typeface.createFromAsset(assets, "mono.ttf")
        val monoLeger = Typeface.createFromAsset(assets, "mono-light.ttf")
        vue = VueAppel(this, mono, monoLeger)
        setContentView(vue)
        window.insetsController?.hide(WindowInsets.Type.statusBars())
        // Retour : on quitte l'écran, l'appel continue (on y revient par la notification).
        onBackInvokedDispatcher.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT) {
            if (vue.messagesOuverts) { vue.messagesOuverts = false; vue.invalidate() }
            else if (vue.clavierOuvert) { vue.clavierOuvert = false; vue.invalidate() } else finish()
        }
    }

    override fun onStart() { super.onStart(); Appels.ecouter(maj); maj(); vue.demarrerChrono() }
    override fun onStop() { Appels.oublier(maj); vue.arreterChrono(); proximite?.let { if (it.isHeld) it.release() }; super.onStop() }

    /** Téléphone à l'oreille pendant l'appel (hors haut-parleur) : l'écran s'éteint, pas de touches par la joue. */
    @Suppress("DEPRECATION")
    private fun suivreProximite() {
        val c = Appels.principalAppel
        val oreille = c != null && c.state in setOf(Call.STATE_ACTIVE, Call.STATE_DIALING, Call.STATE_CONNECTING) &&
            Appels.audio?.route == CallAudioState.ROUTE_EARPIECE
        if (proximite == null) proximite = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK, "sakixi:appel")
        val p = proximite!!
        if (oreille && !p.isHeld) p.acquire(3 * 60 * 60 * 1000L) else if (!oreille && p.isHeld) p.release()
    }
}

@SuppressLint("ViewConstructor")
class VueAppel(ctx: Context, mono: Typeface, monoLeger: Typeface) : View(ctx) {
    private fun dp(v: Float) = v * resources.displayMetrics.density
    /** Taille de texte qui suit le réglage d'Android, plafonnée à +30 % (voir TexteSysteme). */
    private fun sp(v: Float) = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, v, resources.displayMetrics)
    private val marge = dp(28f)

    private val pEtat = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = mono; textSize = sp(12f); letterSpacing = 0.12f }
    private val pNom = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = monoLeger; textSize = dp(34f); letterSpacing = 0.02f; color = Couleurs.BLANC }
    private val pNumero = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = mono; textSize = sp(16f); letterSpacing = 0.04f; color = Couleurs.GRIS }
    private val pFond = Paint().apply { color = Couleurs.SANG }
    private val pTrait = Paint().apply { color = Couleurs.LAQUE }
    private val pTouche = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = monoLeger; textSize = dp(30f); textAlign = Paint.Align.CENTER; color = Couleurs.BLANC }
    private val pRond = Paint(Paint.ANTI_ALIAS_FLAG)
    // Vert et rouge d'appel sourds, boutons carrés .
    private val VERT = VERT_APPEL
    private val ROUGE = ROUGE_APPEL

    var clavierOuvert = false
    /** Appel entrant : la liste des messages de refus est ouverte (le geste retour la referme). */
    var messagesOuverts = false
    /** Les messages de refus, modifiables dans OPTIONS. */
    private val MESSAGES get() = Reglages.messages(context)
    private var tonalites = ""        // touches envoyées pendant l'appel (menus vocaux), affichées sous le nom

    // Géométrie, piste A : les commandes sont une liste de mots comme les lignes
    // de l'accueil (active = blanche avec le trait rouge), et raccrocher est une large barre sous le pouce.
    private val hBarre = dp(58f)
    private val basBarre get() = height - dp(40f)                    // au-dessus de la barre de gestes
    private val hautBarre get() = basBarre - hBarre
    private val hLigne = dp(54f)
    private val pLigne = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = mono; textSize = sp(16f); letterSpacing = 0.1f }
    private val pBarre = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = mono; textSize = sp(13f); letterSpacing = 0.16f; textAlign = Paint.Align.CENTER; color = Couleurs.BLANC }
    private val pSel = Paint().apply { color = Couleurs.SELECTION }
    private var nbLignes = 4
    private val hautLignes get() = hautBarre - dp(28f) - nbLignes * hLigne
    private val yAutre get() = hautLignes - dp(60f)        // la ligne du deuxième appel, au-dessus des commandes
    private val hTouche = dp(70f)
    private val lTouche get() = (width - 2 * marge) / 3f
    private val hautTouches get() = hautBarre - dp(20f) - 4 * hTouche
    private val yFermerClavier get() = hautTouches - dp(30f)

    // ---- Chrono : redessine chaque seconde pendant la conversation
    private val tic = object : Runnable { override fun run() { invalidate(); postDelayed(this, 1000) } }
    fun demarrerChrono() { removeCallbacks(tic); post(tic) }
    fun arreterChrono() = removeCallbacks(tic)

    private fun etat(c: Call?): String = when (c?.state) {
        Call.STATE_RINGING -> context.getString(R.string.ap_entrant)
        Call.STATE_DIALING, Call.STATE_CONNECTING, Call.STATE_NEW, Call.STATE_SELECT_PHONE_ACCOUNT -> context.getString(R.string.ap_appel_pp)
        Call.STATE_ACTIVE -> context.getString(R.string.ap_en_cours)
        Call.STATE_HOLDING -> context.getString(R.string.ap_en_attente)
        Call.STATE_DISCONNECTING, Call.STATE_DISCONNECTED, null -> context.getString(R.string.ap_termine)
        else -> ""
    }

    private val sonne get() = Appels.principalAppel?.state == Call.STATE_RINGING

    // Cases de commande : MICRO, SORTIE AUDIO, CLAVIER / ATTENTE
    private data class Case(val nom: String, val actif: Boolean, val faire: () -> Unit)

    /** Les lignes d'action selon la situation : choix de la ligne (double SIM), deuxième appel qui sonne, ou commandes. */
    private fun actions(c: Call): List<Case> = when {
        c.state == Call.STATE_SELECT_PHONE_ACCOUNT -> lignesSim(c)
        c.state == Call.STATE_RINGING && messagesOuverts -> MESSAGES.map { m ->
            Case(m, false) { messagesOuverts = false; c.reject(true, m) }         // refus + SMS envoyé par Android
        } + Case(context.getString(R.string.ap_ecrire), false) {
            messagesOuverts = false
            val n = Appels.numero(c); Appels.refuser(c)
            runCatching { context.startActivity(android.content.Intent(android.content.Intent.ACTION_SENDTO,
                android.net.Uri.fromParts("smsto", n, null)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }
        c.state == Call.STATE_RINGING -> listOfNotNull(
            Appels.autreAppel?.let { autre -> Case(context.getString(R.string.ap_racc_rep), false) { Appels.raccrocher(autre); Appels.repondre(c) } },
            Case(context.getString(R.string.ap_refuser_msg), false) { messagesOuverts = true }.takeIf { Appels.numero(c).isNotBlank() },
        )
        else -> cases(c)
    }.also { nbLignes = it.size }

    /** Double SIM : Android demande sur quelle ligne appeler ; chaque ligne porte le nom donné par le téléphone. */
    @SuppressLint("MissingPermission")
    private fun lignesSim(c: Call): List<Case> {
        val tm = context.getSystemService(android.telecom.TelecomManager::class.java)
        val comptes = c.details.intentExtras?.getParcelableArrayList(Call.AVAILABLE_PHONE_ACCOUNTS, android.telecom.PhoneAccountHandle::class.java)
            ?: runCatching { tm.callCapablePhoneAccounts }.getOrDefault(emptyList())
        return comptes.mapIndexed { i, h ->
            val nom = runCatching { tm.getPhoneAccount(h)?.label?.toString() }.getOrNull()?.takeIf { it.isNotBlank() } ?: context.getString(R.string.ap_ligne, i + 1)
            Case(nom.uppercase(java.util.Locale.FRENCH), false) { c.phoneAccountSelected(h, false) }
        }
    }

    @Suppress("DEPRECATION")
    private fun cases(c: Call): List<Case> {
        val a = Appels.audio
        val muet = a?.isMuted == true
        val route = a?.route ?: CallAudioState.ROUTE_EARPIECE
        val routes = a?.supportedRouteMask ?: (CallAudioState.ROUTE_EARPIECE or CallAudioState.ROUTE_SPEAKER)
        val nomRoute = when (route) {
            CallAudioState.ROUTE_SPEAKER -> context.getString(R.string.ap_hp)
            CallAudioState.ROUTE_BLUETOOTH -> context.getString(R.string.tuile_bluetooth)
            CallAudioState.ROUTE_WIRED_HEADSET -> context.getString(R.string.ap_casque)
            else -> context.getString(R.string.ap_hp)          // à l'oreille : on montre ce qu'on peut activer, éteint
        }
        // Sortie : bascule écouteur ⇄ haut-parleur ; avec du Bluetooth, fait le tour des sorties possibles.
        val ordre = listOf(CallAudioState.ROUTE_EARPIECE, CallAudioState.ROUTE_WIRED_HEADSET, CallAudioState.ROUTE_BLUETOOTH, CallAudioState.ROUTE_SPEAKER)
            .filter { routes and it != 0 }
            .let { l -> if (l.contains(CallAudioState.ROUTE_WIRED_HEADSET)) l - CallAudioState.ROUTE_EARPIECE else l }
        val suivante = ordre.getOrNull((ordre.indexOf(route) + 1) % maxOf(1, ordre.size)) ?: CallAudioState.ROUTE_SPEAKER
        val attente = c.state == Call.STATE_HOLDING
        val deux = Appels.autreAppel != null
        val l = mutableListOf(
            Case(if (muet) context.getString(R.string.ap_micro_coupe) else context.getString(R.string.ap_micro), muet) { Appels.micro(!muet) },
            Case(nomRoute, route != CallAudioState.ROUTE_EARPIECE) { Appels.sortie(suivante) },
            Case(context.getString(R.string.ap_clavier), clavierOuvert) { clavierOuvert = !clavierOuvert },
        )
        // Un seul appel : mise en attente, et ajouter un appel. Deux appels : fusionner (la bascule est sur la ligne du haut).
        if (!deux) l += Case(if (attente) context.getString(R.string.ap_reprendre) else context.getString(R.string.ap_attente), attente) { if (attente) c.unhold() else c.hold() }
        if (!deux && c.state == Call.STATE_ACTIVE && Appels.service?.canAddCall() == true)
            l += Case(context.getString(R.string.ap_ajouter), false) {
                context.startActivity(android.content.Intent(context, TelephoneActivity::class.java)
                    .putExtra("clavier", true).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        if (deux && Appels.peutFusionner()) l += Case(context.getString(R.string.ap_fusionner), false) { Appels.fusionner() }
        return l
    }

    // --- Lecteur d'écran (TalkBack) : description en coulisse, rien ne change à l'écran.
    private fun bas(t: String) = t.lowercase(java.util.Locale.FRENCH)
    private fun zonesAccessibles(): List<Zone> = buildList {
        val c = Appels.principalAppel
        val chrono = c?.let { Appels.debuts[it] }?.let { val s = (System.currentTimeMillis() - it) / 1000; context.getString(R.string.ap_chrono_parle, s / 60, s % 60) }
        val nom = c?.let { Appels.nom(context, it) }
        val num = c?.let { Repertoire.lisible(context, Appels.numero(it)) }.orEmpty()
        val qui = nom ?: num.ifEmpty { context.getString(R.string.numero_masque) }
        add(Zone(RectF(marge, dp(70f), width - marge, dp(210f)), bas(etat(c)) + (if (c != null) ", $qui" else "") +
            (if (nom != null && num.isNotEmpty() && nom != context.getString(R.string.messagerie)) ", $num" else "") + (chrono?.let { ", $it" } ?: ""), titre = true))
        if (c == null) return@buildList
        val autre = Appels.autreAppel
        if (sonne) {
            autre?.let { a -> add(Zone(RectF(marge, hautLignes - dp(40f), width - marge, hautLignes), context.getString(R.string.ap_en_ligne_avec_parle) + " " + (Appels.nom(context, a) ?: Repertoire.lisible(context, Appels.numero(a))))) }
            for ((i, k) in actions(c).withIndex()) { val yy = hautLignes + i * hLigne; add(Zone(RectF(0f, yy, width.toFloat(), yy + hLigne), bas(k.nom), toucher = { k.faire(); invalidate() })) }
            val mi = width / 2f
            add(Zone(RectF(marge, hautBarre, mi, basBarre), context.getString(R.string.ap_refuser_parle), toucher = { Appels.refuser(c) }))
            add(Zone(RectF(mi, hautBarre, width - marge, basBarre), context.getString(R.string.ap_repondre_parle), toucher = { Appels.repondre(c) }))
            return@buildList
        }
        if (c.state == Call.STATE_DISCONNECTED) return@buildList
        if (clavierOuvert) {
            add(Zone(RectF(0f, yFermerClavier - dp(24f), width / 2f, yFermerClavier + dp(24f)), context.getString(R.string.ap_retour_cmd), toucher = { clavierOuvert = false; invalidate() }))
            val t = "123456789*0#"
            for (i in 0 until 12) {
                val x = marge + (i % 3) * lTouche; val yy = hautTouches + (i / 3) * hTouche
                val nomT = when (t[i]) { '*' -> context.getString(R.string.cl_etoile); '#' -> context.getString(R.string.cl_diese); else -> t[i].toString() }
                add(Zone(RectF(x, yy, x + lTouche, yy + hTouche), nomT, toucher = {
                    c.playDtmfTone(t[i]); tonalites += t[i]; postDelayed({ c.stopDtmfTone() }, 150); invalidate()
                }))
            }
        } else {
            for ((i, k) in actions(c).withIndex()) {
                val yy = hautLignes + i * hLigne
                add(Zone(RectF(0f, yy, width.toFloat(), yy + hLigne), bas(k.nom) + if (k.actif) context.getString(R.string.ap_active) else "", toucher = { k.faire(); invalidate() }))
            }
            if (autre != null) add(Zone(RectF(0f, yAutre - dp(8f), width.toFloat(), yAutre + dp(44f)),
                context.getString(if (autre.state == Call.STATE_HOLDING) R.string.ap_attente_parle else R.string.ap_en_ligne_parle) + (Appels.nom(context, autre) ?: Repertoire.lisible(context, Appels.numero(autre))) + ". Basculer",
                toucher = { Appels.basculer() }))
        }
        add(Zone(RectF(marge, hautBarre, width - marge, basBarre), if (c.state == Call.STATE_SELECT_PHONE_ACCOUNT) context.getString(R.string.ap_annuler_parle) else context.getString(R.string.ap_raccrocher_parle), toucher = { Appels.raccrocher(c) }))
    }
    private val acces = Accessible(this, ::zonesAccessibles)
    override fun getAccessibilityNodeProvider() = acces
    override fun dispatchHoverEvent(e: android.view.MotionEvent) = acces.survol(e) || super.dispatchHoverEvent(e)

    override fun onDraw(cv: Canvas) {
        acces.dessine()
        cv.drawColor(Couleurs.FOND)
        val c = Appels.principalAppel
        // État (et chrono) + petit trait rouge, comme l'accueil
        pEtat.color = if (c?.state == Call.STATE_RINGING) Couleurs.SELECTION else Couleurs.GRIS
        val chrono = c?.let { Appels.debuts[it] }?.let {
            val s = (System.currentTimeMillis() - it) / 1000
            if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%02d:%02d".format(s / 60, s % 60)
        }
        cv.drawText(etat(c) + (chrono?.let { "  ·  $it" } ?: ""), marge, dp(110f), pEtat)
        cv.drawRect(marge, dp(124f), marge + dp(28f), dp(126f), pTrait)
        if (c == null) return
        // Qui
        val nom = Appels.nom(context, c)
        val num = Repertoire.lisible(context, Appels.numero(c))
        val titre = (nom ?: num.ifEmpty { context.getString(R.string.numero_masque) }).uppercase(java.util.Locale.FRENCH)
        var y = dp(190f)
        for (l in lignes(titre, width - 2 * marge)) { cv.drawText(l, marge - dp(2f), y, pNom); y += dp(42f) }
        if (nom != null && num.isNotEmpty() && nom != context.getString(R.string.messagerie)) { cv.drawText(num, marge, y - dp(10f), pNumero); y += dp(22f) }
        if (tonalites.isNotEmpty()) cv.drawText(tonalites.takeLast(18), marge, y + dp(14f), pNumero)

        val autre = Appels.autreAppel
        if (sonne) {
            // Pendant un autre appel : avec qui on est
            autre?.let { a ->
                pEtat.color = Couleurs.GRIS
                cv.drawText(context.getString(R.string.ap_en_ligne_avec_parle).uppercase() + " " + (Appels.nom(context, a) ?: Repertoire.lisible(context, Appels.numero(a))).uppercase(java.util.Locale.FRENCH), marge, y + dp(14f), pEtat)
            }
            // "Raccrocher et répondre", "refuser avec un message", ou la liste des messages
            dessinerLignes(cv, c)
            // REFUSER à gauche, RÉPONDRE à droite : deux demi-barres
            val mi = width / 2f; val e = dp(5f)
            pRond.color = if (appuye == 101) Couleurs.SANG else ROUGE
            cv.drawRect(marge, hautBarre, mi - e, basBarre, pRond)
            pRond.color = VERT; pRond.alpha = if (appuye == 102) 170 else 255
            cv.drawRect(mi + e, hautBarre, width - marge, basBarre, pRond); pRond.alpha = 255
            val yt = hautBarre + hBarre / 2f + dp(5f)
            cv.drawText(context.getString(R.string.ap_refuser), (marge + mi - e) / 2f, yt, pBarre)
            cv.drawText(context.getString(R.string.ap_repondre), (mi + e + width - marge) / 2f, yt, pBarre)
            return
        }
        if (c.state == Call.STATE_DISCONNECTED) return
        if (clavierOuvert) {
            pLigne.color = if (appuye == 300) Couleurs.BLANC else Couleurs.GRIS
            pLigne.textSize = sp(12f)
            cv.drawText(context.getString(R.string.ap_commandes), marge, yFermerClavier, pLigne)
            pLigne.textSize = sp(16f)
            val t = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "*", "0", "#")
            for (i in 0 until 12) {
                val x = marge + (i % 3) * lTouche; val yy = hautTouches + (i / 3) * hTouche
                if (i == appuye) cv.drawRect(x + dp(4f), yy + dp(4f), x + lTouche - dp(4f), yy + hTouche - dp(4f), pFond)
                cv.drawText(t[i], x + lTouche / 2f, yy + hTouche / 2f + dp(10f), pTouche)
            }
        } else {
            if (c.state == Call.STATE_SELECT_PHONE_ACCOUNT) { pEtat.color = Couleurs.GRIS; cv.drawText(context.getString(R.string.ap_quelle_ligne), marge, y + dp(14f), pEtat) }
            dessinerLignes(cv, c)
            // Deuxième appel : sa ligne au-dessus des commandes ; un toucher bascule de l'un à l'autre.
            if (autre != null) {
                if (appuye == 400) cv.drawRect(0f, yAutre - dp(8f), width.toFloat(), yAutre + dp(44f), pFond)
                pEtat.color = Couleurs.GRIS
                cv.drawText(if (autre.state == Call.STATE_HOLDING) context.getString(R.string.ap_en_attente) else context.getString(R.string.ap_en_ligne), marge, yAutre + dp(10f), pEtat)
                pLigne.color = Couleurs.BLANC
                var n = (Appels.nom(context, autre) ?: Repertoire.lisible(context, Appels.numero(autre)).ifEmpty { context.getString(R.string.numero_masque) }).uppercase(java.util.Locale.FRENCH)
                while (pLigne.measureText(n) > width * 0.55f && n.length > 2) n = n.dropLast(2) + "…"
                cv.drawText(n, marge, yAutre + dp(34f), pLigne)
                pBascule.color = if (appuye == 400) Couleurs.BLANC else Couleurs.SELECTION
                cv.drawText(context.getString(R.string.ap_basculer), width - marge, yAutre + dp(34f), pBascule)
            }
        }
        // RACCROCHER (ou ANNULER pendant le choix de la ligne) : barre rouge pleine largeur
        pRond.color = if (appuye == 100) Couleurs.SANG else ROUGE
        cv.drawRect(marge, hautBarre, width - marge, basBarre, pRond)
        cv.drawText(if (c.state == Call.STATE_SELECT_PHONE_ACCOUNT) context.getString(R.string.ap_annuler) else context.getString(R.string.ap_raccrocher), width / 2f, hautBarre + hBarre / 2f + dp(5f), pBarre)
    }

    private val pBascule = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = pLigne.typeface; textSize = sp(13f); letterSpacing = 0.12f; textAlign = Paint.Align.RIGHT }

    private fun dessinerLignes(cv: Canvas, c: Call) {
        for ((i, k) in actions(c).withIndex()) {
            val yy = hautLignes + i * hLigne
            if (appuye == 200 + i) cv.drawRect(0f, yy, width.toFloat(), yy + hLigne, pFond)
            val base = yy + hLigne / 2f + dp(6f)
            var x = marge
            if (k.actif) { cv.drawRect(marge, base - dp(6f), marge + dp(16f), base - dp(4f), pSel); x += dp(26f) }
            pLigne.color = if (k.actif) Couleurs.BLANC else Couleurs.GRIS
            // Un message de refus trop long rétrécit pour tenir sur la ligne (jamais coupé : c'est ce qui sera envoyé)
            val place = width - marge - x
            val taille = pLigne.textSize
            if (pLigne.measureText(k.nom) > place) pLigne.textSize = taille * place / pLigne.measureText(k.nom)
            cv.drawText(k.nom, x, base, pLigne)
            pLigne.textSize = taille
        }
    }

    private fun lignes(t: String, place: Float): List<String> {
        if (pNom.measureText(t) <= place) return listOf(t)
        val mots = t.split(" "); var a = ""; var k = 0
        while (k < mots.size && pNom.measureText((a + " " + mots[k]).trim()) <= place) { a = (a + " " + mots[k]).trim(); k++ }
        if (a.isEmpty()) return listOf(t.take(pNom.breakText(t, true, place, null)))
        val b = mots.drop(k).joinToString(" ")
        return listOf(a, if (pNom.measureText(b) <= place) b else b.take(pNom.breakText(b, true, place - pNom.measureText("…"), null)) + "…")
    }

    // ---- Doigt
    private var appuye = -1    // 100 raccrocher, 101 refuser, 102 répondre, 200+ case, 0..11 touche
    private fun zone(x: Float, y: Float): Int {
        val c = Appels.principalAppel ?: return -1
        val surBarre = y >= hautBarre - dp(8f) && y < basBarre + dp(16f) && x >= marge - dp(8f) && x < width - marge + dp(8f)
        if (sonne) {
            if (surBarre) return if (x < width / 2f) 101 else 102
            if (y >= hautLignes && y < hautLignes + nbLignes * hLigne) return 200 + ((y - hautLignes) / hLigne).toInt()
            return -1
        }
        if (c.state == Call.STATE_DISCONNECTED) return -1
        if (surBarre) return 100
        if (clavierOuvert) {
            if (y >= hautTouches && y < hautTouches + 4 * hTouche && x >= marge && x < width - marge)
                return ((y - hautTouches) / hTouche).toInt().coerceIn(0, 3) * 3 + ((x - marge) / lTouche).toInt().coerceIn(0, 2)
            if (abs(y - yFermerClavier) < dp(24f) && x < width / 2f) return 300
            return -1
        }
        if (Appels.autreAppel != null && y >= yAutre - dp(8f) && y < yAutre + dp(44f)) return 400
        if (y >= hautLignes && y < hautLignes + nbLignes * hLigne) {
            val i = ((y - hautLignes) / hLigne).toInt()
            if (i in actions(c).indices) return 200 + i
        }
        return -1
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val c = Appels.principalAppel ?: return true
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                appuye = zone(e.x, e.y)
                if (appuye in 0..11) {
                    // Tonalité envoyée tant que le doigt est posé (menus vocaux "tapez 1")
                    val t = "123456789*0#"[appuye]
                    c.playDtmfTone(t); tonalites += t
                    performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                }
                invalidate()
            }
            MotionEvent.ACTION_UP -> {
                val z = zone(e.x, e.y)
                if (appuye in 0..11) c.stopDtmfTone()
                else if (z == appuye) when (z) {
                    100 -> Appels.raccrocher(c)
                    101 -> Appels.refuser(c)
                    102 -> Appels.repondre(c)
                    300 -> { clavierOuvert = false; performHapticFeedback(HapticFeedbackConstants.SEGMENT_TICK) }
                    400 -> { performHapticFeedback(HapticFeedbackConstants.SEGMENT_TICK); Appels.basculer() }
                    in 200..299 -> { performHapticFeedback(HapticFeedbackConstants.SEGMENT_TICK); actions(c).getOrNull(z - 200)?.faire() }
                }
                appuye = -1; invalidate()
            }
            MotionEvent.ACTION_CANCEL -> { if (appuye in 0..11) c.stopDtmfTone(); appuye = -1; invalidate() }
        }
        return true
    }
}
