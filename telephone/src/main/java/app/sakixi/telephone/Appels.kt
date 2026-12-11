package app.sakixi.telephone

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Person
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.ContactsContract
import android.telecom.Call
import android.telecom.CallAudioState
import android.telecom.InCallService
import android.telecom.VideoProfile

/*
 * Le lien avec Android pendant les appels. Quand SAKIΞ Téléphone est l'appli téléphone par défaut,
 * Android lui confie chaque appel (sortant ou entrant) par ce service ; l'écran d'appel (AppelActivity)
 * ne fait qu'afficher l'état et envoyer les commandes.
 *
 * La sonnerie reste jouée par Android lui-même (pas de "IN_CALL_SERVICE_RINGING" dans le manifeste) :
 * une source de panne en moins. Le journal d'appels est aussi tenu par Android.
 */
class AppelService : InCallService() {
    override fun onCreate() { super.onCreate(); Appels.service = this }
    override fun onDestroy() { if (Appels.service === this) Appels.service = null; super.onDestroy() }

    override fun onCallAdded(call: Call) {
        Appels.ajouter(this, call)
        // Sortant : l'écran d'appel s'ouvre tout de suite. Entrant : la notification plein écran s'en charge
        // (écran verrouillé : l'écran d'appel ; téléphone en main : un bandeau RÉPONDRE / REFUSER).
        if (call.details.callDirection != Call.Details.DIRECTION_INCOMING)
            runCatching { startActivity(Intent(this, AppelActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    override fun onCallRemoved(call: Call) = Appels.retirer(this, call)

    @Deprecated("Remplacé par onCallEndpointChanged, mais encore fourni par Android 17")
    override fun onCallAudioStateChanged(audioState: CallAudioState?) { Appels.audio = audioState; Appels.prevenir() }
}

/** État partagé des appels, lu par l'écran d'appel. */
object Appels {
    var service: AppelService? = null
    val appels = mutableListOf<Call>()
    var audio: CallAudioState? = null
    private val principal = Handler(Looper.getMainLooper())
    private val ecouteurs = mutableSetOf<() -> Unit>()
    /** Début de la conversation (décroché), par appel, pour le chronomètre. */
    val debuts = HashMap<Call, Long>()

    fun ecouter(f: () -> Unit) { ecouteurs += f }
    fun oublier(f: () -> Unit) { ecouteurs -= f }
    fun prevenir() = principal.post { ecouteurs.toList().forEach { it() } }

    private val suivi = object : Call.Callback() {
        override fun onStateChanged(call: Call, state: Int) {
            if (state == Call.STATE_ACTIVE) debuts.putIfAbsent(call, System.currentTimeMillis())
            service?.let { Notifications.mettreAJour(it) }
            prevenir()
        }
        override fun onDetailsChanged(call: Call, details: Call.Details) { prevenir() }
    }

    fun ajouter(ctx: Context, call: Call) {
        appels += call
        call.registerCallback(suivi)
        if (call.state == Call.STATE_ACTIVE) debuts.putIfAbsent(call, System.currentTimeMillis())
        Notifications.mettreAJour(ctx)
        prevenir()
    }

    fun retirer(ctx: Context, call: Call) {
        call.unregisterCallback(suivi)
        appels -= call
        debuts -= call
        Notifications.mettreAJour(ctx)
        prevenir()
    }

    /** L'appel affiché : celui qui sonne d'abord, sinon l'actif, sinon le premier. */
    /** Les appels "de premier niveau" : les participants d'une conférence sont représentés par la conférence. */
    private val visibles get() = appels.filter { it.parent == null && it.state != Call.STATE_DISCONNECTED }

    /** L'appel affiché : celui qui sonne, sinon celui qui attend un choix de ligne, sinon l'actif, sinon le premier. */
    val principalAppel: Call?
        get() = visibles.let { v ->
            v.firstOrNull { it.state == Call.STATE_RINGING }
                ?: v.firstOrNull { it.state == Call.STATE_SELECT_PHONE_ACCOUNT }
                ?: v.firstOrNull { it.state in setOf(Call.STATE_DIALING, Call.STATE_CONNECTING, Call.STATE_NEW) }
                ?: v.firstOrNull { it.state == Call.STATE_ACTIVE } ?: v.firstOrNull()
                ?: appels.firstOrNull()
        }

    /** Le deuxième appel (en attente, ou en ligne pendant qu'un autre sonne). */
    val autreAppel: Call?
        get() { val p = principalAppel; return visibles.firstOrNull { it !== p } }

    /** Basculer entre l'appel en ligne et celui en attente. */
    fun basculer() {
        val p = principalAppel ?: return; val a = autreAppel ?: return
        if (p.details.can(Call.Details.CAPABILITY_SWAP_CONFERENCE)) p.swapConference()
        else if (a.state == Call.STATE_HOLDING) a.unhold()            // Android met l'autre en attente tout seul
        else if (p.state == Call.STATE_HOLDING) p.unhold()
    }

    /** Fusionner les deux appels en conférence, si l'opérateur le permet. */
    fun peutFusionner(): Boolean {
        val p = principalAppel ?: return false; val a = autreAppel ?: return false
        return p.details.can(Call.Details.CAPABILITY_MERGE_CONFERENCE) || p.conferenceableCalls.contains(a)
    }
    fun fusionner() {
        val p = principalAppel ?: return; val a = autreAppel ?: return
        if (p.conferenceableCalls.contains(a)) p.conference(a) else p.mergeConference()
    }

    fun repondre(c: Call) = c.answer(VideoProfile.STATE_AUDIO_ONLY)
    fun refuser(c: Call) = c.reject(false, null)
    fun raccrocher(c: Call) = c.disconnect()
    fun micro(coupe: Boolean) = service?.setMuted(coupe)
    @Suppress("DEPRECATION")
    fun sortie(route: Int) = service?.setAudioRoute(route)

    /** Le numéro d'un appel, et le nom du contact s'il est connu. */
    fun numero(c: Call): String = c.details.handle?.schemeSpecificPart.orEmpty()
    fun nom(ctx: Context, c: Call): String? {
        if (c.details.hasProperty(Call.Details.PROPERTY_CONFERENCE)) return ctx.getString(R.string.conference) + if (c.children.isNotEmpty()) " (${c.children.size})" else ""
        val n = numero(c).ifEmpty { return null }
        if (estMessagerie(ctx, n)) return ctx.getString(R.string.messagerie)
        return runCatching {
            ctx.contentResolver.query(
                Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(n)),
                arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null,
            )?.use { if (it.moveToFirst()) it.getString(0) else null }
        }.getOrNull()
    }
}

/** Le numéro de la messagerie vocale (lu via l'accès « téléphone » qu'Android donne à l'appli par défaut). */
@android.annotation.SuppressLint("MissingPermission")
fun estMessagerie(ctx: Context, n: String): Boolean = runCatching {
    val m = ctx.getSystemService(android.telephony.TelephonyManager::class.java)?.voiceMailNumber
    !m.isNullOrEmpty() && android.telephony.PhoneNumberUtils.areSamePhoneNumber(m, n, Indicatifs.pays(ctx))
}.getOrDefault(false)

/** Notifications d'appel : appel entrant (plein écran) et appel en cours (pour revenir à l'écran d'appel). */
object Notifications {
    private const val ENTRANT = "appel_entrant"
    private const val EN_COURS = "appel_en_cours"
    private const val ID = 1

    private fun canaux(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(ENTRANT) == null)
            nm.createNotificationChannel(NotificationChannel(ENTRANT, ctx.getString(R.string.ap_canal_entrant), NotificationManager.IMPORTANCE_HIGH).apply {
                setSound(null, null)              // la sonnerie, c'est Android qui la joue
                enableVibration(false)
            })
        if (nm.getNotificationChannel(EN_COURS) == null)
            nm.createNotificationChannel(NotificationChannel(EN_COURS, ctx.getString(R.string.ap_canal_cours), NotificationManager.IMPORTANCE_LOW))
    }

    private fun action(ctx: Context, quoi: String) = PendingIntent.getBroadcast(
        ctx, quoi.hashCode(), Intent(ctx, ActionAppel::class.java).setAction(quoi), PendingIntent.FLAG_IMMUTABLE)

    fun mettreAJour(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        val c = Appels.principalAppel
        if (c == null || c.state == Call.STATE_DISCONNECTED) {
            runCatching { Appels.service?.stopForeground(android.app.Service.STOP_FOREGROUND_REMOVE) }
            nm.cancel(ID); return
        }
        canaux(ctx)
        val ecran = PendingIntent.getActivity(ctx, 0,
            Intent(ctx, AppelActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE)
        val qui = Person.Builder().setName(Appels.nom(ctx, c) ?: Repertoire.lisible(ctx, Appels.numero(c)).ifEmpty { ctx.getString(R.string.numero_masque) }).setImportant(true).build()
        val b = if (c.state == Call.STATE_RINGING) {
            Notification.Builder(ctx, ENTRANT)
                .setStyle(Notification.CallStyle.forIncomingCall(qui, action(ctx, "refuser"), action(ctx, "repondre")))
                .setFullScreenIntent(ecran, true)
                .setCategory(Notification.CATEGORY_CALL)
        } else {
            // Style "appel en cours" : Android affiche alors la pastille d'appel dans la barre d'état,
            // visible depuis TOUTES les applis, qui ramène à l'écran d'appel (pour consulter autre chose pendant un appel).
            Notification.Builder(ctx, EN_COURS)
                .setStyle(Notification.CallStyle.forOngoingCall(qui, action(ctx, "raccrocher")))
                .setUsesChronometer(Appels.debuts[c] != null)
                .setWhen(Appels.debuts[c] ?: System.currentTimeMillis())
                .setCategory(Notification.CATEGORY_CALL)
        }
        b.setSmallIcon(android.R.drawable.sym_action_call).setOngoing(true).setContentIntent(ecran)
        // Les notifications de style appel doivent venir d'un service "au premier plan" (Android 14+), sinon
        // elles sont refusées sans bruit. On passe donc le service d'appel au premier plan avec elle.
        val ok = runCatching {
            val sv = Appels.service ?: error("pas de service")
            sv.startForeground(ID, b.build(), android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_PHONE_CALL)
        }.isSuccess || runCatching { nm.notify(ID, b.build()) }.isSuccess
        // Secours : notification simple, mais toujours avec RACCROCHER (jamais d'appel sans moyen de l'arrêter).
        if (!ok) runCatching {
            nm.notify(ID, Notification.Builder(ctx, EN_COURS).setContentTitle(qui.name).setContentText(ctx.getString(R.string.ap_canal_cours))
                .addAction(Notification.Action.Builder(null, ctx.getString(R.string.ap_raccrocher), action(ctx, "raccrocher")).build())
                .setSmallIcon(android.R.drawable.sym_action_call).setOngoing(true).setContentIntent(ecran).build())
        }
    }
}

/** Boutons des notifications : répondre, refuser, raccrocher. */
class ActionAppel : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent) {
        val c = Appels.principalAppel ?: return
        when (i.action) {
            "repondre" -> {
                Appels.repondre(c)
                ctx.startActivity(Intent(ctx, AppelActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            "refuser" -> Appels.refuser(c)
            "raccrocher" -> Appels.raccrocher(c)
        }
    }
}
