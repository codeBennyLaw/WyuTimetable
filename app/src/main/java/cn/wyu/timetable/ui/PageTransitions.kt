package cn.wyu.timetable.ui

import android.animation.ValueAnimator
import android.content.Context
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import androidx.core.view.doOnPreDraw

/** 页面仍是缓存的真实视图；底栏入口保持原位，各页分别展开和收回。 */
internal class PageTransitions(private val host: FrameLayout, private val dock: BottomPillBar) {
    private inner class Entry(val view: View, tab: BottomPillBar.Tab) {
        val accessibility = view.importantForAccessibility
        val motion = DialogOriginMotion(view, dock.originFor(tab), expandedCornerDp = 0, onExpanded = {
            if (active === this) {
                previewTarget?.takeIf { it !== this }?.let(::hide)
                previewTarget = null
            }
        })
    }
    private val entries = mutableMapOf<View, Entry>()
    private var active: Entry? = null
    private var previewTarget: Entry? = null

    val isTransitioning: Boolean get() = active?.motion?.isAnimating == true

    fun show(view: View, tab: BottomPillBar.Tab, animate: Boolean) {
        val entry = entries.getOrPut(view) { Entry(view, tab) }
        val previous = active
        val wasPreview = previewTarget === entry
        active = entry
        makeVisible(entry)
        view.importantForAccessibility = entry.accessibility
        host.bringChildToFront(view)
        if (previous === entry) { entry.motion.cancelBack(); return }
        previewTarget = null
        fun reveal() {
            if (active !== entry) return
            if (!animate || previous == null || wasPreview) entry.motion.showImmediately() else entry.motion.enter()
        }
        if (view.isLaidOut && !view.isLayoutRequested) reveal() else {
            view.alpha = 0f
            view.doOnPreDraw { reveal() }
        }
        entries.values.filter { it !== entry && it.view.visibility == View.VISIBLE }.forEach { outgoing ->
            outgoing.view.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            if (!animate) hide(outgoing)
            else if (!outgoing.motion.exit { if (active !== outgoing) hide(outgoing) }) hide(outgoing)
        }
    }

    fun beginBack(target: View?) {
        if (!ValueAnimator.areAnimatorsEnabled()) return
        val background = entries[target] ?: return
        val current = active ?: return
        if (background === current) return
        previewTarget = background
        makeVisible(background)
        background.motion.showImmediately()
        background.view.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        host.bringChildToFront(current.view)
        current.motion.beginBack()
    }

    fun updateBack(progress: Float) { active?.motion?.updateBack(progress) }
    fun cancelBack() { active?.motion?.cancelBack() }

    private fun makeVisible(entry: Entry) {
        val wasHidden = entry.view.visibility != View.VISIBLE
        entry.view.visibility = View.VISIBLE
        // 保留布局缓存，但恢复页自己的显示列表，避免透明度合成复用旧的离屏结果。
        if (wasHidden) entry.view.invalidate()
    }

    private fun hide(entry: Entry) {
        entry.motion.hide()
        // 保留缓存页的测量与布局；再次显示时不让整棵页面树重新布局。
        // INVISIBLE 同样停止绘制、触摸及玻璃采样，隐藏页也不会进入辅助功能树。
        entry.view.visibility = View.INVISIBLE
        entry.view.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
    }

    fun cancel() { entries.values.forEach { it.motion.cancel() } }
}

/** 转场中的下层页面不接受误触，底栏作为独立视图仍可连续切换。 */
internal class PageTransitionHost(context: Context) : FrameLayout(context) {
    var transitioning: () -> Boolean = { false }
    override fun dispatchTouchEvent(event: MotionEvent): Boolean = if (transitioning()) true else super.dispatchTouchEvent(event)
}
