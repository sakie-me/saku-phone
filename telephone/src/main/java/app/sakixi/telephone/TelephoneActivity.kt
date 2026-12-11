package app.sakixi.telephone

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.view.WindowInsets
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.view.Gravity
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import app.sakixi.Couleurs
import android.window.OnBackInvokedDispatcher
import app.sakixi.COURBE

/**
 * SAKIΞ Téléphone, étape 1 : contacts (roue à lettres) et fiche avec appel.
 * Pendant l'appel, c'est encore l'appli téléphone par défaut (Fossify) qui affiche l'écran d'appel ;
 * les étapes suivantes le reprendront (voir LISEZ-MOI.md du projet).
 */
class TelephoneActivity : Activity() {
    override fun attachBaseContext(base: android.content.Context) = super.attachBaseContext(app.sakixi.TexteSysteme.contexte(base))

    private lateinit var liste: ListeContacts
    private lateinit var fiche: FicheContact
    private lateinit var editeur: EditeurContact
    private lateinit var options: PanneauOptions
    private lateinit var clavier: Clavier
    private lateinit var onglets: Onglets
    private lateinit var recents: ListeRecents
    private lateinit var bloques: ListeRecents
    private lateinit var menu: Menu
    private lateinit var recherche: LinearLayout
    private lateinit var champ: EditText
    private lateinit var resultats: LinearLayout
    private lateinit var mono: Typeface
    private var tous: List<Contact> = emptyList()
    private var trouves: List<Contact> = emptyList()
    private var clavierVu = false
    private fun dp(v: Float) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(etat: Bundle?) {
        super.onCreate(etat)
        mono = Typeface.createFromAsset(assets, "mono.ttf")
        val monoLeger = Typeface.createFromAsset(assets, "mono-light.ttf")
        liste = ListeContacts(this, mono) { ouvrirFiche(it) }
        fiche = FicheContact(this, mono, monoLeger, retour = { fermerFiche() }, appeler = { appeler(it) }, ecrire = { ecrire(it) },
            ouvrirLigne = { (id, type), paquet ->
                // Droit dans l'appli (sans la question "ouvrir avec…").
                runCatching { startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(
                    android.content.ContentUris.withAppendedId(android.provider.ContactsContract.Data.CONTENT_URI, id), type).setPackage(paquet)) }
            })
        fiche.visibility = View.GONE
        fiche.modifier = { fiche.contact?.let { modifierContact(it.id) } }
        fiche.ouvrirReseau = { r ->
            val lien = Reseaux.lien(r.service, r.valeur)
            val ouvert = lien != null && runCatching {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(lien)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true
            }.getOrDefault(false)
            // Pas d'adresse de profil (Discord, VRChat…) : le pseudo est copié, prêt à coller dans l'appli.
            if (!ouvert) {
                getSystemService(android.content.ClipboardManager::class.java)
                    .setPrimaryClip(android.content.ClipData.newPlainText(r.service, r.valeur))
                android.widget.Toast.makeText(this, getString(R.string.ta_copie, r.service), android.widget.Toast.LENGTH_SHORT).show()
            }
        }
        fiche.basculerFavori = {
            fiche.contact?.let { ct ->
                if (checkSelfPermission(Manifest.permission.WRITE_CONTACTS) != PackageManager.PERMISSION_GRANTED)
                    requestPermissions(arrayOf(Manifest.permission.WRITE_CONTACTS), 3)
                else if (Repertoire.etoiler(this, ct.id, !fiche.favori)) {
                    fiche.favori = !fiche.favori
                    Thread { val l = Repertoire.contacts(this); runOnUiThread { tous = l; liste.contacts = l } }.start()
                }
            }
        }
        liste.ouvrirRecherche = { ouvrirRecherche() }
        clavier = Clavier(this, mono, monoLeger, appeler = { appeler(it) }, messagerie = {
            // "voicemail:" : Android compose le numéro de messagerie de l'opérateur, quel qu'il soit.
            appelerUri(Uri.fromParts("voicemail", "", null))
        })
        clavier.visibility = View.GONE
        recents = ListeRecents(this, mono, monoLeger) { r ->
            val c = JournalAppels.chercher(this, r.numero).second?.let { Repertoire.contact(this, it) }
            if (c != null) { ouvrirFiche(c); fiche.origine = getString(R.string.tab_recents) }
            else { clavier.numero = r.numero; onglets.poser(1); montrer(1) }   // inconnu : le numéro prêt dans le clavier
        }
        recents.visibility = View.GONE
        menu = Menu(this, mono, monoLeger).apply { visibility = View.GONE }
        recents.appuiLong = { menuRecent(it) }
        recents.surLien = { ouvrirBloques() }
        // Filtre des inconnus : l'interrupteur, à portée d'un toucher.
        recents.surLienGauche = {
            Filtre.changer(this, !Filtre.actif(this)); majFiltre()
            android.widget.Toast.makeText(this, if (Filtre.actif(this)) getString(R.string.ta_filtre_on) else getString(R.string.ta_filtre_off), android.widget.Toast.LENGTH_SHORT).show()
        }
        majFiltre()
        editeur = EditeurContact(this, mono, monoLeger,
            annuler = { quitterEditeur() },
            enregistrer = { enregistrerContact(it) },
            supprimer = { e -> e.id?.let { id ->
                menu.ouvrir(e.nom.ifBlank { getString(R.string.ta_ce_contact) }, getString(R.string.ta_efface), listOf(
                    Menu.Action(getString(R.string.ta_supprimer), rouge = true) {
                        Thread { val ok = Editeur.supprimer(this, id); runOnUiThread {
                            if (ok) { editeur.fermer(); fiche.visibility = View.GONE; rechargerContacts() }
                        } }.start()
                    },
                    Menu.Action(getString(R.string.ta_annuler)) {},
                )) } },
            choisirService = { choix ->
                menu.ouvrir(getString(R.string.ta_ajouter_reseau), "", Reseaux.SERVICES.map { s -> Menu.Action(if (s == "AUTRE") getString(R.string.autre) else s) { choix(s) } })
            })
        liste.lien = getString(R.string.ta_nouveau)
        liste.surLien = { nouveauContact(null) }
        // Numéros bloqués : panneau par-dessus RÉCENTS ; un toucher ou un appui long = débloquer, copier…
        bloques = ListeRecents(this, mono, monoLeger) { menuBloque(it) }.apply {
            visibility = View.GONE; retour = getString(R.string.tab_recents); titre = getString(R.string.ta_bloques_titre); texteVide = getString(R.string.ta_aucun_bloque)
            info = { r -> if (r.nom != null) Repertoire.lisible(this@TelephoneActivity, r.numero).ifEmpty { r.numero } else getString(R.string.re_bloque) }
            surRetour = { fermerBloques() }
        }
        bloques.appuiLong = { menuBloque(it) }
        onglets = Onglets(this, mono, listOf(getString(R.string.tab_contacts), getString(R.string.tab_clavier), getString(R.string.tab_recents))) { montrer(it) }
        options = PanneauOptions(this, mono, monoLeger) { options.fermer() }
        options.filtreChange = { majFiltre() }
        options.affichageChange = { liste.invalidate(); recents.invalidate(); bloques.invalidate() }
        onglets.ouvrirOptions = { fermerRecherche(); options.ouvrir() }
        onglets.ouvrirAppel = { startActivity(Intent(this, AppelActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        setContentView(FrameLayout(this).also { racine ->
            racine.viewTreeObserver.addOnPreDrawListener(object : android.view.ViewTreeObserver.OnPreDrawListener {
                override fun onPreDraw(): Boolean {   // une seule fois, une fois toutes les couches posées
                    racine.viewTreeObserver.removeOnPreDrawListener(this)
                    app.sakixi.masquerLeCouvert(racine, listOf(recherche, bloques, fiche, editeur, options, menu))
                    return true
                }
            })
        }.apply {
            addView(liste, FrameLayout.LayoutParams(-1, -1))
            addView(clavier, FrameLayout.LayoutParams(-1, -1))
            addView(recents, FrameLayout.LayoutParams(-1, -1))
            addView(onglets, FrameLayout.LayoutParams(-1, -1))
            addView(construireRecherche(), FrameLayout.LayoutParams(-1, -1))
            addView(bloques, FrameLayout.LayoutParams(-1, -1))
            addView(fiche, FrameLayout.LayoutParams(-1, -1))
            addView(editeur, FrameLayout.LayoutParams(-1, -1))
            addView(options, FrameLayout.LayoutParams(-1, -1))
            addView(menu, FrameLayout.LayoutParams(-1, -1))
        })
        venueDeSakixi(); ouvrirDemande(intent)
        window.insetsController?.hide(WindowInsets.Type.statusBars())
        onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) {
            if (menu.ouvert) menu.fermer()
            else if (editeur.ouvert) quitterEditeur()
            else if (options.ouvert) options.fermer()
            else if (fiche.visibility == View.VISIBLE) fermerFiche()
            else if (bloques.visibility == View.VISIBLE) fermerBloques()
            else if (recherche.visibility == View.VISIBLE) fermerRecherche()
            // Arrivée sur le clavier depuis les récents : le retour y ramène, il ne quitte pas l'appli.
            else if (historique.isNotEmpty()) { val i = historique.removeLast(); onglets.poser(i); montrer(i, retour = true) }
            // Au bout : le retour ne quitte JAMAIS vers l'accueil d'Android (on y va en glissant depuis le bas).
            // Seule exception : ouverte par une autre appli (lien "tel:"), on rend la main à cette appli.
            else if (ouverteParAutreAppli) { ouverteParAutreAppli = false; finish() }
        }
    }

    private val autorisations = arrayOf(Manifest.permission.READ_CONTACTS, Manifest.permission.CALL_PHONE, Manifest.permission.POST_NOTIFICATIONS)
    private fun aLesContacts() = checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    // ---- Appel en cours : l'onglet rouge "APPEL 01:23", remis à jour chaque seconde
    private val majAppel = { majOngletAppel() }
    private val ticAppel = object : Runnable { override fun run() { majOngletAppel(); onglets.postDelayed(this, 1000) } }
    private fun majOngletAppel() {
        val c = Appels.principalAppel?.takeIf { it.state != android.telecom.Call.STATE_DISCONNECTED }
        onglets.appel = c?.let { a ->
            if (a.state == android.telecom.Call.STATE_RINGING) getString(R.string.ap_entrant)
            else Appels.debuts[a]?.let { val t = (System.currentTimeMillis() - it) / 1000; getString(R.string.ta_appel_chrono, t / 60, t % 60) } ?: getString(R.string.ap_appel_pp)
        }
    }
    override fun onStart() { super.onStart(); Appels.ecouter(majAppel); onglets.post(ticAppel) }
    override fun onStop() { options.garder(); Appels.oublier(majAppel); onglets.removeCallbacks(ticAppel); super.onStop() }

    private fun majFiltre() {
        val oui = Filtre.actif(this)
        recents.lienGauche = if (oui) getString(R.string.ta_inconnus_filtres) else getString(R.string.ta_filtre_non)
        recents.lienGaucheAllume = oui
    }

    /** Le journal d'appels (accès accordé d'office à l'appli téléphone par défaut). */
    private fun lireRecents() {
        if (checkSelfPermission(Manifest.permission.READ_CALL_LOG) != PackageManager.PERMISSION_GRANTED) {
            recents.vide = getString(R.string.ta_autoriser_journal)
            recents.toucherVide = { requestPermissions(arrayOf(Manifest.permission.READ_CALL_LOG), 2) }
            return
        }
        recents.vide = null
        JournalAppels.dernier?.let { if (recents.recents !== it) recents.recents = it }    // aussitôt, depuis la mémoire
        Thread {
            val l = JournalAppels.lire(this); JournalAppels.dernier = l
            val b = JournalAppels.bloques(this)
            runOnUiThread {
                recents.recents = l
                recents.lien = if (b.isEmpty()) null else getString(R.string.ta_bloques_lien, b.size)
                if (bloques.visibility == View.VISIBLE) bloques.recents = b
            }
        }.start()
        if (recents.visibility == View.VISIBLE) appelsManquesVus()
    }

    /** Les récents sont sous les yeux : les appels manqués sont vus, leur notification s'efface (rôle d'appli par défaut). */
    private fun appelsManquesVus() {
        runCatching { getSystemService(android.telecom.TelecomManager::class.java)?.cancelMissedCallsNotification() }
        Filtre.effacer(this)
        Thread {
            runCatching {
                contentResolver.update(android.provider.CallLog.Calls.CONTENT_URI,
                    android.content.ContentValues().apply { put(android.provider.CallLog.Calls.NEW, 0); put(android.provider.CallLog.Calls.IS_READ, 1) },
                    "${android.provider.CallLog.Calls.NEW} = 1 AND ${android.provider.CallLog.Calls.TYPE} = ${android.provider.CallLog.Calls.MISSED_TYPE}", null)
            }
        }.start()
    }

    override fun onResume() {
        super.onResume()
        lireRecents()          // préchargé dès l'ouverture : l'onglet RÉCENTS est prêt avant qu'on le touche
        if (!aLesContacts()) {
            liste.vide = getString(R.string.ta_autoriser_contacts)
            liste.toucherVide = {
                if (shouldShowRequestPermissionRationale(Manifest.permission.READ_CONTACTS) ||
                    !getSharedPreferences("tel", MODE_PRIVATE).getBoolean("demande", false)) {
                    getSharedPreferences("tel", MODE_PRIVATE).edit().putBoolean("demande", true).apply()
                    requestPermissions(autorisations, 1)
                } else startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
            }
            if (!getSharedPreferences("tel", MODE_PRIVATE).getBoolean("demande", false)) liste.toucherVide()
            return
        }
        Thread {
            val l = Repertoire.contacts(this)
            runOnUiThread { tous = l; liste.vide = if (l.isEmpty()) getString(R.string.ta_aucun_contact) else null; liste.contacts = l }
        }.start()
    }

    // ---- Gestion des contacts, dans SAKIΞ (pas d'appli tierce pour ça)
    private fun peutEcrireContacts(): Boolean {
        if (checkSelfPermission(Manifest.permission.WRITE_CONTACTS) == PackageManager.PERMISSION_GRANTED) return true
        requestPermissions(arrayOf(Manifest.permission.WRITE_CONTACTS), 3); return false
    }
    private fun modifierContact(id: Long) {
        if (!peutEcrireContacts()) return
        Thread { val e = Editeur.lire(this, id); runOnUiThread { if (e != null) editeur.ouvrir(e) } }.start()
    }
    private fun nouveauContact(numero: String?) {
        if (!peutEcrireContacts()) return
        editeur.ouvrir(Edition(null, null, null, "",
            mutableListOf(NumEd(null, numero.orEmpty(), android.provider.ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE))))
    }
    /** Annuler / geste retour : si des changements ne sont pas enregistrés, on demande. */
    private fun quitterEditeur() {
        if (!editeur.modifie) { editeur.fermer(); return }
        menu.ouvrir(getString(R.string.ta_pas_enregistre), getString(R.string.ta_perdus), listOf(
            Menu.Action(getString(R.string.ta_abandonner), rouge = true) { editeur.fermer() },
            Menu.Action(getString(R.string.ta_continuer)) {},
        ))
    }
    private fun enregistrerContact(e: Edition) {
        if (e.nom.isBlank() && e.numeros.all { it.numero.isBlank() }) { editeur.fermer(); return }
        val avant = if (e.id == null) null else Editeur.lire(this, e.id)
        Thread {
            val id = Editeur.enregistrer(this, e, avant)
            val c = id?.let { Repertoire.contact(this, it) }
            runOnUiThread {
                editeur.fermer()
                rechargerContacts()
                if (c != null) { val o = if (fiche.visibility == View.VISIBLE) fiche.origine else getString(R.string.tab_contacts); ouvrirFiche(c, anime = fiche.visibility != View.VISIBLE); fiche.origine = o }
            }
        }.start()
    }
    private fun rechargerContacts() {
        Thread { val l = Repertoire.contacts(this); runOnUiThread { tous = l; liste.vide = if (l.isEmpty()) getString(R.string.ta_aucun_contact) else null; liste.contacts = l } }.start()
    }

    private fun ouvrirBloques() {
        Thread { val b = JournalAppels.bloques(this); runOnUiThread { bloques.recents = b } }.start()
        bloques.visibility = View.VISIBLE
    }
    private fun fermerBloques() { bloques.visibility = View.GONE }

    /** Un numéro bloqué touché : le débloquer (et quelques actions utiles). */
    private fun menuBloque(r: Recent) {
        val n = r.numero
        val lisible = Repertoire.lisible(this, n).ifEmpty { n }
        menu.ouvrir(r.nom ?: lisible, if (r.nom != null) lisible else getString(R.string.re_bloque), listOf(
            Menu.Action(getString(R.string.ta_debloquer)) {
                runCatching { android.provider.BlockedNumberContract.unblock(this, n) }
                lireRecents()
                Thread { val b = JournalAppels.bloques(this); runOnUiThread { bloques.recents = b } }.start()
            },
            Menu.Action(getString(R.string.ta_copier)) {
                getSystemService(android.content.ClipboardManager::class.java)
                    .setPrimaryClip(android.content.ClipData.newPlainText("numéro", n))
            },
        ))
    }

    /** Appui long sur un appel récent : les actions sur ce numéro. */
    private fun menuRecent(r: Recent) {
        val n = r.numero
        val lisible = Repertoire.lisible(this, n).ifEmpty { n }
        if (n.isBlank()) return                              // numéro masqué : rien à faire
        val bloque = runCatching { android.provider.BlockedNumberContract.isBlocked(this, n) }.getOrDefault(false)
        val l = mutableListOf<Menu.Action>()
        l += if (bloque) Menu.Action(getString(R.string.ta_debloquer)) {
            runCatching { android.provider.BlockedNumberContract.unblock(this, n) }
            lireRecents()
        } else Menu.Action(getString(R.string.ta_bloquer), rouge = true) {
            // Liste de blocage d'Android : plus d'appels ni de SMS de ce numéro (réservé à l'appli téléphone par défaut).
            runCatching { contentResolver.insert(android.provider.BlockedNumberContract.BlockedNumbers.CONTENT_URI,
                android.content.ContentValues().apply { put(android.provider.BlockedNumberContract.BlockedNumbers.COLUMN_ORIGINAL_NUMBER, n) }) }
            lireRecents()
        }
        if (JournalAppels.chercher(this, n).second == null) l += Menu.Action(getString(R.string.ta_ajouter_contacts)) { nouveauContact(n) }
        l += Menu.Action(getString(R.string.ta_sms)) { ecrire(n) }
        l += Menu.Action(getString(R.string.ta_copier)) {
            getSystemService(android.content.ClipboardManager::class.java)
                .setPrimaryClip(android.content.ClipData.newPlainText("numéro", n))
        }
        l += Menu.Action(getString(R.string.ta_suppr_hist)) { if (JournalAppels.supprimer(this, r)) lireRecents() }
        menu.ouvrir(r.nom ?: lisible, if (r.nom != null) lisible else (if (bloque) getString(R.string.re_bloque) else ""), l)
    }

    /** Onglet où le geste retour doit ramener (quand on a été envoyée ailleurs par un toucher). */
    // Historique des onglets visités : le geste retour le remonte pas à pas (règle : le retour ramène TOUJOURS
    // au panneau d'avant ; l'appli ne se ferme que quand il n'y a plus rien derrière).
    private val historique = ArrayDeque<Int>()
    private var courant = 0
    private var ouverteParAutreAppli = false

    /** Onglet choisi : le contenu change instantanément. */
    private fun montrer(i: Int, retour: Boolean = false) {
        if (!retour && i != courant) {
            historique.remove(i); historique.remove(courant)   // pas de boucles A→B→A→B : chaque onglet n'y figure qu'une fois
            historique.addLast(courant)
        }
        courant = i
        liste.visibility = if (i == 0) View.VISIBLE else View.GONE
        clavier.visibility = if (i == 1) View.VISIBLE else View.GONE
        recents.visibility = if (i == 2) View.VISIBLE else View.GONE
        if (i == 2) lireRecents()
        if (i != 2) bloques.visibility = View.GONE
    }

    // ---- Fiche demandée par la recherche du lanceur : extra "contact" = identifiant du contact.
    override fun onNewIntent(i: Intent) { super.onNewIntent(i); setIntent(i); venueDeSakixi(); ouvrirDemande(i) }

    /** Ouverte depuis le lanceur SAKIΞ : au bout de l'historique, le retour ramène à SAKIΞ (le panneau d'avant).
     *  Ouverte depuis l'accueil d'Android : le retour au bout ne fait rien . */
    private fun venueDeSakixi() {
        if (referrer?.host == "app.sakixi") { ouverteParAutreAppli = true; historique.clear() }
        else if (intent?.action == Intent.ACTION_MAIN) ouverteParAutreAppli = false
    }
    private fun ouvrirDemande(i: Intent?) {
        // "AJOUTER UN APPEL" depuis l'écran d'appel : le clavier, vide.
        if (i?.getBooleanExtra("clavier", false) == true) {
            i.removeExtra("clavier")
            fermerRecherche(); if (fiche.visibility == View.VISIBLE) fiche.visibility = View.GONE
            clavier.numero = ""; onglets.poser(1, anime = false); montrer(1)
            return
        }
        // Notification d'appel manqué touchée : l'historique des appels, onglet RÉCENTS.
        if (i?.action == Intent.ACTION_VIEW && i.type == android.provider.CallLog.Calls.CONTENT_TYPE) {
            fermerRecherche(); if (fiche.visibility == View.VISIBLE) fiche.visibility = View.GONE
            onglets.poser(2, anime = false); montrer(2)
            i.action = Intent.ACTION_MAIN
            return
        }
        // "Composer ce numéro" venu d'une autre appli (lien tel:, bouton d'un site…) : clavier, numéro prêt.
        if (i?.action == Intent.ACTION_DIAL || i?.action == Intent.ACTION_VIEW) {
            fermerRecherche(); if (fiche.visibility == View.VISIBLE) fiche.visibility = View.GONE
            onglets.poser(1, anime = false); montrer(1); historique.clear(); ouverteParAutreAppli = true   // venu d'une autre appli : le retour y repart
            clavier.numero = i.data?.schemeSpecificPart.orEmpty()
            i.action = Intent.ACTION_MAIN
            return
        }
        // Développement : "--ez role true" ouvre la demande d'Android pour devenir l'appli téléphone par défaut.
        if (i?.getBooleanExtra("role", false) == true) {
            i.removeExtra("role")
            val rm = getSystemService(android.app.role.RoleManager::class.java)
            if (!rm.isRoleHeld(android.app.role.RoleManager.ROLE_DIALER))
                startActivityForResult(rm.createRequestRoleIntent(android.app.role.RoleManager.ROLE_DIALER), 7)
        }
        val id = i?.getLongExtra("contact", -1L) ?: -1L
        if (id < 0 || !aLesContacts()) return
        i?.removeExtra("contact")
        Thread {
            val c = Repertoire.contact(this, id) ?: return@Thread
            runOnUiThread { fermerRecherche(); ouvrirFiche(c, anime = false) }
        }.start()
    }

    // ---- Recherche dans les contacts seulement (même style que celle du lanceur).
    private fun construireRecherche(): View {
        recherche = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Couleurs.FOND)
            visibility = View.GONE
            isClickable = true
            setPadding(dp(28f), dp(72f), dp(28f), 0)
            setOnApplyWindowInsetsListener { v, ins ->
                v.setPadding(v.paddingLeft, v.paddingTop, v.paddingRight,
                    ins.getInsets(WindowInsets.Type.ime() or WindowInsets.Type.navigationBars()).bottom)
                // Un seul geste Retour : le clavier qui se ferme referme la recherche avec lui.
                val clavier = ins.isVisible(WindowInsets.Type.ime())
                if (clavierVu && !clavier && visibility == View.VISIBLE) post { fermerRecherche() }
                clavierVu = clavier
                ins
            }
        }
        val ligne = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        ligne.addView(TextView(this).apply {
            text = "›"; typeface = mono; textSize = 22f; setTextColor(Couleurs.SELECTION); setPadding(0, 0, dp(12f), 0)
        })
        champ = EditText(this).apply {
            typeface = mono; textSize = 20f; letterSpacing = 0.06f
            setTextColor(Couleurs.BLANC); setHintTextColor(Couleurs.DISCRET); hint = getString(R.string.ta_hint)
            background = null; setPadding(0, dp(10f), 0, dp(10f)); isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or InputType.TYPE_TEXT_VARIATION_PERSON_NAME
            imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            textCursorDrawable = GradientDrawable().apply { setColor(Couleurs.SELECTION); setSize(dp(2f), dp(24f)) }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) = filtrer(s.toString())
            })
            setOnEditorActionListener { _, _, _ -> trouves.firstOrNull()?.let { choisir(it) }; true }
        }
        ligne.addView(champ, LinearLayout.LayoutParams(0, -2, 1f))
        recherche.addView(ligne)
        recherche.addView(View(this).apply { setBackgroundColor(Couleurs.LAQUE) },
            LinearLayout.LayoutParams(-1, dp(1f)).apply { bottomMargin = dp(8f) })
        resultats = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        recherche.addView(ScrollView(this).apply {
            isVerticalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER; addView(resultats)
        }, LinearLayout.LayoutParams(-1, 0, 1f))
        return recherche
    }

    private fun filtrer(texte: String) {
        val t = sansAccents(texte.trim())
        // Le début du nom ou d'un mot du nom d'abord ("mam" → Maman), puis ce qui le contient ailleurs.
        trouves = if (t.isEmpty()) emptyList() else tous.filter { it.cle.contains(t) }
            .sortedBy { if (it.cle.startsWith(t)) 0 else if (it.cle.contains(" $t")) 1 else 2 }
        resultats.removeAllViews()
        for ((i, c) in trouves.withIndex()) {
            resultats.addView(TextView(this).apply {
                text = c.nom.uppercase(java.util.Locale.FRENCH); typeface = mono; textSize = 18f; letterSpacing = 0.06f
                setTextColor(if (i == 0) Couleurs.BLANC else Couleurs.GRIS)
                isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.END
                gravity = Gravity.CENTER_VERTICAL
                background = StateListDrawable().apply { addState(intArrayOf(android.R.attr.state_pressed), ColorDrawable(Couleurs.SANG)) }
                setOnClickListener { choisir(c) }
            }, LinearLayout.LayoutParams(-1, dp(52f)))
        }
    }

    private fun choisir(c: Contact) { ouvrirFiche(c) }

    private fun ouvrirRecherche() {
        if (tous.isEmpty()) return
        champ.setText(""); filtrer("")
        recherche.visibility = View.VISIBLE
        champ.requestFocus()
        champ.post { getSystemService(InputMethodManager::class.java).showSoftInput(champ, InputMethodManager.SHOW_IMPLICIT) }
    }

    private fun fermerRecherche() {
        if (!::recherche.isInitialized || recherche.visibility != View.VISIBLE) return
        getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(champ.windowToken, 0)
        clavierVu = false
        champ.clearFocus()
        recherche.visibility = View.GONE
    }

    private fun ouvrirFiche(c: Contact, anime: Boolean = true) {
        fiche.origine = getString(R.string.tab_contacts)
        fiche.favori = Repertoire.favori(this, c.id)
        fiche.contact = c
        fiche.numeros = emptyList(); fiche.messageries = emptyList(); fiche.historique = emptyList(); fiche.reseaux = emptyList()
        Thread {
            val n = Repertoire.numeros(this, c.id); val m = Repertoire.messageries(this, c.id); val r = Repertoire.reseaux(this, c.id)
            runOnUiThread { fiche.numeros = n; fiche.messageries = m; fiche.reseaux = r }
            if (checkSelfPermission(Manifest.permission.READ_CALL_LOG) == PackageManager.PERMISSION_GRANTED) {
                val h = JournalAppels.historique(this, n.map { it.numero })
                runOnUiThread { if (fiche.contact === c) fiche.historique = h }
            }
        }.start()
        // Arrive de la droite (on entre), comme un dossier du lanceur.
        // Depuis la recherche : le clavier se range, la recherche reste derrière (Retour y revient).
        if (::champ.isInitialized) getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(champ.windowToken, 0)
        fiche.animate().cancel()
        fiche.visibility = View.VISIBLE
        if (!anime) { fiche.alpha = 1f; fiche.translationX = 0f; return }
        fiche.alpha = 0f; fiche.translationX = 28f * resources.displayMetrics.density
        fiche.animate().alpha(1f).translationX(0f).setDuration(180).setInterpolator(COURBE).start()
    }

    private fun fermerFiche() {
        fiche.animate().cancel()
        fiche.animate().alpha(0f).translationX(28f * resources.displayMetrics.density).setDuration(130).setInterpolator(COURBE)
            .withEndAction { fiche.visibility = View.GONE }.start()
    }

    /** SMS : ouvre l'appli SMS par défaut de l'utilisateur, destinataire déjà rempli (aucune autorisation). */
    private fun ecrire(numero: String) {
        runCatching { startActivity(Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", numero, null))) }
    }

    private fun appeler(numero: String) = appelerUri(Uri.fromParts("tel", numero, null))

    /**
     * Lancer un appel. En appli téléphone par défaut, on passe par TelecomManager.placeCall : c'est la seule porte
     * qui laisse passer les numéros d'URGENCE (112…). Un ACTION_CALL ordinaire vers le 112 est renvoyé par Android
     * vers... l'appli téléphone par défaut, donc nous : boucle, pas d'appel. (Trouvé.)
     */
    private fun appelerUri(uri: Uri) {
        val tm = getSystemService(android.telecom.TelecomManager::class.java)
        val parDefaut = tm?.defaultDialerPackage == packageName
        if (checkSelfPermission(Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED) {
            if (parDefaut && runCatching { tm!!.placeCall(uri, Bundle()) }.isSuccess) return
            if (runCatching { startActivity(Intent(Intent.ACTION_CALL, uri)) }.isSuccess) return
        }
        // Sans l'autorisation, ou en dernier recours : le clavier du système, numéro prêt.
        runCatching { startActivity(Intent(Intent.ACTION_DIAL, uri)) }
    }
}
