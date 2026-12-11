package app.sakixi.telephone

import android.annotation.SuppressLint
import android.animation.ValueAnimator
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
 * En-tête de SAKIΞ Téléphone : les onglets (CONTACTS, CLAVIER…). L'actif est blanc, avec le petit trait
 * rouge de l'accueil dessous, qui glisse d'un onglet à l'autre. Le contenu, lui, change instantanément
 * (geste fréquent : pas d'animation qui fait attendre).
 * Vue transparente posée par-dessus le contenu : elle ne capte que les touchers sur la rangée d'onglets.
 */
@SuppressLint("ViewConstructor")
class Onglets(ctx: Context, mono: Typeface, private val noms: List<String>, private val choisir: (Int) -> Unit) : View(ctx) {
    /** Pendant un appel : un onglet de plus, en rouge, à droite ("APPEL 01:23"), qui ramène à l'écran d'appel.
     *  Né d'un vrai piège : quittée par le geste retour, elle ne retrouvait plus l'appel. */
    var appel: String? = null
        set(v) { if (v != field) { field = v; ajuster(); invalidate() } }
    var ouvrirAppel: () -> Unit = {}
    /** « OPTIONS › » à droite de la rangée (cédé à l'onglet APPEL pendant un appel). Gris plus clair que les onglets
     *  et une flèche, comme « OPTIONS DE SAKI › » : ça ouvre un panneau, ce n'est pas un onglet . */
    private val txtOptions = context.getString(R.string.ong_options)
    var ouvrirOptions: () -> Unit = {}
    private val pOptions = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = mono; textSize = dp(12f); letterSpacing = 0.12f; color = Couleurs.GRIS; textAlign = Paint.Align.RIGHT }
    private val pAppel = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = mono; textSize = dp(12f); letterSpacing = 0.12f; color = Couleurs.SELECTION; textAlign = Paint.Align.RIGHT }
    private fun dp(v: Float) = v * resources.displayMetrics.density
    private val marge = dp(28f)
    private val yTexte get() = dp(110f)
    private var ecart = dp(26f)
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = mono; textSize = dp(12f); letterSpacing = 0.12f }
    private val pTrait = Paint().apply { color = Couleurs.LAQUE }

    /*
     * Écran étroit : la rangée ne tenait pas, « RECENTSOPTIONS › » se touchaient.
     * Si la place manque, l'écart entre onglets se resserre d'abord (26 → 16 dp), puis le texte rapetisse,
     * tous ensemble, juste assez pour garder 24 dp avant OPTIONS / APPEL. Pixel 8 : rien ne change.
     */
    private fun ajuster() {
        if (width == 0) return
        for (q in listOf(p, pOptions, pAppel)) q.textSize = dp(12f)
        ecart = dp(26f)
        val droite = maxOf(pOptions.measureText(txtOptions), appel?.let { pAppel.measureText(it) } ?: 0f)
        val place = width - 2 * marge - dp(24f)
        fun texte() = noms.sumOf { p.measureText(it).toDouble() }.toFloat() + droite
        val trous = (noms.size - 1).coerceAtLeast(1)
        if (texte() + ecart * trous > place) ecart = maxOf(dp(16f), (place - texte()) / trous)
        val t = texte()
        if (t + ecart * trous > place) {
            val k = (place - ecart * trous) / t
            for (q in listOf(p, pOptions, pAppel)) q.textSize = dp(12f) * k
        }
        anim?.cancel(); xTrait = xDe(actif)
    }
    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { ajuster() }

    var actif = 0
        private set
    private var xTrait = Float.NaN
    private var anim: ValueAnimator? = null

    private fun xDe(i: Int): Float { var x = marge; for (k in 0 until i) x += p.measureText(noms[k]) + ecart; return x }

    fun poser(i: Int, anime: Boolean = true) {
        if (i == actif && !xTrait.isNaN()) return
        actif = i
        val cible = xDe(i)
        anim?.cancel()
        if (!anime || xTrait.isNaN()) { xTrait = cible; invalidate(); return }
        anim = ValueAnimator.ofFloat(xTrait, cible).apply {
            duration = 180; interpolator = COURBE
            addUpdateListener { xTrait = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    // --- Lecteur d'écran (TalkBack) : description en coulisse, rien ne change à l'écran.
    private fun zonesAccessibles(): List<Zone> = buildList {
        val haut = yTexte - dp(40f); val bas = yTexte + dp(26f)
        for ((i, n) in noms.withIndex()) {
            val x = xDe(i); val l = p.measureText(n)
            add(Zone(RectF(x - ecart / 2, haut, x + l + ecart / 2, bas),
                context.getString(R.string.ong_parle, n.lowercase(), i + 1, noms.size) + if (i == actif) context.getString(R.string.ong_selection) else "",
                toucher = { if (i != actif) { poser(i); choisir(i) } }))
        }
        appel?.let { a -> add(Zone(RectF(width - marge - pAppel.measureText(a) - ecart / 2, haut, width.toFloat(), bas), context.getString(R.string.ong_retour_appel, a.substringAfter(' ')), toucher = { ouvrirAppel() })) }
            ?: add(Zone(RectF(width - marge - pOptions.measureText(txtOptions) - ecart / 2, haut, width.toFloat(), bas), context.getString(R.string.ong_options_parle), toucher = { ouvrirOptions() }))
    }
    private val acces = Accessible(this, ::zonesAccessibles)
    override fun getAccessibilityNodeProvider() = acces
    override fun dispatchHoverEvent(e: MotionEvent) = acces.survol(e) || super.dispatchHoverEvent(e)

    override fun onDraw(c: Canvas) {
        acces.dessine()
        if (xTrait.isNaN()) xTrait = xDe(actif)
        var x = marge
        for ((i, n) in noms.withIndex()) {
            p.color = if (i == actif) Couleurs.BLANC else Couleurs.DISCRET
            c.drawText(n, x, yTexte, p)
            x += p.measureText(n) + ecart
        }
        c.drawRect(xTrait, yTexte + dp(14f), xTrait + dp(28f), yTexte + dp(16f), pTrait)
        appel?.let { c.drawText(it, width - marge, yTexte, pAppel) } ?: c.drawText(txtOptions, width - marge, yTexte, pOptions)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.y < yTexte - dp(40f) || e.y > yTexte + dp(26f)) return false     // hors de la rangée : le contenu dessous reçoit
        if (e.actionMasked == MotionEvent.ACTION_UP) {
            appel?.let { a ->
                if (e.x >= width - marge - pAppel.measureText(a) - ecart / 2) {
                    performHapticFeedback(HapticFeedbackConstants.SEGMENT_TICK); ouvrirAppel(); return true
                }
            } ?: run {
                if (e.x >= width - marge - pOptions.measureText(txtOptions) - ecart / 2) {
                    performHapticFeedback(HapticFeedbackConstants.SEGMENT_TICK); ouvrirOptions(); return true
                }
            }
            var x = marge
            for ((i, n) in noms.withIndex()) {
                val l = p.measureText(n)
                if (e.x >= x - ecart / 2 && e.x <= x + l + ecart / 2) {
                    if (i != actif) { performHapticFeedback(HapticFeedbackConstants.SEGMENT_TICK); poser(i); choisir(i) }
                    break
                }
                x += l + ecart
            }
        }
        return true
    }
}
