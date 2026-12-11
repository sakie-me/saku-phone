package app.sakixi.telephone

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import app.sakixi.COURBE
import android.graphics.RectF
import app.sakixi.Accessible
import app.sakixi.Couleurs
import app.sakixi.Zone

/**
 * Menu d'actions (appui long) : un voile sombre, et en bas, sous le pouce, un titre et une liste de mots
 * dans la grammaire de l'écran d'appel. Toucher hors de la liste ou geste retour : fermer.
 */
@SuppressLint("ViewConstructor")
class Menu(ctx: Context, mono: Typeface, monoLeger: Typeface) : View(ctx) {
    class Action(val nom: String, val rouge: Boolean = false, val faire: () -> Unit)

    private fun dp(v: Float) = v * resources.displayMetrics.density
    /** Taille de texte qui suit le réglage d'Android, plafonnée à +30 % (voir TexteSysteme). */
    private fun sp(v: Float) = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, v, resources.displayMetrics)
    private val marge = dp(28f)
    private val hLigne = dp(56f)
    private var titre = ""; private var sousTitre = ""
    private var actions = listOf<Action>()
    private var appuye = -1

    private val pVoile = Paint().apply { color = 0xE60A0A0A.toInt() }
    private val pFond = Paint().apply { color = Couleurs.FOND }
    private val pTrait = Paint().apply { color = Couleurs.LAQUE }
    private val pTitre = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = monoLeger; textSize = dp(24f); color = Couleurs.BLANC }
    private val pSous = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = mono; textSize = sp(12f); letterSpacing = 0.06f; color = Couleurs.GRIS }
    private val pLigne = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = mono; textSize = sp(15f); letterSpacing = 0.1f }
    private val pAppui = Paint().apply { color = Couleurs.SANG }

    private val basListe get() = height - dp(48f)
    private val hautListe get() = basListe - actions.size * hLigne
    private val hautPanneau get() = hautListe - dp(96f)

    val ouvert get() = visibility == VISIBLE

    fun ouvrir(titre: String, sousTitre: String, actions: List<Action>) {
        this.titre = titre; this.sousTitre = sousTitre; this.actions = actions; appuye = -1
        visibility = VISIBLE
        alpha = 0f; translationY = dp(24f)
        animate().alpha(1f).translationY(0f).setDuration(180).setInterpolator(COURBE).start()
        acces.annoncer(context.getString(R.string.menu_parle, titre))
    }

    fun fermer() {
        animate().cancel()
        animate().alpha(0f).translationY(dp(16f)).setDuration(130).setInterpolator(COURBE).withEndAction { visibility = GONE }.start()
    }

    // --- Lecteur d'écran (TalkBack) : description en coulisse, rien ne change à l'écran.
    private fun zonesAccessibles(): List<Zone> = buildList {
        add(Zone(RectF(0f, 0f, width.toFloat(), hautPanneau), context.getString(R.string.menu_fermer), toucher = { fermer() }))
        add(Zone(RectF(0f, hautPanneau, width.toFloat(), hautListe), titre + if (sousTitre.isNotEmpty()) ", $sousTitre" else "", titre = true))
        for ((i, a) in actions.withIndex()) {
            val y = hautListe + i * hLigne
            add(Zone(RectF(0f, y, width.toFloat(), y + hLigne), a.nom.lowercase(java.util.Locale.FRENCH), toucher = { fermer(); a.faire() }))
        }
    }
    private val acces = Accessible(this, ::zonesAccessibles)
    override fun getAccessibilityNodeProvider() = acces
    override fun dispatchHoverEvent(e: MotionEvent) = acces.survol(e) || super.dispatchHoverEvent(e)

    override fun onDraw(c: Canvas) {
        acces.dessine()
        c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), pVoile)
        c.drawRect(0f, hautPanneau, width.toFloat(), height.toFloat(), pFond)
        c.drawRect(0f, hautPanneau, width.toFloat(), hautPanneau + dp(1f), pTrait)
        var t = titre
        while (pTitre.measureText(t) > width - 2 * marge && t.length > 2) t = t.dropLast(2) + "…"
        c.drawText(t, marge, hautPanneau + dp(44f), pTitre)
        if (sousTitre.isNotEmpty()) c.drawText(sousTitre, marge, hautPanneau + dp(68f), pSous)
        for ((i, a) in actions.withIndex()) {
            val y = hautListe + i * hLigne
            if (i == appuye) c.drawRect(0f, y, width.toFloat(), y + hLigne, pAppui)
            pLigne.color = if (a.rouge) Couleurs.SELECTION else Couleurs.BLANC
            c.drawText(a.nom, marge, y + hLigne / 2f + dp(5f), pLigne)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val i = if (e.y >= hautListe && e.y < basListe) ((e.y - hautListe) / hLigne).toInt() else -1
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { appuye = i; invalidate() }
            MotionEvent.ACTION_MOVE -> if (i != appuye) { appuye = -1; invalidate() }
            MotionEvent.ACTION_UP -> {
                if (e.y < hautPanneau) fermer()
                else if (i >= 0 && i == appuye) {
                    performHapticFeedback(HapticFeedbackConstants.SEGMENT_TICK)
                    val a = actions[i]; fermer(); a.faire()
                }
                appuye = -1; invalidate()
            }
            MotionEvent.ACTION_CANCEL -> { appuye = -1; invalidate() }
        }
        return true
    }
}
