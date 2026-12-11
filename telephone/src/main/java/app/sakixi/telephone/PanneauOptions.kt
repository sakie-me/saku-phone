package app.sakixi.telephone

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import app.sakixi.Couleurs

/** Les réglages de Saku, gardés sur le téléphone (rien ne sort). */
object Reglages {
    private const val MAX = 6
    /** Messages de départ : neutres (pas d'accord au féminin ni au masculin), chacun les réécrit à son goût. */
    fun messagesOrigine(ctx: Context) = listOf(
        ctx.getString(R.string.msg_1), ctx.getString(R.string.msg_2), ctx.getString(R.string.msg_3),
    )
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("tel", Context.MODE_PRIVATE)

    /** Les messages de « REFUSER AVEC UN MESSAGE » (peut être vide : il reste ÉCRIRE UN MESSAGE…). */
    fun messages(ctx: Context): List<String> =
        prefs(ctx).getString("messages", null)?.split('\n')?.filter { it.isNotBlank() } ?: messagesOrigine(ctx)

    fun garderMessages(ctx: Context, l: List<String>) {
        val propres = l.map { it.replace('\n', ' ').trim() }.filter { it.isNotEmpty() }.take(MAX)
        prefs(ctx).edit().putString("messages", propres.joinToString("\n")).apply()
    }

    const val MAX_MESSAGES = MAX

    /** Façon d'écrire les noms dans CONTACTS, RÉCENTS et la fiche (option AFFICHAGE).
     *  0 = PRÉNOM NOM (par défaut, le style de Saki) · 1 = Prénom NOM · 2 = Prénom Nom. */
    fun choixNoms(ctx: Context) = listOf(ctx.getString(R.string.noms_0), ctx.getString(R.string.noms_1), ctx.getString(R.string.noms_2))   // le choix se montre lui-même
    fun styleNoms(ctx: Context) = prefs(ctx).getInt("noms", 0).coerceIn(0, 2)
    fun changerStyleNoms(ctx: Context, s: Int) { prefs(ctx).edit().putInt("noms", s).apply() }

    /** Première lettre de chaque mot (et après un trait d'union : Jean-Pierre) toujours en majuscule. */
    private fun initiales(s: String): String {
        val b = StringBuilder(s.length); var debut = true
        for (c in s) { b.append(if (debut) c.uppercaseChar() else c); debut = c == ' ' || c == '-' }
        return b.toString()
    }

    /** Le nom tel qu'il s'affiche. « Prénom NOM » : le nom de famille vient de la case séparée d'Android ;
     *  un contact sans nom de famille (« Maman ») s'écrit comme en Normal. */
    fun nomAffiche(ctx: Context, nom: String): String = when (styleNoms(ctx)) {
        0 -> nom.uppercase(java.util.Locale.FRENCH)
        1 -> {
            val fam = Repertoire.familles[nom]
            val i = if (fam == null) -1 else nom.lastIndexOf(fam, ignoreCase = true)
            if (fam == null || i < 0) initiales(nom)
            else initiales(nom.substring(0, i)) + nom.substring(i, i + fam.length).uppercase(java.util.Locale.FRENCH) + initiales(nom.substring(i + fam.length))
        }
        else -> initiales(nom)
    }
}

/**
 * Panneau OPTIONS (ouvert depuis la rangée d'onglets). Tout s'enregistre tout seul : pas de bouton
 * ENREGISTRER, on ferme et c'est gardé (comme les réglages d'un iPhone).
 *  - Filtre des inconnus : le même interrupteur que dans RÉCENTS.
 *  - Messages de refus : réécrire, retirer (×), ajouter, revenir à ceux d'origine.
 */
@SuppressLint("ViewConstructor")
class PanneauOptions(ctx: Context, private val mono: Typeface, private val monoLeger: Typeface, private val fermerDemande: () -> Unit) : LinearLayout(ctx) {
    private fun dp(v: Float) = (v * resources.displayMetrics.density).toInt()
    val ouvert get() = visibility == VISIBLE
    /** Prévenu quand l'interrupteur du filtre change (RÉCENTS se remet à jour). */
    var filtreChange: () -> Unit = {}
    /** Prévenu quand l'option des majuscules change (les listes se redessinent). */
    var affichageChange: () -> Unit = {}
    private val etatNoms = TextView(ctx)

    private val etatFiltre = TextView(ctx)
    private val lignes = LinearLayout(ctx).apply { orientation = VERTICAL }
    private val ajouter: TextView
    private val champs = ArrayList<EditText>()

    private fun curseur() = GradientDrawable().apply { setColor(Couleurs.SELECTION); setSize(dp(2f), dp(22f)) }
    private fun etiquette(t: String) = TextView(context).apply {
        text = t; typeface = mono; textSize = 12f; letterSpacing = 0.12f; setTextColor(Couleurs.GRIS)
    }
    private fun note(t: String) = TextView(context).apply {
        text = t; typeface = mono; textSize = 11f; letterSpacing = 0.08f; setTextColor(Couleurs.GRIS); setLineSpacing(0f, 1.3f)
    }
    private fun action(t: String, couleur: Int = Couleurs.SELECTION, faire: () -> Unit) = TextView(context).apply {
        text = t; typeface = mono; textSize = 12f; letterSpacing = 0.12f; setTextColor(couleur)
        setPadding(0, dp(14f), 0, dp(14f))
        setOnClickListener { performHapticFeedback(HapticFeedbackConstants.SEGMENT_TICK); faire() }
    }

    private lateinit var defile: ScrollView

    init {
        orientation = VERTICAL
        setBackgroundColor(Couleurs.FOND)
        isClickable = true
        visibility = GONE
        setPadding(dp(28f), dp(72f), dp(28f), 0)
        setOnApplyWindowInsetsListener { v, ins ->
            v.setPadding(v.paddingLeft, v.paddingTop, v.paddingRight,
                ins.getInsets(WindowInsets.Type.ime()).bottom)   // clavier seulement : la chibi touche le bas de l'écran, comme dans Saki
            ins
        }
        // En-tête comme le panneau de contrôle et MODIFIER : le titre à gauche (blanc, trait rouge dessous),
        // l'action à droite en rouge. « OPTIONS » gris à droite donnait envie de toucher.
        val haut = LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL }
        haut.addView(TextView(ctx).apply { text = context.getString(R.string.opt_titre); typeface = mono; textSize = 15f; letterSpacing = 0.08f; setTextColor(Couleurs.BLANC) })
        haut.addView(View(ctx), LayoutParams(0, 1, 1f))
        haut.addView(action(context.getString(R.string.fermer)) { fermerDemande() })
        addView(haut)
        addView(View(ctx).apply { setBackgroundColor(Couleurs.LAQUE) }, LayoutParams(dp(28f), dp(2f)).apply { topMargin = dp(2f) })

        val corps = LinearLayout(ctx).apply { orientation = VERTICAL }

        // Filtre des inconnus : toute la ligne bascule.
        corps.addView(etiquette(context.getString(R.string.po_filtre)).apply { setPadding(0, dp(32f), 0, 0) })
        val ligneFiltre = LinearLayout(ctx).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(12f), 0, dp(12f))
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.SEGMENT_TICK)
                Filtre.changer(context, !Filtre.actif(context)); majFiltre(); filtreChange()
            }
        }
        ligneFiltre.addView(TextView(ctx).apply {
            text = context.getString(R.string.po_refuser); typeface = monoLeger; textSize = 18f; setTextColor(Couleurs.BLANC)
        }, LayoutParams(0, -2, 1f))
        etatFiltre.apply { typeface = mono; textSize = 12f; letterSpacing = 0.12f }
        ligneFiltre.addView(etatFiltre)
        corps.addView(ligneFiltre)
        corps.addView(note(context.getString(R.string.po_filtre_note)))

        // Affichage des noms : toute la ligne bascule, comme le filtre.
        corps.addView(etiquette(context.getString(R.string.po_affichage)).apply { setPadding(0, dp(40f), 0, 0) })
        val ligneMaj = LinearLayout(ctx).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(12f), 0, dp(12f))
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.SEGMENT_TICK)
                Reglages.changerStyleNoms(context, (Reglages.styleNoms(context) + 1) % 3); majNoms(); affichageChange()
            }
        }
        ligneMaj.addView(TextView(ctx).apply {
            text = context.getString(R.string.po_noms); typeface = monoLeger; textSize = 18f; setTextColor(Couleurs.BLANC)
        }, LayoutParams(0, -2, 1f))
        etatNoms.apply { typeface = mono; textSize = 12f; letterSpacing = 0.06f; setTextColor(Couleurs.SELECTION) }
        ligneMaj.addView(etatNoms)
        corps.addView(ligneMaj)

        // LANGUE : relues d'abord, puis AUTOMATIQUE.
        corps.addView(etiquette(context.getString(R.string.opt_langue)).apply { setPadding(0, dp(40f), 0, 0) })
        corps.addView(app.sakixi.ligneLangue(context, mono, monoLeger, context.getString(R.string.langue_auto)))

        // Messages de refus
        corps.addView(etiquette(context.getString(R.string.po_messages)).apply { setPadding(0, dp(40f), 0, dp(4f)) })
        corps.addView(note(context.getString(R.string.po_messages_note)))
        corps.addView(lignes)
        ajouter = action(context.getString(R.string.po_ajouter_msg)) {
            lire().let { l -> if (l.size < Reglages.MAX_MESSAGES) remplir(l + "", focusDernier = true) }
        }
        corps.addView(ajouter)
        corps.addView(action(context.getString(R.string.po_retablir), Couleurs.GRIS) {
            Reglages.messagesOrigine(context).let { Reglages.garderMessages(context, it); remplir(it) }
        }.apply { setPadding(0, dp(24f), 0, dp(32f)) })

        corps.addView(etiquette(context.getString(R.string.opt_gestes)).apply { setPadding(0, dp(8f), 0, dp(8f)) })
        corps.addView(app.sakixi.lignesGestes(context, mono, listOf(
            context.getString(R.string.g_tirer_contacts) to context.getString(R.string.g_chercher),
            context.getString(R.string.g_long_recent) to context.getString(R.string.g_actions),
            context.getString(R.string.g_long_effacer) to context.getString(R.string.g_tout_effacer),
        )).apply { setPadding(0, 0, 0, dp(40f)) })

        // À PROPOS, comme dans Saki.
        corps.addView(etiquette(context.getString(R.string.opt_apropos)).apply { setPadding(0, dp(8f), 0, dp(4f)) })
        val version = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull().orEmpty()
        corps.addView(TextView(ctx).apply {
            text = "Saku-Phone" + if (version.isNotEmpty()) "  ·  $version" else ""
            typeface = monoLeger; textSize = 18f; setTextColor(Couleurs.BLANC); setPadding(0, dp(8f), 0, dp(4f))
        })
        corps.addView(action(context.getString(R.string.opt_par), Couleurs.GRIS) {
            runCatching { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://sakie.me")).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }.apply { setPadding(0, dp(12f), 0, dp(12f)) })
        corps.addView(note(context.getString(R.string.po_credits)).apply { setPadding(0, dp(4f), 0, dp(32f)) })
        corps.addView(TextView(ctx).apply {
            text = "Made with care, curiosity,\nand a little stubbornness.\nThank you for using Saku-Phone ღ\n\n- Sakuya"
            typeface = monoLeger; textSize = 14f; setTextColor(Couleurs.BLANC); gravity = Gravity.CENTER
            setLineSpacing(dp(6f).toFloat(), 1f); setPadding(0, dp(8f), 0, dp(28f))
        }, LayoutParams(-1, -2))
        // Chibi statique, coupée au milieu du short, posée tout en bas : elle sort du bord de l'écran.
        corps.addView(android.widget.ImageView(ctx).apply {
            setImageResource(R.drawable.chibi); adjustViewBounds = true
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LayoutParams((resources.displayMetrics.widthPixels * 0.62f).toInt(), -2).apply { gravity = Gravity.CENTER_HORIZONTAL })

        defile = ScrollView(ctx).apply {
            isVerticalScrollBarEnabled = false; overScrollMode = OVER_SCROLL_NEVER; addView(corps)
        }
        addView(defile, LayoutParams(-1, 0, 1f))
    }

    private fun majNoms() { etatNoms.text = Reglages.choixNoms(context)[Reglages.styleNoms(context)] }

    private fun majFiltre() {
        val oui = Filtre.actif(context)
        etatFiltre.text = if (oui) "ON" else "OFF"
        etatFiltre.setTextColor(if (oui) Couleurs.SELECTION else Couleurs.GRIS)
    }

    private fun lire(): List<String> = champs.map { it.text.toString() }

    private fun remplir(l: List<String>, focusDernier: Boolean = false) {
        lignes.removeAllViews(); champs.clear()
        for (m in l) {
            val ligne = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
            val champ = EditText(context).apply {
                setText(m); typeface = monoLeger; textSize = 17f; setTextColor(Couleurs.BLANC)
                setHintTextColor(Couleurs.DISCRET); hint = context.getString(R.string.po_ton_message)
                background = null; setPadding(0, dp(12f), dp(8f), dp(12f))
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE
                imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI
                setHorizontallyScrolling(false); maxLines = 4
                textCursorDrawable = curseur()
            }
            champs += champ
            ligne.addView(champ, LayoutParams(0, -2, 1f))
            ligne.addView(TextView(context).apply {
                text = "×"; typeface = mono; textSize = 20f; setTextColor(Couleurs.GRIS)
                setPadding(dp(16f), dp(8f), 0, dp(8f))
                setOnClickListener {
                    performHapticFeedback(HapticFeedbackConstants.SEGMENT_TICK)
                    val i = champs.indexOf(champ); val reste = lire().toMutableList().apply { removeAt(i) }
                    remplir(reste)
                }
            })
            lignes.addView(ligne)
        }
        ajouter.visibility = if (l.size < Reglages.MAX_MESSAGES) VISIBLE else GONE
        if (focusDernier) champs.lastOrNull()?.let { v ->
            v.post { v.requestFocus(); context.getSystemService(InputMethodManager::class.java).showSoftInput(v, 0) }
        }
    }

    fun ouvrir() {
        majFiltre(); majNoms(); remplir(Reglages.messages(context))
        defile.scrollTo(0, 0)   // toujours depuis le haut
        visibility = VISIBLE
    }

    /** Garde ce qui est écrit (aussi quand on quitte l'appli panneau ouvert). Les messages vides sont ignorés. */
    fun garder() { if (ouvert) Reglages.garderMessages(context, lire()) }

    fun fermer() {
        garder()
        context.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(windowToken, 0)
        visibility = GONE
    }
}
