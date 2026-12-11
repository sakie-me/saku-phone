package app.sakixi.telephone

import android.content.Context
import android.provider.ContactsContract
import java.text.Normalizer
import java.util.Locale

/** Un contact qui a au moins un numéro. lettre = son groupe sur la roue (A…Z, # pour le reste). */
class Contact(val id: Long, val nom: String, val cle: String, val lettre: String)

class Numero(val numero: String, val etiquette: String)

/**
 * Une messagerie où se trouve le contact (WhatsApp, Signal, Telegram), lue dans le carnet d'Android :
 * ces applis y inscrivent leurs contacts. message / appel = lignes du carnet à "ouvrir" (null = absent).
 * Messenger n'inscrit rien : impossible de le proposer.
 */
class Messagerie(val nom: String, val paquet: String, val message: Pair<Long, String>?, val appel: Pair<Long, String>?)

private class Type(val nom: String, val paquet: String, val message: String, val appel: String)
private val MESSAGERIES = listOf(
    Type("WHATSAPP", "com.whatsapp", "vnd.android.cursor.item/vnd.com.whatsapp.profile", "vnd.android.cursor.item/vnd.com.whatsapp.voip.call"),
    Type("SIGNAL", "org.thoughtcrime.securesms", "vnd.android.cursor.item/vnd.org.thoughtcrime.securesms.contact", "vnd.android.cursor.item/vnd.org.thoughtcrime.securesms.call"),
    Type("TELEGRAM", "org.telegram.messenger", "vnd.android.cursor.item/vnd.org.telegram.messenger.android.profile", "vnd.android.cursor.item/vnd.org.telegram.messenger.android.call"),
)

fun sansAccents(s: String) =
    Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{M}"), "").lowercase(Locale.ROOT)

object Repertoire {
    /** Numéro mis en forme selon le pays du téléphone ("+32 493 45 23 55"), tel quel si inconnu. */
    fun lisible(ctx: Context, n: String): String {
        val pays = (ctx.getSystemService(android.telephony.TelephonyManager::class.java)?.networkCountryIso
            ?.takeIf { it.isNotEmpty() } ?: Locale.getDefault().country).uppercase(Locale.ROOT)
        return android.telephony.PhoneNumberUtils.formatNumber(n.filter { it.isDigit() || it == '+' }, pays) ?: n
    }

    /** Nom affiché d'un contact → son nom de famille (case séparée d'Android). Sert au choix « Prénom NOM »
     *  de l'option AFFICHAGE. Rempli à chaque lecture des contacts (hors du fil de l'écran). */
    @Volatile var familles: Map<String, String> = emptyMap()
        private set

    private fun lireFamilles(ctx: Context) {
        val m = HashMap<String, String>()
        runCatching {
            ctx.contentResolver.query(
                ContactsContract.Data.CONTENT_URI,
                arrayOf(ContactsContract.Data.DISPLAY_NAME_PRIMARY, ContactsContract.CommonDataKinds.StructuredName.FAMILY_NAME),
                "${ContactsContract.Data.MIMETYPE} = ?", arrayOf(ContactsContract.CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE), null,
            )?.use { c ->
                while (c.moveToNext()) {
                    val nom = c.getString(0)?.trim().orEmpty(); val fam = c.getString(1)?.trim().orEmpty()
                    if (nom.isNotEmpty() && fam.isNotEmpty()) m[nom] = fam
                }
            }
        }
        familles = m
    }

    fun contacts(ctx: Context): List<Contact> {
        lireFamilles(ctx)
        val res = ArrayList<Contact>()
        val favoris = ArrayList<Contact>()
        runCatching {
            ctx.contentResolver.query(
                ContactsContract.Contacts.CONTENT_URI,
                arrayOf(ContactsContract.Contacts._ID, ContactsContract.Contacts.DISPLAY_NAME_PRIMARY, ContactsContract.Contacts.STARRED),
                null, null, null,   // tous : quelqu'un qu'on ne connaît que par Discord ou VRChat est un contact aussi
            )?.use { c ->
                while (c.moveToNext()) {
                    val nom = c.getString(1)?.trim().orEmpty()
                    if (nom.isEmpty()) continue
                    val cle = sansAccents(nom)
                    val l = cle.firstOrNull()?.uppercaseChar() ?: '#'
                    res += Contact(c.getLong(0), nom, cle, if (l in 'A'..'Z') l.toString() else "#")
                    if (c.getInt(2) == 1) favoris += Contact(c.getLong(0), nom, cle, "★")
                }
            }
        }
        // A…Z dans l'ordre alphabétique (accents ignorés), puis "#" (chiffres, symboles) à la fin.
        // Les favoris (étoile d'Android, partagée avec les autres applis) en tête, groupe "★" du tambour ;
        // ils restent aussi à leur lettre.
        return favoris.sortedBy { it.cle } + res.sortedWith(compareBy({ it.lettre == "#" }, { it.cle }))
    }

    /** Le contact est-il en favori (étoile) ? */
    fun favori(ctx: Context, id: Long): Boolean = runCatching {
        ctx.contentResolver.query(android.content.ContentUris.withAppendedId(ContactsContract.Contacts.CONTENT_URI, id),
            arrayOf(ContactsContract.Contacts.STARRED), null, null, null)?.use { it.moveToFirst() && it.getInt(0) == 1 }
    }.getOrNull() == true

    /** Met ou retire l'étoile (vraie étoile d'Android : visible aussi dans les autres applis de contacts). */
    fun etoiler(ctx: Context, id: Long, oui: Boolean): Boolean = runCatching {
        ctx.contentResolver.update(android.content.ContentUris.withAppendedId(ContactsContract.Contacts.CONTENT_URI, id),
            android.content.ContentValues().apply { put(ContactsContract.Contacts.STARRED, if (oui) 1 else 0) }, null, null) > 0
    }.getOrDefault(false)

    fun contact(ctx: Context, id: Long): Contact? = runCatching {
        ctx.contentResolver.query(
            android.content.ContentUris.withAppendedId(ContactsContract.Contacts.CONTENT_URI, id),
            arrayOf(ContactsContract.Contacts.DISPLAY_NAME_PRIMARY), null, null, null,
        )?.use { c ->
            if (!c.moveToFirst()) return@use null
            val nom = c.getString(0)?.trim().orEmpty()
            val cle = sansAccents(nom)
            val l = cle.firstOrNull()?.uppercaseChar() ?: '#'
            Contact(id, nom, cle, if (l in 'A'..'Z') l.toString() else "#")
        }
    }.getOrNull()

    fun messageries(ctx: Context, id: Long): List<Messagerie> {
        val trouve = HashMap<String, Long>()   // type → ligne du carnet (la première suffit)
        runCatching {
            ctx.contentResolver.query(
                ContactsContract.Data.CONTENT_URI,
                arrayOf(ContactsContract.Data._ID, ContactsContract.Data.MIMETYPE),
                "${ContactsContract.Data.CONTACT_ID} = ? AND ${ContactsContract.Data.MIMETYPE} LIKE 'vnd.android.cursor.item/vnd.%'",
                arrayOf(id.toString()), null,
            )?.use { c -> while (c.moveToNext()) trouve.putIfAbsent(c.getString(1), c.getLong(0)) }
        }
        return MESSAGERIES.mapNotNull { t ->
            val m = trouve[t.message]?.let { it to t.message }
            val a = trouve[t.appel]?.let { it to t.appel }
            if (m == null && a == null) null else Messagerie(t.nom, t.paquet, m, a)
        }
    }

    /** Nom affiché d'un service de messagerie Android (protocole libre ou ancien protocole). */
    fun service(protocole: Int, libre: String?): String = when (protocole) {
        ContactsContract.CommonDataKinds.Im.PROTOCOL_CUSTOM -> libre?.trim()?.uppercase(Locale.FRENCH)?.takeIf { it.isNotEmpty() } ?: "AUTRE"
        ContactsContract.CommonDataKinds.Im.PROTOCOL_SKYPE -> "SKYPE"
        ContactsContract.CommonDataKinds.Im.PROTOCOL_JABBER -> "JABBER"
        ContactsContract.CommonDataKinds.Im.PROTOCOL_GOOGLE_TALK -> "GOOGLE TALK"
        ContactsContract.CommonDataKinds.Im.PROTOCOL_ICQ -> "ICQ"
        else -> "MESSAGERIE"
    }
    /** Le nom écrit dans le contact : « Discord », « VRChat »… (lisible aussi par les autres applis). */
    fun nomService(s: String): String = when (s.uppercase(Locale.FRENCH)) {
        "DISCORD" -> "Discord"; "VRCHAT" -> "VRChat"; "BLUESKY" -> "Bluesky"; "INSTAGRAM" -> "Instagram"; "X" -> "X"; "FACEBOOK" -> "Facebook"
        "SOUNDCLOUD" -> "SoundCloud"; "MIXCLOUD" -> "Mixcloud"; "TWITCH" -> "Twitch"; "YOUTUBE" -> "YouTube"; "TELEGRAM" -> "Telegram"
        else -> s.trim()
    }
    /** Les réseaux du contact (identifiants de messagerie et e-mails), pour la fiche. */
    fun reseaux(ctx: Context, id: Long): List<Reseau> = runCatching {
        val l = ArrayList<Reseau>()
        ctx.contentResolver.query(ContactsContract.Data.CONTENT_URI,
            arrayOf(ContactsContract.Data.MIMETYPE, ContactsContract.Data.DATA1, ContactsContract.Data.DATA5, ContactsContract.Data.DATA6),
            "${ContactsContract.Data.CONTACT_ID} = ? AND ${ContactsContract.Data.MIMETYPE} IN (?, ?)",
            arrayOf(id.toString(), ContactsContract.CommonDataKinds.Im.CONTENT_ITEM_TYPE, ContactsContract.CommonDataKinds.Email.CONTENT_ITEM_TYPE), null)
            ?.use { c -> while (c.moveToNext()) {
                val v = c.getString(1)?.trim().orEmpty(); if (v.isEmpty()) continue
                val s = if (c.getString(0) == ContactsContract.CommonDataKinds.Email.CONTENT_ITEM_TYPE) Reseaux.EMAIL else service(c.getInt(2), c.getString(3))
                if (l.none { it.service == s && it.valeur.equals(v, true) }) l += Reseau(s, v)
            } }
        l.sortedBy { Reseaux.SERVICES.indexOf(it.service).let { i -> if (i < 0) 99 else i } }
    }.getOrDefault(emptyList())

    fun numeros(ctx: Context, id: Long): List<Numero> {
        val res = ArrayList<Numero>()
        runCatching {
            ctx.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER, ContactsContract.CommonDataKinds.Phone.TYPE,
                    ContactsContract.CommonDataKinds.Phone.LABEL),
                "${ContactsContract.CommonDataKinds.Phone.CONTACT_ID} = ?", arrayOf(id.toString()),
                "${ContactsContract.CommonDataKinds.Phone.IS_SUPER_PRIMARY} DESC",
            )?.use { c ->
                while (c.moveToNext()) {
                    val n = c.getString(0)?.trim() ?: continue
                    // Le même numéro enregistré deux fois (espaces, +32 / 0…) : une seule ligne.
                    if (res.any { it.numero.filter(Char::isDigit).takeLast(9) == n.filter(Char::isDigit).takeLast(9) }) continue
                    val et = ContactsContract.CommonDataKinds.Phone.getTypeLabel(ctx.resources, c.getInt(1), c.getString(2)).toString()
                    res += Numero(lisible(ctx, n), et.uppercase(Locale.FRENCH))
                }
            }
        }
        return res
    }
}

// ---------------- Édition des contacts (dans SAKIΞ, pas d'appli tierce) ----------------

/** Un numéro en cours d'édition : dataId = sa ligne existante (null = nouveau). */
class NumEd(val dataId: Long?, var numero: String, var type: Int)

/** Un réseau en cours d'édition (Discord, VRChat, Bluesky…, ou e-mail). dataId null = nouveau. */
class ResEd(val dataId: Long?, var service: String, var valeur: String)

/** Un réseau affiché dans la fiche. */
class Reseau(val service: String, val valeur: String)

/**
 * Les réseaux proposés. Stockés au format standard d'Android
 * (identifiant de messagerie à protocole libre ; e-mail), donc synchronisés par DAVx5 comme le reste.
 * lien = l'adresse du profil à partir de l'identifiant ; null = pas d'adresse possible (on copie le pseudo).
 */
object Reseaux {
    const val EMAIL = "E-MAIL"
    val SERVICES = listOf("DISCORD", "VRCHAT", "BLUESKY", "X", "FACEBOOK", "INSTAGRAM", "SOUNDCLOUD", "MIXCLOUD", "TWITCH", "YOUTUBE", "TELEGRAM", EMAIL, "AUTRE")
    private fun sans(v: String) = v.trim().removePrefix("@")
    fun lien(service: String, v: String): String? {
        val t = v.trim()
        if (t.startsWith("http://") || t.startsWith("https://")) return t
        return when (service.uppercase()) {
            EMAIL -> "mailto:$t"
            "BLUESKY" -> "https://bsky.app/profile/${sans(t)}"
            "INSTAGRAM" -> "https://instagram.com/${sans(t)}"
            "X" -> "https://x.com/${sans(t)}"
            "FACEBOOK" -> "https://facebook.com/${sans(t)}"
            "SOUNDCLOUD" -> "https://soundcloud.com/${sans(t)}"
            "MIXCLOUD" -> "https://www.mixcloud.com/${sans(t)}/"
            "TWITCH" -> "https://twitch.tv/${sans(t)}"
            "YOUTUBE" -> "https://youtube.com/@${sans(t)}"
            "TELEGRAM" -> "https://t.me/${sans(t)}"
            else -> null
        }
    }
}

/** Un contact en cours d'édition. id = null : nouveau contact. rawId = la fiche brute qu'on modifie. */
class Edition(val id: Long?, val rawId: Long?, val nomId: Long?, var nom: String, val numeros: MutableList<NumEd>,
              val reseaux: MutableList<ResEd> = mutableListOf()) {
    fun copie() = Edition(id, rawId, nomId, nom, numeros.map { NumEd(it.dataId, it.numero, it.type) }.toMutableList(),
        reseaux.map { ResEd(it.dataId, it.service, it.valeur) }.toMutableList())
    fun pareil(o: Edition) = nom.trim() == o.nom.trim() &&
        numeros.filter { it.numero.isNotBlank() }.map { Triple(it.dataId, it.numero.trim(), it.type) } ==
        o.numeros.filter { it.numero.isNotBlank() }.map { Triple(it.dataId, it.numero.trim(), it.type) } &&
        reseaux.filter { it.valeur.isNotBlank() }.map { Triple(it.dataId, it.service.trim(), it.valeur.trim()) } ==
        o.reseaux.filter { it.valeur.isNotBlank() }.map { Triple(it.dataId, it.service.trim(), it.valeur.trim()) }
}

object Editeur {
    // Comptes tenus par les messageries : leurs fiches sont gérées par ces applis, on n'y touche pas.
    private val MESSAGERIES = listOf("whatsapp", "securesms", "signal", "telegram", "viber", "threema", "facebook", "skype", "duo", "meet")
    private fun messagerie(type: String?) = type != null && MESSAGERIES.any { type.contains(it, ignoreCase = true) }

    /** Le compte où créer un nouveau contact : celui qui en contient déjà le plus (Google en général), sinon le téléphone. */
    fun compteParDefaut(ctx: Context): Pair<String?, String?> = runCatching {
        val n = HashMap<Pair<String?, String?>, Int>()
        ctx.contentResolver.query(ContactsContract.RawContacts.CONTENT_URI,
            arrayOf(ContactsContract.RawContacts.ACCOUNT_TYPE, ContactsContract.RawContacts.ACCOUNT_NAME),
            "${ContactsContract.RawContacts.DELETED} = 0", null, null)?.use { c ->
            while (c.moveToNext()) { val k = c.getString(0) to c.getString(1); if (!messagerie(k.first)) n[k] = (n[k] ?: 0) + 1 }
        }
        n.maxByOrNull { it.value }?.key
    }.getOrNull() ?: (null to null)

    /** Lit le contact pour l'éditer : son nom et ses numéros, pris dans sa fiche principale (pas celles des messageries). */
    fun lire(ctx: Context, id: Long): Edition? = runCatching {
        // Fiches brutes du contact, hors messageries ; la principale = celle du compte par défaut, sinon la première.
        val bruts = ArrayList<Pair<Long, String?>>()
        ctx.contentResolver.query(ContactsContract.RawContacts.CONTENT_URI,
            arrayOf(ContactsContract.RawContacts._ID, ContactsContract.RawContacts.ACCOUNT_TYPE),
            "${ContactsContract.RawContacts.CONTACT_ID} = ? AND ${ContactsContract.RawContacts.DELETED} = 0", arrayOf(id.toString()), null)
            ?.use { c -> while (c.moveToNext()) if (!messagerie(c.getString(1))) bruts += c.getLong(0) to c.getString(1) }
        if (bruts.isEmpty()) return null
        val defaut = compteParDefaut(ctx).first
        val raw = (bruts.firstOrNull { it.second == defaut } ?: bruts.first()).first
        val ids = bruts.map { it.first }.toSet()
        var nom = ""; var nomId: Long? = null
        val nums = ArrayList<NumEd>()
        val res = ArrayList<ResEd>()
        ctx.contentResolver.query(ContactsContract.Data.CONTENT_URI,
            arrayOf(ContactsContract.Data._ID, ContactsContract.Data.RAW_CONTACT_ID, ContactsContract.Data.MIMETYPE,
                ContactsContract.Data.DATA1, ContactsContract.Data.DATA2, ContactsContract.Data.DATA5, ContactsContract.Data.DATA6),
            "${ContactsContract.Data.CONTACT_ID} = ?", arrayOf(id.toString()), null)?.use { c ->
            while (c.moveToNext()) {
                val r = c.getLong(1); if (r !in ids) continue
                when (c.getString(2)) {
                    ContactsContract.CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE ->
                        if (nomId == null || r == raw) { nomId = c.getLong(0).takeIf { r == raw } ?: nomId; nom = c.getString(3).orEmpty() }
                    ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE -> {
                        val n = c.getString(3)?.trim().orEmpty()
                        if (n.isNotEmpty() && nums.none { it.numero.filter(Char::isDigit) == n.filter(Char::isDigit) }) nums += NumEd(c.getLong(0), n, c.getInt(4))
                    }
                    ContactsContract.CommonDataKinds.Im.CONTENT_ITEM_TYPE -> c.getString(3)?.takeIf { it.isNotBlank() }?.let {
                        res += ResEd(c.getLong(0), Repertoire.service(c.getInt(5), c.getString(6)), it)
                    }
                    ContactsContract.CommonDataKinds.Email.CONTENT_ITEM_TYPE -> c.getString(3)?.takeIf { it.isNotBlank() }?.let {
                        res += ResEd(c.getLong(0), Reseaux.EMAIL, it)
                    }
                }
            }
        }
        // Une ligne de nom trouvée sur une autre fiche que la principale ne sert qu'à afficher le nom.
        Edition(id, raw, nomId, nom, nums, res)
    }.getOrNull()

    private fun insertReseau(r: ResEd, raw: Long?, back: Boolean): android.content.ContentProviderOperation {
        val b = android.content.ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
        if (back) b.withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0) else b.withValue(ContactsContract.Data.RAW_CONTACT_ID, raw)
        return if (r.service == Reseaux.EMAIL) b.withValue(ContactsContract.Data.MIMETYPE, ContactsContract.CommonDataKinds.Email.CONTENT_ITEM_TYPE)
            .withValue(ContactsContract.CommonDataKinds.Email.ADDRESS, r.valeur.trim())
            .withValue(ContactsContract.CommonDataKinds.Email.TYPE, ContactsContract.CommonDataKinds.Email.TYPE_OTHER).build()
        else b.withValue(ContactsContract.Data.MIMETYPE, ContactsContract.CommonDataKinds.Im.CONTENT_ITEM_TYPE)
            .withValue(ContactsContract.CommonDataKinds.Im.DATA, r.valeur.trim())
            .withValue(ContactsContract.CommonDataKinds.Im.TYPE, ContactsContract.CommonDataKinds.Im.TYPE_OTHER)
            .withValue(ContactsContract.CommonDataKinds.Im.PROTOCOL, ContactsContract.CommonDataKinds.Im.PROTOCOL_CUSTOM)
            .withValue(ContactsContract.CommonDataKinds.Im.CUSTOM_PROTOCOL, Repertoire.nomService(r.service)).build()
    }

    /** Enregistre ; rend l'identifiant du contact (nouveau ou existant), ou null en cas d'échec. */
    fun enregistrer(ctx: Context, e: Edition, avant: Edition?): Long? = runCatching {
        val PH = ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE
        val NM = ContactsContract.CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE
        val ops = ArrayList<android.content.ContentProviderOperation>()
        val nums = e.numeros.filter { it.numero.isNotBlank() }
        val nom = e.nom.trim()
        if (e.id == null) {
            val (type, compte) = compteParDefaut(ctx)
            ops += android.content.ContentProviderOperation.newInsert(ContactsContract.RawContacts.CONTENT_URI)
                .withValue(ContactsContract.RawContacts.ACCOUNT_TYPE, type).withValue(ContactsContract.RawContacts.ACCOUNT_NAME, compte).build()
            if (nom.isNotEmpty()) ops += android.content.ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0).withValue(ContactsContract.Data.MIMETYPE, NM)
                .withValue(ContactsContract.CommonDataKinds.StructuredName.DISPLAY_NAME, nom).build()
            for (n in nums) ops += android.content.ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0).withValue(ContactsContract.Data.MIMETYPE, PH)
                .withValue(ContactsContract.CommonDataKinds.Phone.NUMBER, n.numero.trim())
                .withValue(ContactsContract.CommonDataKinds.Phone.TYPE, n.type).build()
            for (r in e.reseaux) if (r.valeur.isNotBlank() && r.service.isNotBlank()) ops += insertReseau(r, null, back = true)
            val res = ctx.contentResolver.applyBatch(ContactsContract.AUTHORITY, ops)
            val raw = android.content.ContentUris.parseId(res[0].uri!!)
            return ctx.contentResolver.query(ContactsContract.RawContacts.CONTENT_URI, arrayOf(ContactsContract.RawContacts.CONTACT_ID),
                "${ContactsContract.RawContacts._ID} = ?", arrayOf(raw.toString()), null)?.use { if (it.moveToFirst()) it.getLong(0) else null }
        }
        val raw = e.rawId ?: return null
        // Le nom
        if (avant == null || nom != avant.nom.trim()) {
            if (e.nomId != null) ops += android.content.ContentProviderOperation.newUpdate(ContactsContract.Data.CONTENT_URI)
                .withSelection("${ContactsContract.Data._ID} = ?", arrayOf(e.nomId.toString()))
                .withValue(ContactsContract.CommonDataKinds.StructuredName.DISPLAY_NAME, nom)
                // Prénom/nom recalculés par Android à partir du nom complet
                .withValue(ContactsContract.CommonDataKinds.StructuredName.GIVEN_NAME, null)
                .withValue(ContactsContract.CommonDataKinds.StructuredName.FAMILY_NAME, null)
                .withValue(ContactsContract.CommonDataKinds.StructuredName.MIDDLE_NAME, null)
                .withValue(ContactsContract.CommonDataKinds.StructuredName.PREFIX, null)
                .withValue(ContactsContract.CommonDataKinds.StructuredName.SUFFIX, null).build()
            else ops += android.content.ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                .withValue(ContactsContract.Data.RAW_CONTACT_ID, raw).withValue(ContactsContract.Data.MIMETYPE, NM)
                .withValue(ContactsContract.CommonDataKinds.StructuredName.DISPLAY_NAME, nom).build()
        }
        // Les numéros : supprimés, modifiés, ajoutés
        val gardes = nums.mapNotNull { it.dataId }.toSet()
        avant?.numeros?.forEach { a -> if (a.dataId != null && a.dataId !in gardes)
            ops += android.content.ContentProviderOperation.newDelete(ContactsContract.Data.CONTENT_URI)
                .withSelection("${ContactsContract.Data._ID} = ?", arrayOf(a.dataId.toString())).build() }
        for (n in nums) {
            val a = avant?.numeros?.firstOrNull { it.dataId != null && it.dataId == n.dataId }
            if (n.dataId == null) ops += android.content.ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                .withValue(ContactsContract.Data.RAW_CONTACT_ID, raw).withValue(ContactsContract.Data.MIMETYPE, PH)
                .withValue(ContactsContract.CommonDataKinds.Phone.NUMBER, n.numero.trim())
                .withValue(ContactsContract.CommonDataKinds.Phone.TYPE, n.type).build()
            else if (a == null || a.numero.trim() != n.numero.trim() || a.type != n.type)
                ops += android.content.ContentProviderOperation.newUpdate(ContactsContract.Data.CONTENT_URI)
                    .withSelection("${ContactsContract.Data._ID} = ?", arrayOf(n.dataId.toString()))
                    .withValue(ContactsContract.CommonDataKinds.Phone.NUMBER, n.numero.trim())
                    .withValue(ContactsContract.CommonDataKinds.Phone.TYPE, n.type)
                    .withValue(ContactsContract.CommonDataKinds.Phone.LABEL, null).build()
        }
        // Les réseaux : supprimés, modifiés (= remplacés), ajoutés
        val resGardes = e.reseaux.filter { it.valeur.isNotBlank() && it.service.isNotBlank() }
        for (a in avant?.reseaux.orEmpty()) {
            val n = resGardes.firstOrNull { it.dataId == a.dataId }
            if (a.dataId != null && (n == null || n.valeur.trim() != a.valeur.trim() || n.service.trim() != a.service.trim()))
                ops += android.content.ContentProviderOperation.newDelete(ContactsContract.Data.CONTENT_URI)
                    .withSelection("${ContactsContract.Data._ID} = ?", arrayOf(a.dataId.toString())).build()
        }
        for (n in resGardes) {
            val a = avant?.reseaux?.firstOrNull { it.dataId != null && it.dataId == n.dataId }
            if (a == null || a.valeur.trim() != n.valeur.trim() || a.service.trim() != n.service.trim()) ops += insertReseau(n, raw, back = false)
        }
        if (ops.isNotEmpty()) ctx.contentResolver.applyBatch(ContactsContract.AUTHORITY, ops)
        e.id
    }.getOrNull()

    /** Supprime le contact (toutes ses fiches). Irréversible : demandé après confirmation. */
    fun supprimer(ctx: Context, id: Long): Boolean = runCatching {
        ctx.contentResolver.delete(android.content.ContentUris.withAppendedId(ContactsContract.Contacts.CONTENT_URI, id), null, null) > 0
    }.getOrDefault(false)
}
