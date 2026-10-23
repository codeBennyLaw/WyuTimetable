package cn.wyu.timetable.ui

import android.animation.ValueAnimator
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.RectF
import android.view.View
import android.os.SystemClock
import androidx.dynamicanimation.animation.FloatValueHolder
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce
import java.lang.ref.WeakReference

/** 在打开和关闭时分别读取来源位置，兼容滚动、分页位移和窗口边距。 */
class DialogOrigin(view: View, private val localBounds: (() -> RectF?)? = null) {
    companion object {
        /** 只在当前操作的调用栈内传递；异步入口需要显式保存，避免串到后来的操作。 */
        internal var current: DialogOrigin? = null
            private set

        internal fun <T> withOrigin(origin: DialogOrigin?, action: () -> T): T {
            val previous = current
            current = origin
            return try { action() } finally { current = previous }
        }
    }
    private val source = WeakReference(view)

    internal fun windowToken(): android.os.IBinder? = source.get()?.windowToken

    internal fun boundsIn(parent: View): RectF? {
        val view = source.get() ?: return null
        if (!view.isAttachedToWindow || !view.isShown || !parent.isAttachedToWindow) return null
        val visible = Rect()
        // 不使用带有控件自身 scrollX/Y 的局部内容坐标，单行文字滚动也不改变入口外框。
        if (!view.getGlobalVisibleRect(visible)) return null
        val visibleOnScreen = RectF(visible)
        val rootToScreen = Matrix()
        screenMatrix(view.rootView, rootToScreen)
        rootToScreen.mapRect(visibleOnScreen)
        val bounds = if (localBounds == null) RectF(0f, 0f, view.width.toFloat(), view.height.toFloat())
            else localBounds.invoke()?.let(::RectF) ?: return null
        val toScreen = Matrix()
        screenMatrix(view, toScreen)
        toScreen.mapRect(bounds)
        if (!bounds.intersect(visibleOnScreen) || bounds.width() < 1f || bounds.height() < 1f) return null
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
    private val origin: DialogOrigin,
    private val onProgress: (Float) -> Unit = {}
) {
    private val sourceBounds = RectF()
    private val targetBounds = RectF()
    private val bounds = RectF()
    private val value = FloatValueHolder(0f)
    private var progress = 0f
    private var velocity = 0f
    private var ready = false
    private var exiting = false
    private var onComplete: (() -> Unit)? = null
    private var backStart = Float.NaN
    private var backAt = 0L
    private val spring = SpringAnimation(value).apply {
        this.spring = SpringForce(1f).apply { stiffness = 720f; dampingRatio = 1f }
        setMinimumVisibleChange(.001f)
        setMinValue(0f); setMaxValue(1f)
        addUpdateListener { _, position, speed ->
            progress = position
            velocity = speed
            frame()
        }
        addEndListener { _, cancelled, _, _ ->
            if (!cancelled) {
                if (this.spring!!.finalPosition == 1f) reset()
                val completion = onComplete
                onComplete = null
                completion?.invoke()
            }
        }
    }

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
        cancel()
        panel.animate().cancel()
        sourceBounds.set(from)
        targetBounds.set(panel.left.toFloat(), panel.top.toFloat(), panel.right.toFloat(), panel.bottom.toFloat())
        ready = true
        exiting = false
        progress = 0f; velocity = 0f
        frame()
        spring.setStartValue(0f).setStartVelocity(0f)
        spring.animateToFinalPosition(1f)
        return true
    }

    fun exit(onEnd: () -> Unit): Boolean {
        val parent = panel.parent as? View ?: return false
        val target = origin.boundsIn(parent) ?: return false
        if (panel.width == 0 || panel.height == 0) return false
        if (!ValueAnimator.areAnimatorsEnabled()) { cancel(); onEnd(); return true }
        if (!ready) return false
        if (!backStart.isNaN() && SystemClock.uptimeMillis() - backAt > 64L) velocity = 0f
        // 同一路径直接反向施力，保留入场或手势已有的速度。
        if (target != sourceBounds) {
            val left = panel.left + panel.translationX + panel.pivotX * (1f - panel.scaleX)
            val top = panel.top + panel.translationY + panel.pivotY * (1f - panel.scaleY)
            val oldWidth = targetBounds.width() - sourceBounds.width()
            val currentWidth = panel.width * panel.scaleX
            spring.cancel()
            targetBounds.set(left, top, left + currentWidth, top + panel.height * panel.scaleY)
            sourceBounds.set(target)
            velocity = if (kotlin.math.abs(currentWidth - target.width()) > 1f)
                velocity * oldWidth / (currentWidth - target.width()) else 0f
            progress = 1f
            value.value = progress
            spring.setStartValue(progress).setStartVelocity(velocity.coerceIn(-8f, 8f))
        } else if (!spring.isRunning) {
            spring.setStartValue(progress).setStartVelocity(velocity.coerceIn(-8f, 8f))
        }
        backStart = Float.NaN
        exiting = true
        onComplete = onEnd
        spring.animateToFinalPosition(0f)
        return true
    }

    fun beginBack() {
        if (!ready || !ValueAnimator.areAnimatorsEnabled()) return
        spring.cancel()
        backStart = progress
        backAt = SystemClock.uptimeMillis()
        velocity = 0f
    }

    fun updateBack(fraction: Float) {
        if (backStart.isNaN()) return
        val next = backStart * (1f - .8f * fraction.coerceIn(0f, 1f))
        val now = SystemClock.uptimeMillis()
        val elapsed = (now - backAt).coerceAtLeast(8L)
        velocity = (.5f * velocity + .5f * (next - progress) * 1000f / elapsed).coerceIn(-8f, 8f)
        backAt = now
        progress = next
        value.value = next
        frame()
    }

    fun cancelBack() {
        if (backStart.isNaN()) return
        if (SystemClock.uptimeMillis() - backAt > 64L) velocity = 0f
        backStart = Float.NaN
        if (!ValueAnimator.areAnimatorsEnabled()) { reset(); return }
        spring.setStartValue(progress).setStartVelocity(velocity)
        spring.animateToFinalPosition(1f)
    }

    private fun frame() {
        if (!exiting) targetBounds.set(panel.left.toFloat(), panel.top.toFloat(), panel.right.toFloat(), panel.bottom.toFloat())
        val fraction = progress.coerceIn(0f, 1f)
        bounds.set(sourceBounds.left + (targetBounds.left - sourceBounds.left) * fraction,
            sourceBounds.top + (targetBounds.top - sourceBounds.top) * fraction,
            sourceBounds.right + (targetBounds.right - sourceBounds.right) * fraction,
            sourceBounds.bottom + (targetBounds.bottom - sourceBounds.bottom) * fraction)
        panel.scaleX = bounds.width() / panel.width
        panel.scaleY = bounds.height() / panel.height
        panel.translationX = bounds.left - panel.left + panel.pivotX * (panel.scaleX - 1f)
        panel.translationY = bounds.top - panel.top + panel.pivotY * (panel.scaleY - 1f)
        // 玻璃可改变宽高比，文字始终等比缩放，避免狭窄卡片展开时字形被拉长。
        val scale = minOf(panel.scaleX, panel.scaleY)
        content.scaleX = scale / panel.scaleX
        content.scaleY = scale / panel.scaleY
        panel.alpha = smooth(fraction / .12f)
        content.alpha = smooth((fraction - .1f) / .75f)
        onProgress(fraction)
    }

    private fun smooth(value: Float): Float = value.coerceIn(0f, 1f).let { it * it * (3f - 2f * it) }

    private fun reset() {
        panel.scaleX = 1f; panel.scaleY = 1f
        panel.translationX = 0f; panel.translationY = 0f
        panel.alpha = 1f; content.alpha = 1f
        content.scaleX = 1f; content.scaleY = 1f
        progress = 1f; velocity = 0f
        onProgress(1f)
    }

    fun cancel() {
        spring.cancel()
        onComplete = null
        backStart = Float.NaN
    }
}

/** 点击、键盘和无障碍激活共用实际控件的位置，不接管原生触摸分发。 */
internal fun View.setOnDialogClickListener(action: (View) -> Unit) {
    setOnClickListener { clicked ->
        if (GlassDialog.canInteract(clicked)) DialogOrigin.withOrigin(DialogOrigin(clicked)) { action(clicked) }
    }
}

internal fun View.setOnDialogLongClickListener(action: (View) -> Boolean) {
    setOnLongClickListener { clicked ->
        GlassDialog.canInteract(clicked) && DialogOrigin.withOrigin(DialogOrigin(clicked)) { action(clicked) }
    }
}
