package app.sakixi.telephone

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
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

/**
 * Édition d'un contact, dans SAKIΞ (la gestion des contacts fait partie de l'appli).
 * Nom, numéros (avec leur type : MOBILE, DOMICILE, TRAVAIL, AUTRE), et la suppression du contact.
 * En haut : « ‹ ANNULER » à gauche, « ENREGISTRER » à droite, comme la fiche.
 */
@SuppressLint("ViewConstructor")
class EditeurContact(
    ctx: Context,
    private val mono: Typeface,
    private val monoLeger: Typeface,
    private val annuler: () -> Unit,
    private val enregistrer: (Edition) -> Unit,
    private val supprimer: (Edition) -> Unit,
    /** Propose la liste des réseaux (menu du bas) et rend le choix. */
    private val choisirService: ((String) -> Unit) -> Unit,
) : LinearLayout(ctx) {
    private fun dp(v: Float) = (v * resources.displayMetrics.density).toInt()

    private val TYPES = listOf(Phone.TYPE_MOBILE to context.getString(R.string.ed_mobile), Phone.TYPE_HOME to context.getString(R.string.ed_domicile), Phone.TYPE_WORK to context.getString(R.string.ed_travail), Phone.TYPE_OTHER to context.getString(R.string.autre))
    private fun nomType(t: Int) = TYPES.firstOrNull { it.first == t }?.second ?: context.getString(R.string.autre)

    var edition: Edition? = null; private set
    private var avant: Edition? = null
    /** Des changements non enregistrés ? (le geste retour demande alors confirmation) */
    val modifie get() = edition?.let { e -> avant?.let { !e.pareil(it) } } ?: false
    val ouvert get() = visibility == VISIBLE

    private val titre = TextView(ctx)
    private val champNom = EditText(ctx)
    private val lignes = LinearLayout(ctx).apply { orientation = VERTICAL }
    private val lignesRes = LinearLayout(ctx).apply { orientation = VERTICAL }
    private val boutonSupprimer = TextView(ctx)

    private fun curseur() = GradientDrawable().apply { setColor(Couleurs.SELECTION); setSize(dp(2f), dp(24f)) }
    private fun etiquette(t: String) = TextView(context).apply {
        text = t; typeface = mono; textSize = 12f; letterSpacing = 0.12f; setTextColor(Couleurs.GRIS)
    }
    private fun action(t: String, faire: () -> Unit) = TextView(context).apply {
        text = t; typeface = mono; textSize = 12f; letterSpacing = 0.12f; setTextColor(Couleurs.SELECTION)
        setPadding(0, dp(14f), 0, dp(14f))
        setOnClickListener { performHapticFeedback(HapticFeedbackConstants.SEGMENT_TICK); faire() }
    }

    init {
        orientation = VERTICAL
        setBackgroundColor(Couleurs.FOND)
        isClickable = true
        visibility = GONE
        setPadding(dp(28f), dp(72f), dp(28f), 0)
        setOnApplyWindowInsetsListener { v, ins ->
            v.setPadding(v.paddingLeft, v.paddingTop, v.paddingRight,
                ins.getInsets(WindowInsets.Type.ime() or WindowInsets.Type.navigationBars()).bottom)
            ins
        }
        // En-tête
        val haut = LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL }
        haut.addView(action(context.getString(R.string.ed_annuler)) { annuler() })
        haut.addView(View(ctx), LayoutParams(0, 1, 1f))
        haut.addView(action(context.getString(R.string.ed_enregistrer)) { lire(); edition?.let(enregistrer) })
        addView(haut)

        val corps = LinearLayout(ctx).apply { orientation = VERTICAL }
        titre.apply { typeface = mono; textSize = 12f; letterSpacing = 0.12f; setTextColor(Couleurs.GRIS); setPadding(0, dp(20f), 0, 0) }
        corps.addView(titre)
        corps.addView(etiquette(context.getString(R.string.ed_nom)).apply { setPadding(0, dp(28f), 0, 0) })
        champNom.apply {
            typeface = monoLeger; textSize = 26f; setTextColor(Couleurs.BLANC); setHintTextColor(Couleurs.DISCRET); hint = context.getString(R.string.ed_nom_hint)
            background = null; setPadding(0, dp(8f), 0, dp(10f)); isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PERSON_NAME or InputType.TYPE_TEXT_FLAG_CAP_WORDS
            imeOptions = EditorInfo.IME_ACTION_NEXT or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            textCursorDrawable = curseur()
        }
        corps.addView(champNom)
        corps.addView(View(ctx).apply { setBackgroundColor(Couleurs.LAQUE) }, LayoutParams(dp(28f), dp(2f)))
        corps.addView(etiquette(context.getString(R.string.ed_numeros)).apply { setPadding(0, dp(36f), 0, dp(4f)) })
        corps.addView(lignes)
        corps.addView(action(context.getString(R.string.ed_ajouter_numero)) {
            lire(); edition?.numeros?.add(NumEd(null, "", Phone.TYPE_MOBILE)); remplirNumeros(focusDernier = true)
        })
        corps.addView(etiquette(context.getString(R.string.ed_reseaux)).apply { setPadding(0, dp(28f), 0, dp(4f)) })
        corps.addView(lignesRes)
        corps.addView(action(context.getString(R.string.ed_ajouter_reseau)) {
            lire()
            choisirService { s ->
                edition?.reseaux?.add(ResEd(null, if (s == "AUTRE") "" else s, "")); remplirReseaux(focusDernier = true)
            }
        })
        boutonSupprimer.apply {
            text = context.getString(R.string.ed_supprimer); typeface = mono; textSize = 12f; letterSpacing = 0.12f; setTextColor(Couleurs.SELECTION)
            setPadding(0, dp(48f), 0, dp(32f))
            setOnClickListener { performHapticFeedback(HapticFeedbackConstants.SEGMENT_TICK); edition?.let(supprimer) }
        }
        corps.addView(boutonSupprimer)
        addView(ScrollView(ctx).apply {
            isVerticalScrollBarEnabled = false; overScrollMode = OVER_SCROLL_NEVER; addView(corps)
        }, LayoutParams(-1, 0, 1f))
    }

    /** Ouvre l'éditeur sur ce contact (id null = nouveau contact). */
    fun ouvrir(e: Edition) {
        avant = e.copie(); edition = e
        titre.text = if (e.id == null) context.getString(R.string.ed_nouveau) else context.getString(R.string.ed_modifier)
        champNom.setText(e.nom)
        if (e.numeros.isEmpty()) e.numeros += NumEd(null, "", Phone.TYPE_MOBILE)
        remplirNumeros(focusDernier = false)
        remplirReseaux(focusDernier = false)
        boutonSupprimer.visibility = if (e.id == null) GONE else VISIBLE
        visibility = VISIBLE
        // Nouveau contact : le clavier s'ouvre sur le nom (le numéro est souvent déjà là).
        if (e.id == null) champNom.post {
            champNom.requestFocus()
            context.getSystemService(InputMethodManager::class.java).showSoftInput(champNom, 0)
        }
    }

    fun fermer() {
        context.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(windowToken, 0)
        visibility = GONE; edition = null; avant = null
    }

    /** Recopie les champs dans l'édition. */
    private fun lire() {
        val e = edition ?: return
        e.nom = champNom.text.toString()
        for (i in 0 until lignes.childCount) {
            val l = lignes.getChildAt(i) as LinearLayout
            e.numeros.getOrNull(i)?.numero = (l.getChildAt(1) as EditText).text.toString()
        }
    }

    private fun champ(texte: String, indice: String, taille: Float, type: Int, change: (String) -> Unit) = EditText(context).apply {
        setText(texte); typeface = mono; textSize = taille; letterSpacing = 0.04f
        setTextColor(Couleurs.BLANC); setHintTextColor(Couleurs.DISCRET); hint = indice
        background = null; setPadding(0, dp(12f), 0, dp(12f)); isSingleLine = true
        inputType = type
        imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        textCursorDrawable = curseur()
        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) { change(s.toString()) }
        })
    }

    /** Les réseaux : le service à gauche (nom libre pour AUTRE), l'identifiant, × pour retirer. */
    private fun remplirReseaux(focusDernier: Boolean) {
        val e = edition ?: return
        lignesRes.removeAllViews()
        var dernier: View? = null
        for ((i, r) in e.reseaux.withIndex()) {
            val ligne = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
            val connu = r.service in Reseaux.SERVICES || (r.service.isNotEmpty() && r.dataId != null)
            val gauche: View = if (connu) TextView(context).apply {
                text = r.service; typeface = mono; textSize = 11f; letterSpacing = 0.12f; setTextColor(Couleurs.SELECTION)
                setPadding(0, dp(16f), dp(12f), dp(16f)); isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.END
            } else champ(r.service, context.getString(R.string.ed_service), 12f, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS) { r.service = it.uppercase() }.apply {
                setTextColor(Couleurs.SELECTION); letterSpacing = 0.12f
            }
            ligne.addView(gauche, LayoutParams(dp(110f), -2))
            val valeur = champ(r.valeur, if (r.service == Reseaux.EMAIL) context.getString(R.string.ed_adresse) else context.getString(R.string.ed_pseudo), 17f,
                if (r.service == Reseaux.EMAIL) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
                else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or InputType.TYPE_TEXT_VARIATION_URI) { r.valeur = it }
            ligne.addView(valeur, LayoutParams(0, -2, 1f))
            ligne.addView(TextView(context).apply {
                text = "×"; typeface = mono; textSize = 22f; setTextColor(Couleurs.GRIS)
                setPadding(dp(16f), dp(8f), 0, dp(8f))
                setOnClickListener {
                    performHapticFeedback(HapticFeedbackConstants.SEGMENT_TICK)
                    e.reseaux.removeAt(i); remplirReseaux(focusDernier = false)
                }
            })
            lignesRes.addView(ligne)
            dernier = if (connu) valeur else gauche
        }
        if (focusDernier) dernier?.let { v ->
            v.post { v.requestFocus(); context.getSystemService(InputMethodManager::class.java).showSoftInput(v, 0) }
        }
    }

    private fun remplirNumeros(focusDernier: Boolean) {
        val e = edition ?: return
        lignes.removeAllViews()
        for ((i, n) in e.numeros.withIndex()) {
            val ligne = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
            // Le type : un toucher passe au suivant (MOBILE → DOMICILE → TRAVAIL → AUTRE)
            ligne.addView(TextView(context).apply {
                text = nomType(n.type); typeface = mono; textSize = 11f; letterSpacing = 0.12f; setTextColor(Couleurs.SELECTION)
                setPadding(0, dp(16f), dp(12f), dp(16f))
                setOnClickListener {
                    performHapticFeedback(HapticFeedbackConstants.SEGMENT_TICK)
                    val k = TYPES.indexOfFirst { it.first == n.type }
                    n.type = TYPES[(k + 1) % TYPES.size].first; text = nomType(n.type)
                }
            }, LayoutParams(dp(96f), -2))
            ligne.addView(EditText(context).apply {
                setText(n.numero); typeface = mono; textSize = 19f; letterSpacing = 0.04f
                setTextColor(Couleurs.BLANC); setHintTextColor(Couleurs.DISCRET); hint = context.getString(R.string.ed_numero)
                background = null; setPadding(0, dp(12f), 0, dp(12f)); isSingleLine = true
                inputType = InputType.TYPE_CLASS_PHONE
                imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI
                textCursorDrawable = curseur()
                addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                    override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                    override fun afterTextChanged(s: Editable?) { n.numero = s.toString() }
                })
            }, LayoutParams(0, -2, 1f))
            // × : retire ce numéro
            ligne.addView(TextView(context).apply {
                text = "×"; typeface = mono; textSize = 22f; setTextColor(Couleurs.GRIS)
                setPadding(dp(16f), dp(8f), 0, dp(8f))
                setOnClickListener {
                    performHapticFeedback(HapticFeedbackConstants.SEGMENT_TICK)
                    lire(); e.numeros.removeAt(i); remplirNumeros(focusDernier = false)
                }
            })
            lignes.addView(ligne)
        }
        if (focusDernier) (lignes.getChildAt(lignes.childCount - 1) as? LinearLayout)?.getChildAt(1)?.let { v ->
            v.post { v.requestFocus(); context.getSystemService(InputMethodManager::class.java).showSoftInput(v, 0) }
        }
    }
}
