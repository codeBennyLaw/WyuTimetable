package cn.wyu.timetable.ui

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.RectF
import android.view.View
import android.view.animation.PathInterpolator
import java.lang.ref.WeakReference

/** 在打开和关闭时分别读取来源位置，兼容滚动、分页位移和窗口边距。 */
class DialogOrigin(view: View, private val localBounds: () -> RectF?) {
    private val source = WeakReference(view)

    internal fun boundsIn(parent: View): RectF? {
        val view = source.get() ?: return null
        if (!view.isAttachedToWindow || !view.isShown || !parent.isAttachedToWindow) return null
        val visible = Rect()
        if (!view.getLocalVisibleRect(visible)) return null
        val bounds = localBounds()?.let(::RectF) ?: return null
        if (!bounds.intersect(RectF(visible)) || bounds.width() < 1f || bounds.height() < 1f) return null
        val toScreen = Matrix()
        screenMatrix(view, toScreen)
        toScreen.mapRect(bounds)
        val parentToScreen = Matrix()
        screenMatrix(parent, parentToScreen)
        val toParent = Matrix()
        if (!parentToScreen.invert(toParent)) return null
        toParent.mapRect(bounds)
        return bounds
    }

    /** 不调用 Android 10 才公开的坐标 API，Android 8–9 也可沿卡片展开。 */
    private fun screenMatrix(view: View, matrix: Matrix) {
        val parent = view.parent as? View
        if (parent != null) {
            screenMatrix(parent, matrix)
            matrix.preTranslate(-parent.scrollX.toFloat(), -parent.scrollY.toFloat())
            matrix.preTranslate(view.left.toFloat(), view.top.toFloat())
            matrix.preConcat(view.matrix)
        } else {
            val location = IntArray(2)
            view.getLocationOnScreen(location)
            matrix.set(view.matrix)
            val point = floatArrayOf(0f, 0f)
            matrix.mapPoints(point)
            matrix.postTranslate(location[0] - point[0], location[1] - point[1])
        }
    }
}

/** 只改变面板的渲染变换，不在每帧重新测量正文或玻璃。 */
internal class DialogOriginMotion(
    private val panel: View,
    private val content: View,
    private val origin: DialogOrigin
) {
    private var animator: ValueAnimator? = null

    init {
        panel.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) = Unit
            override fun onViewDetachedFromWindow(view: View) { cancel() }
        })
    }

    fun enter(): Boolean {
        val parent = panel.parent as? View ?: return false
        val from = origin.boundsIn(parent) ?: return false
        if (panel.width == 0 || panel.height == 0) return false
        if (!ValueAnimator.areAnimatorsEnabled()) { reset(); return true }
        val target = RectF(panel.left.toFloat(), panel.top.toFloat(), panel.right.toFloat(), panel.bottom.toFloat())
        frame(from)
        panel.alpha = 0f
        content.alpha = 0f
        animate(from, target, 360L, opening = true) { reset() }
        return true
    }

    fun exit(onEnd: () -> Unit): Boolean {
        val parent = panel.parent as? View ?: return false
        val target = origin.boundsIn(parent) ?: return false
        if (panel.width == 0 || panel.height == 0) return false
        if (!ValueAnimator.areAnimatorsEnabled()) { cancel(); onEnd(); return true }
        // 提前关闭时从当前帧继续，不跳回完全展开的状态。
        val left = panel.left + panel.translationX + panel.pivotX * (1f - panel.scaleX)
        val top = panel.top + panel.translationY + panel.pivotY * (1f - panel.scaleY)
        val from = RectF(left, top, left + panel.width * panel.scaleX, top + panel.height * panel.scaleY)
        animate(from, target, 300L, opening = false, onEnd = onEnd)
        return true
    }

    private fun animate(from: RectF, to: RectF, duration: Long, opening: Boolean, onEnd: () -> Unit) {
        cancel()
        panel.animate().cancel()
        val startAlpha = panel.alpha
        val startContentAlpha = content.alpha
        val bounds = RectF()
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            this.duration = duration
            interpolator = if (opening) PathInterpolator(.2f, 0f, 0f, 1f)
                else PathInterpolator(.4f, 0f, .2f, 1f)
            addUpdateListener {
                val fraction = it.animatedValue as Float
                bounds.set(from.left + (to.left - from.left) * fraction,
                    from.top + (to.top - from.top) * fraction,
                    from.right + (to.right - from.right) * fraction,
                    from.bottom + (to.bottom - from.bottom) * fraction)
                frame(bounds)
                panel.alpha = if (opening) (fraction / .12f).coerceIn(0f, 1f)
                    else startAlpha * ((1f - fraction) / .35f).coerceIn(0f, 1f)
                content.alpha = if (opening) ((fraction - .12f) / .65f).coerceIn(0f, 1f)
                    else startContentAlpha * (1f - fraction)
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    animator = null
                    onEnd()
                }
            })
            start()
        }
    }

    private fun frame(bounds: RectF) {
        panel.scaleX = bounds.width() / panel.width
        panel.scaleY = bounds.height() / panel.height
        panel.translationX = bounds.left - panel.left + panel.pivotX * (panel.scaleX - 1f)
        panel.translationY = bounds.top - panel.top + panel.pivotY * (panel.scaleY - 1f)
    }

    private fun reset() {
        panel.scaleX = 1f; panel.scaleY = 1f
        panel.translationX = 0f; panel.translationY = 0f
        panel.alpha = 1f; content.alpha = 1f
    }

    fun cancel() {
        animator?.removeAllListeners()
        animator?.cancel()
        animator = null
    }
}
