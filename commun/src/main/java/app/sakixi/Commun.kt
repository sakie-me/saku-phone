package app.sakixi

// Partagé entre le lanceur et SAKIΞ Téléphone : palette, courbe des transitions (et, dans les assets, la typo).

/** Courbe des transitions : départ rapide, arrivée douce (ease-out fort). */
val COURBE = android.view.animation.PathInterpolator(0.23f, 1f, 0.32f, 1f)

/** Palette SAKIΞ (voir LISEZ-MOI.md). */
object Couleurs {
    const val FOND = 0xFF0A0A0A.toInt()        // noir d'encre
    const val BLANC = 0xFFFBFAFA.toInt()       // blanc papier
    // Lisibilité : le texte secondaire passe à 5,4:1 sur le fond (avant 3,6:1),
    // et le charbon (1,6:1) n'est plus jamais du texte, seulement des traits, cadres et icônes éteintes.
    const val GRIS = 0xFF8A8585.toInt()        // gris moyen : texte secondaire
    const val DISCRET = 0xFF6C6868.toInt()     // texte en retrait (états éteints, numéros, indices de saisie)
    const val CHARBON = 0xFF353333.toInt()     // charbon : traits et cadres seulement, jamais du texte
    const val SELECTION = 0xFFE07A7A.toInt()   // rouge lumineux éclairci (hors palette, voulu)
    const val LAQUE = 0xFF992E31.toInt()       // rouge laque
    const val SANG = 0xFF371214.toInt()        // rouge sang
}

/**
 * Taille du texte : Saki et Saku suivent le réglage « taille de police »
 * d'Android, mais plafonné à +30 %, sinon le tambour, le panneau et les listes ne tiennent plus.
 * Les gros chiffres (heure, clavier), les cases du panneau et les onglets restent fixes : ils sont déjà grands.
 * Chaque activité passe par ici dans attachBaseContext.
 */
object TexteSysteme {
    const val MAX = 1.3f
    fun contexte(base: android.content.Context): android.content.Context {
        val conf = base.resources.configuration
        if (conf.fontScale <= MAX) return base
        val c = android.content.res.Configuration(conf); c.fontScale = MAX
        return base.createConfigurationContext(c)
    }
}

/**
 * Section GESTES des OPTIONS  : les gestes cachés, listés.
 * Une ligne par geste : le geste en gris à gauche, ce qu'il fait en blanc à droite. Pas de phrase.
 */
fun lignesGestes(ctx: android.content.Context, mono: android.graphics.Typeface, gestes: List<Pair<String, String>>): android.view.View =
    android.widget.LinearLayout(ctx).apply {
        orientation = android.widget.LinearLayout.VERTICAL
        val d = ctx.resources.displayMetrics.density
        for ((geste, effet) in gestes) addView(android.widget.LinearLayout(ctx).apply {
            setPadding(0, (5 * d).toInt(), 0, (5 * d).toInt())
            contentDescription = "$geste : $effet".lowercase(ctx.resources.configuration.locales[0])
            importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_YES
            fun t(s: String, c: Int) = android.widget.TextView(ctx).apply {
                text = s; typeface = mono; textSize = 11f; letterSpacing = 0.08f; setTextColor(c)
                importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            addView(t(geste, Couleurs.GRIS), android.widget.LinearLayout.LayoutParams(0, -2, 1f))
            addView(t(effet, Couleurs.BLANC), android.widget.LinearLayout.LayoutParams(-2, -2).apply { marginStart = (12 * d).toInt() })
        })
    }

/**
 * Liste LANGUE des options : d'abord les traductions relues (français, anglais), puis, sous
 * le petit titre AUTOMATIQUE, celles qui ne l'ont pas été. Chaque langue est écrite dans sa propre langue ;
 * un toucher change la langue de l'appli seulement (Android la garde et relance l'écran).
 */
val LANGUES_RELUES = listOf("fr", "en")
val LANGUES_AUTO = listOf("de", "es", "nl", "it", "ja")

fun ligneLangue(ctx: android.content.Context, mono: android.graphics.Typeface, monoLeger: android.graphics.Typeface, titreAuto: String): android.view.View =
    android.widget.LinearLayout(ctx).apply {
        orientation = android.widget.LinearLayout.VERTICAL
        val d = ctx.resources.displayMetrics.density
        val actuelle = ctx.resources.configuration.locales[0].language
        fun ligne(tag: String) = android.widget.TextView(ctx).apply {
            val l = java.util.Locale.forLanguageTag(tag)
            text = l.getDisplayLanguage(l).replaceFirstChar { it.titlecase(l) }
            typeface = monoLeger; textSize = 18f
            val choisie = tag == actuelle
            isSelected = choisie
            setTextColor(if (choisie) Couleurs.SELECTION else Couleurs.BLANC)
            setPadding(0, (10 * d).toInt(), 0, (10 * d).toInt())
            setOnClickListener {
                if (choisie) return@setOnClickListener
                performHapticFeedback(android.view.HapticFeedbackConstants.SEGMENT_TICK)
                ctx.getSystemService(android.app.LocaleManager::class.java)?.applicationLocales = android.os.LocaleList.forLanguageTags(tag)
            }
        }
        LANGUES_RELUES.forEach { addView(ligne(it)) }
        addView(android.widget.TextView(ctx).apply {
            text = titreAuto; typeface = mono; textSize = 11f; letterSpacing = 0.12f; setTextColor(Couleurs.DISCRET)
            setPadding(0, (16 * d).toInt(), 0, (2 * d).toInt())
        })
        LANGUES_AUTO.forEach { addView(ligne(it)) }
    }
