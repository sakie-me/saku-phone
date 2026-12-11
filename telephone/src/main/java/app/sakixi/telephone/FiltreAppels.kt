package app.sakixi.telephone

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.CallLog
import android.provider.ContactsContract
import android.telecom.Call
import android.telecom.CallScreeningService

/*
 * Filtre des inconnus. Quand il est allumé, un appel d'un numéro qui n'est ni dans
 * les contacts, ni appelé depuis ce téléphone ces 30 derniers jours, ne sonne pas : il est refusé sans bruit, donc
 * l'appelant tombe sur la messagerie (l'annonce peut l'inviter à laisser un message ou à écrire).
 *
 * Deux garde-fous, parce qu'un filtre trop efficace peut faire manquer un appel important :
 *  - l'interrupteur est en haut de RÉCENTS, un toucher (pas caché dans des réglages) ;
 *  - chaque appel filtré laisse une trace visible : dans RÉCENTS (« FILTRÉ ») et une notification
 *    discrète avec RAPPELER.
 *
 * Rien ne sort du téléphone : Android pose la question à ce service, qui répond en regardant
 * seulement les contacts et le journal d'appels, sur place.
 */
class FiltreAppels : CallScreeningService() {
    override fun onScreenCall(d: Call.Details) {
        val laisser = CallResponse.Builder().build()
        if (d.callDirection != Call.Details.DIRECTION_INCOMING || !Filtre.actif(this)) { respondToCall(d, laisser); return }
        val n = d.handle?.schemeSpecificPart.orEmpty()
        if (n.isNotBlank() && Filtre.connu(this, n)) { respondToCall(d, laisser); return }
        respondToCall(d, CallResponse.Builder()
            .setDisallowCall(true)
            .setRejectCall(true)          // refusé : l'opérateur l'envoie sur la messagerie
            .setSkipCallLog(false)        // garde la trace dans RÉCENTS
            .setSkipNotification(true)    // pas de « appel manqué » d'Android : c'est notre notification qui le dit
            .build())
        Filtre.prevenir(this, n)
    }
}

object Filtre {
    private const val CANAL = "appel_filtre"

    fun actif(ctx: Context) = ctx.getSharedPreferences("tel", Context.MODE_PRIVATE).getBoolean("filtre", false)
    fun changer(ctx: Context, oui: Boolean) = ctx.getSharedPreferences("tel", Context.MODE_PRIVATE).edit().putBoolean("filtre", oui).apply()

    /** Dans les contacts, la messagerie, ou un numéro appelé depuis ce téléphone ces 30 derniers jours (un rappel attendu). */
    fun connu(ctx: Context, n: String): Boolean {
        if (estMessagerie(ctx, n)) return true
        val contact = runCatching {
            ctx.contentResolver.query(Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(n)),
                arrayOf(ContactsContract.PhoneLookup._ID), null, null, null)?.use { it.moveToFirst() }
        }.getOrNull()
        // Accès aux contacts impossible : dans le doute, on laisse sonner (ne jamais filtrer à l'aveugle).
        if (contact == null || contact) return true
        val pays = Indicatifs.pays(ctx)
        val depuis = System.currentTimeMillis() - 30L * 86_400_000L
        return runCatching {
            ctx.contentResolver.query(CallLog.Calls.CONTENT_URI, arrayOf(CallLog.Calls.NUMBER),
                "${CallLog.Calls.TYPE} = ? AND ${CallLog.Calls.DATE} > ?", arrayOf(CallLog.Calls.OUTGOING_TYPE.toString(), depuis.toString()), null)
                ?.use { c ->
                    var trouve = false
                    while (!trouve && c.moveToNext()) trouve = android.telephony.PhoneNumberUtils.areSamePhoneNumber(c.getString(0).orEmpty(), n, pays)
                    trouve
                } ?: false
        }.getOrDefault(false)
    }

    /** La trace visible : « Appel filtré », le numéro, RAPPELER. Silencieuse (ni son ni vibration). */
    fun prevenir(ctx: Context, n: String) = runCatching {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CANAL) == null)
            nm.createNotificationChannel(NotificationChannel(CANAL, ctx.getString(R.string.fi_canal), NotificationManager.IMPORTANCE_LOW))
        val qui = if (n.isBlank()) ctx.getString(R.string.numero_masque) else Repertoire.lisible(ctx, n).ifEmpty { n }
        val recents = PendingIntent.getActivity(ctx, 3,
            Intent(Intent.ACTION_VIEW).setClass(ctx, TelephoneActivity::class.java).setType(CallLog.Calls.CONTENT_TYPE)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE)
        val b = Notification.Builder(ctx, CANAL)
            .setSmallIcon(android.R.drawable.sym_call_missed)
            .setContentTitle(ctx.getString(R.string.fi_titre))
            .setContentText(qui)
            .setContentIntent(recents)
            .setAutoCancel(true)
            .setCategory(Notification.CATEGORY_MISSED_CALL)
        if (n.isNotBlank()) b.addAction(Notification.Action.Builder(null, ctx.getString(R.string.fi_rappeler), PendingIntent.getActivity(ctx, n.hashCode(),
            Intent(Intent.ACTION_CALL, Uri.fromParts("tel", n, null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE)).build())
        nm.notify("filtre", n.hashCode(), b.build())
    }

    /** RÉCENTS est sous les yeux : les traces de filtrage n'ont plus à rester. */
    fun effacer(ctx: Context) = runCatching {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.activeNotifications.filter { it.tag == "filtre" }.forEach { nm.cancel(it.tag, it.id) }
    }
}
