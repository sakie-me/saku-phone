package app.sakixi

import android.graphics.Rect
import android.graphics.RectF
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import android.view.accessibility.AccessibilityNodeProvider

/**
 * Lecteur d'écran (TalkBack) pour les vues dessinées à la main.
 *
 * Saki et Saku dessinent eux-mêmes leurs listes, leurs cases et leur clavier : pour Android, ce n'est qu'une
 * image. Ici, chaque vue décrit EN COULISSE ce qu'il y a à chaque endroit (« ligne 3, Firefox », « Wi-Fi,
 * allumé »). Rien n'est dessiné, rien ne bouge à l'écran : sans lecteur d'écran, tout ceci ne fait rien.
 * Même principe que l'outil standard d'Android (ExploreByTouchHelper), écrit ici pour n'ajouter aucune dépendance.
 */
class Zone(
    val cadre: RectF,                      // où elle est, en pixels de la vue
    val texte: String,                     // ce que dit le lecteur d'écran
    val toucher: (() -> Unit)? = null,     // double toucher
    val appuiLong: (() -> Unit)? = null,
    val coche: Boolean? = null,            // interrupteur : allumé / éteint
    val titre: Boolean = false,            // en-tête (navigation par titres)
    val nomAppuiLong: String? = null,      // ce que fait l'appui long, dit par le lecteur
    val valeur: Float? = null,             // curseur (0 à 1) : luminosité, volume
    val regler: ((Int) -> Unit)? = null,   // curseur : +1 / -1 (glisser vers le haut ou le bas avec TalkBack)
)

class Accessible(
    private val vue: View,
    private val zones: () -> List<Zone>,
    /** Défilement demandé par le lecteur d'écran (+1 / -1) ; renvoie vrai s'il a eu lieu. null : pas de défilement. */
    private val defiler: ((Int) -> Boolean)? = null,
) : AccessibilityNodeProvider() {
    private val am = vue.context.getSystemService(AccessibilityManager::class.java)
    private var focus = AUCUNE
    private var survolee = AUCUNE
    private var cache: List<Zone> = emptyList()
    private var envoiPrevu = false

    private fun liste(): List<Zone> { cache = zones(); return cache }

    override fun createAccessibilityNodeInfo(id: Int): AccessibilityNodeInfo? {
        if (id == View.NO_ID) {
            val info = AccessibilityNodeInfo(vue)
            vue.onInitializeAccessibilityNodeInfo(info)
            liste().indices.forEach { info.addChild(vue, it) }
            defiler?.let {
                info.isScrollable = true
                info.addAction(AccessibilityAction.ACTION_SCROLL_FORWARD)
                info.addAction(AccessibilityAction.ACTION_SCROLL_BACKWARD)
            }
            return info
        }
        val z = cache.getOrNull(id) ?: liste().getOrNull(id) ?: return null
        val info = AccessibilityNodeInfo(vue, id)
        info.setParent(vue)
        info.packageName = vue.context.packageName
        info.className = when { z.valeur != null -> "android.widget.SeekBar"; z.coche != null -> "android.widget.Switch"; z.toucher != null -> "android.widget.Button"; else -> "android.widget.TextView" }
        z.valeur?.let {
            info.rangeInfo = AccessibilityNodeInfo.RangeInfo(AccessibilityNodeInfo.RangeInfo.RANGE_TYPE_PERCENT, 0f, 100f, it * 100f)
            info.isFocusable = true
            info.addAction(AccessibilityAction.ACTION_SCROLL_FORWARD); info.addAction(AccessibilityAction.ACTION_SCROLL_BACKWARD)
        }
        info.contentDescription = z.texte
        info.isEnabled = true
        info.isVisibleToUser = true
        info.isFocusable = z.toucher != null
        info.isHeading = z.titre
        z.coche?.let { info.isCheckable = true; info.isChecked = it }
        if (z.toucher != null) { info.isClickable = true; info.addAction(AccessibilityAction.ACTION_CLICK) }
        if (z.appuiLong != null) {
            info.isLongClickable = true
            info.addAction(AccessibilityAction(AccessibilityNodeInfo.ACTION_LONG_CLICK, z.nomAppuiLong))
        }
        if (focus == id) { info.isAccessibilityFocused = true; info.addAction(AccessibilityAction.ACTION_CLEAR_ACCESSIBILITY_FOCUS) }
        else info.addAction(AccessibilityAction.ACTION_ACCESSIBILITY_FOCUS)
        val r = Rect(); z.cadre.roundOut(r)
        val pos = IntArray(2); vue.getLocationOnScreen(pos)
        r.offset(pos[0], pos[1])
        info.setBoundsInScreen(r)
        return info
    }

    override fun performAction(id: Int, action: Int, args: Bundle?): Boolean {
        if (id == View.NO_ID) {
            return when (action) {
                AccessibilityNodeInfo.ACTION_SCROLL_FORWARD -> defiler?.invoke(1)?.also { if (it) contenuChange() } ?: false
                AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD -> defiler?.invoke(-1)?.also { if (it) contenuChange() } ?: false
                else -> vue.performAccessibilityAction(action, args)
            }
        }
        val z = cache.getOrNull(id) ?: return false
        return when (action) {
            AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS -> {
                if (focus == id) return false
                val avant = focus; focus = id
                if (avant != AUCUNE) envoyer(avant, AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUS_CLEARED)
                envoyer(id, AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED); true
            }
            AccessibilityNodeInfo.ACTION_CLEAR_ACCESSIBILITY_FOCUS -> {
                if (focus != id) return false
                focus = AUCUNE; envoyer(id, AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUS_CLEARED); true
            }
            AccessibilityNodeInfo.ACTION_CLICK -> z.toucher?.let { it(); envoyer(id, AccessibilityEvent.TYPE_VIEW_CLICKED); true } ?: false
            AccessibilityNodeInfo.ACTION_LONG_CLICK -> z.appuiLong?.let { it(); envoyer(id, AccessibilityEvent.TYPE_VIEW_LONG_CLICKED); true } ?: false
            AccessibilityNodeInfo.ACTION_SCROLL_FORWARD -> z.regler?.let { it(1); vue.postDelayed({ valeurChangee(id) }, 120); true } ?: false
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD -> z.regler?.let { it(-1); vue.postDelayed({ valeurChangee(id) }, 120); true } ?: false
            else -> false
        }
    }

    /** À appeler depuis dispatchHoverEvent : en exploration au toucher, le doigt qui glisse « survole » les zones. */
    fun survol(e: MotionEvent): Boolean {
        if (!am.isEnabled || !am.isTouchExplorationEnabled) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_HOVER_ENTER, MotionEvent.ACTION_HOVER_MOVE -> {
                val i = liste().indexOfFirst { it.cadre.contains(e.x, e.y) }
                changerSurvol(i)
                return i != AUCUNE
            }
            MotionEvent.ACTION_HOVER_EXIT -> { if (survolee != AUCUNE) { changerSurvol(AUCUNE); return true } }
        }
        return false
    }

    private fun changerSurvol(i: Int) {
        if (i == survolee) return
        val avant = survolee; survolee = i
        envoyer(i, AccessibilityEvent.TYPE_VIEW_HOVER_ENTER)
        envoyer(avant, AccessibilityEvent.TYPE_VIEW_HOVER_EXIT)
    }

    /** À appeler au début de onDraw : si ce qui est décrit a VRAIMENT changé (texte, état, place), le lecteur
     *  d'écran relit, au plus 4 fois par seconde. Une animation qui ne change rien ne le dérange pas. */
    private var signature = 0
    fun dessine() {
        if (envoiPrevu || !am.isEnabled) return
        envoiPrevu = true
        vue.postDelayed({
            envoiPrevu = false
            val sig = liste().fold(17) { h, z -> 31 * h + z.texte.hashCode() + 7 * (z.coche?.hashCode() ?: 0) + 13 * ((z.valeur ?: 0f) * 100).toInt() + 3 * z.cadre.top.toInt() }
            if (sig != signature) { signature = sig; contenuChange() }
        }, 250)
    }

    private fun contenuChange() {
        if (!am.isEnabled) return
        val ev = AccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)
        ev.contentChangeTypes = AccessibilityEvent.CONTENT_CHANGE_TYPE_SUBTREE
        vue.onInitializeAccessibilityEvent(ev)
        vue.parent?.requestSendAccessibilityEvent(vue, ev)
    }

    /** Fait dire une phrase au lecteur d'écran (un changement qu'on ne voit pas toucher : appel entrant, numéro tapé…). */
    fun annoncer(texte: String) { if (am.isEnabled) vue.announceForAccessibility(texte) }

    /** Curseur bougé : le lecteur dit la nouvelle valeur. */
    private fun valeurChangee(id: Int) {
        val z = liste().getOrNull(id) ?: return
        z.valeur?.let { annoncer("${Math.round(it * 100)} %") }
    }

    private fun envoyer(id: Int, type: Int) {
        if (id == AUCUNE || !am.isEnabled) return
        val z = cache.getOrNull(id) ?: return
        val ev = AccessibilityEvent(type)
        ev.setSource(vue, id)
        ev.packageName = vue.context.packageName
        ev.className = "android.view.View"
        ev.contentDescription = z.texte
        z.coche?.let { ev.isChecked = it }
        vue.parent?.requestSendAccessibilityEvent(vue, ev)
    }

    companion object { const val AUCUNE = -1 }
}

/**
 * Ce qui est recouvert n'existe plus pour le lecteur d'écran : panneau, OPTIONS, fiche… posés par-dessus
 * cachent au lecteur ce qu'il y a dessous (sinon il lirait l'accueil caché derrière le panneau).
 * `couvrantes` : les couches qui recouvrent tout ce qui est en dessous quand elles sont visibles.
 */
fun masquerLeCouvert(racine: android.view.ViewGroup, couvrantes: List<View>) {
    racine.viewTreeObserver.addOnGlobalLayoutListener {
        var couvert = false
        for (i in racine.childCount - 1 downTo 0) {
            val v = racine.getChildAt(i)
            val voulu = if (couvert) View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS else View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
            if (v.importantForAccessibility != voulu) v.importantForAccessibility = voulu
            if (v.visibility == View.VISIBLE && v in couvrantes) couvert = true
        }
    }
}
