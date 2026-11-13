package cn.wyu.timetable.ui

import android.animation.ValueAnimator
import android.graphics.RectF
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.view.Choreographer
import android.view.View
import kotlin.math.abs

/** 页面、菜单与弹窗共用的实时视图收放；所有维度各自保留速度，入口移动也能连续转向。 */
internal class DialogOriginMotion(
    private val panel: View,
    private val origin: DialogOrigin?,
    private val onProgress: (Float) -> Unit = {},
    cornerDp: Int = 28,
    expandedCornerDp: Int = cornerDp,
    private val onExpanded: () -> Unit = {}
) : Choreographer.FrameCallback {
    private val viewport = SurfaceViewport(panel, Glass.dp(panel.context, cornerDp).toFloat(),
        Glass.dp(panel.context, expandedCornerDp).toFloat())
    private val spring = SpatialSpring(FloatArray(5), stiffness = OriginAppearance.SPATIAL_STIFFNESS)
    // 展开前段更早显现，让入口附近的轮廓可见；退场保留较缓的渐隐。
    private val opacitySpring = SpatialSpring(FloatArray(1), stiffness = OriginAppearance.ENTER_OPACITY_STIFFNESS)
    private val opaque = floatArrayOf(1f)
    private val transparent = floatArrayOf(0f)
    private var backOpacity = 1f
    private val expanded = FloatArray(5)
    private val collapsed = FloatArray(5)
    private val backStart = FloatArray(5)
    private val sourceBounds = RectF()
    private var ready = false
    private var closing = false
    private var tracking = false
    private var scheduled = false
    private var lastFrame = 0L
    private var frameInterval = 1f / 60f
    private var sampledAt = 0L
    private var scale = 1f
    private var onComplete: (() -> Unit)? = null
    val isAnimating: Boolean get() = scheduled || tracking
    val isTrackingBack: Boolean get() = tracking

    init {
        panel.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) = Unit
            override fun onViewDetachedFromWindow(view: View) { cancel() }
        })
        panel.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            if (ready && !closing && !tracking && geometry()) {
                if (scheduled) spring.target(expanded) else spring.snap(expanded)
            }
        }
    }

    fun showImmediately() {
        cancel()
        if (!geometry()) return
        ready = true
        closing = false
        spring.snap(expanded)
        opacitySpring.snap(opaque)
        viewport.reset()
        panel.alpha = 1f
        onProgress(1f)
    }

    fun hide() {
        cancel()
        ready = false
        opacitySpring.snap(transparent)
        viewport.reset()
        panel.alpha = 0f
    }

    fun enter(): Boolean {
        if (!geometry()) return false
        closing = false
        tracking = false
        onComplete = null
        if (ready) { animate(expanded); return true }
        ready = true
        spring.snap(collapsed)
        opacitySpring.snap(transparent)
        frame()
        animate(expanded)
        return true
    }

    fun exit(onEnd: () -> Unit): Boolean {
        if (!geometry()) return false
        if (!ready) {
            ready = true
            spring.snap(expanded)
            opaque[0] = panel.alpha
            opacitySpring.snap(opaque)
            opaque[0] = 1f
        }
        closing = true
        tracking = false
        expireGestureVelocity()
        onComplete = onEnd
        animate(collapsed)
        return true
    }

    fun beginBack() {
        if (!ready || closing || !ValueAnimator.areAnimatorsEnabled()) return
        stopFrames()
        geometry()
        spring.position.copyInto(backStart)
        backOpacity = opacitySpring.position[0]
        tracking = true
        sampledAt = SystemClock.uptimeMillis()
        // 取消回弹尚未结束时再次拖动，保留当下速度，不重置到展开终点。
    }

    fun updateBack(fraction: Float) {
        if (!tracking) return
        if (!ValueAnimator.areAnimatorsEnabled()) { cancelBack(); return }
        val now = SystemClock.uptimeMillis()
        val elapsed = ((now - sampledAt).coerceAtLeast(8L)) / 1000f
        val amount = .8f * fraction.coerceIn(0f, 1f)
        for (i in spring.position.indices) {
            val next = backStart[i] + (collapsed[i] - backStart[i]) * amount
            // 系统可能合并手势采样；吸收异常的瞬时速度，避免窗口尺寸越过入口后塌到零。
            val limit = maxOf(abs(expanded[i] - collapsed[i]), abs(backStart[i] - collapsed[i])) * 6f
            spring.velocity[i] = (.5f * spring.velocity[i] + .5f * (next - spring.position[i]) / elapsed)
                .coerceIn(-limit, limit)
            spring.position[i] = next
        }
        val alpha = backOpacity * (1f - amount)
        opacitySpring.velocity[0] = (.5f * opacitySpring.velocity[0] +
            .5f * (alpha - opacitySpring.position[0]) / elapsed).coerceIn(-6f, 6f)
        opacitySpring.position[0] = alpha
        sampledAt = now
        frame()
    }

    fun cancelBack() {
        if (!tracking) return
        tracking = false
        expireGestureVelocity()
        geometry()
        animate(expanded)
    }

    private fun expireGestureVelocity() {
        if (sampledAt != 0L && SystemClock.uptimeMillis() - sampledAt > 80L) {
            spring.velocity.fill(0f)
            opacitySpring.velocity.fill(0f)
        }
        sampledAt = 0L
    }

    private fun geometry(): Boolean {
        val parent = panel.parent as? View ?: return false
        if (panel.width == 0 || panel.height == 0) return false
        expanded[0] = (panel.left + panel.right) / 2f
        expanded[1] = (panel.top + panel.bottom) / 2f
        expanded[2] = panel.width.toFloat()
        expanded[3] = panel.height.toFloat()
        expanded[4] = 1f
        val source = sourceBounds.takeIf { origin?.boundsIn(parent, it) == true }
        viewport.originRoundness = if (source != null) origin?.roundness() else null
        collapsed[0] = source?.centerX() ?: expanded[0]
        collapsed[1] = source?.centerY() ?: expanded[1]
        collapsed[2] = source?.width() ?: expanded[2] * .93f
        collapsed[3] = source?.height() ?: expanded[3] * .93f
        collapsed[4] = 0f
        return true
    }

    private fun animate(target: FloatArray) {
        spring.target(target)
        opacitySpring.setStiffness(if (closing) OriginAppearance.EXIT_OPACITY_STIFFNESS else OriginAppearance.ENTER_OPACITY_STIFFNESS)
        opacitySpring.target(if (closing) transparent else opaque)
        scale = durationScale()
        if (scale == 0f) { finish(); return }
        if (!scheduled) {
            // 窗口准备和首次 traversal 不属于已经显示的动画时间。
            // 首次回调推进一个显示周期，既不原地等一拍，也不把等待时间直接跳成终点。
            frameInterval = 1f / (panel.display?.refreshRate?.takeIf { it.isFinite() && it >= 30f } ?: 60f)
            lastFrame = 0L
            scheduled = true
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    override fun doFrame(frameTimeNanos: Long) {
        scheduled = false
        val currentScale = if (Build.VERSION.SDK_INT >= 33) ValueAnimator.getDurationScale() else scale
        if (!ValueAnimator.areAnimatorsEnabled() || currentScale == 0f) { finish(); return }
        val elapsed = (if (lastFrame == 0L) frameInterval else
            ((frameTimeNanos - lastFrame).coerceAtLeast(0L) / 1_000_000_000f)
                .coerceAtMost(frameInterval * 2f)) / currentScale
        lastFrame = frameTimeNanos
        val settled = spring.advance(elapsed)
        opacitySpring.advance(elapsed)
        // 已低于一个透明度刻度时完成交接，避免不可见的弹簧尾段继续占用采样和动画帧。
        val alpha = OriginAppearance.opacity(opacitySpring.position[0])
        val handedOff = closing && alpha <= 1f / 255f
        if (handedOff || settled && alpha >= 1f - 1f / 255f) finish() else {
            frame()
            scheduled = true
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    private fun durationScale(): Float = if (!ValueAnimator.areAnimatorsEnabled()) 0f
        else if (Build.VERSION.SDK_INT >= 33) ValueAnimator.getDurationScale()
        else Settings.Global.getFloat(panel.context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f).coerceAtLeast(0f)

    private fun frame() {
        val pose = spring.position
        val progress = pose[4].coerceIn(0f, 1f)
        viewport.render(pose[0], pose[1], pose[2].coerceAtLeast(1f), pose[3].coerceAtLeast(1f), progress)
        // 正文和底色作为同一块表面渐入渐出，透明度直接承接当前姿态。
        panel.alpha = OriginAppearance.opacity(opacitySpring.position[0])
        onProgress(progress)
    }

    private fun finish() {
        stopFrames()
        spring.snap(spring.target)
        opacitySpring.snap(opacitySpring.target)
        frame()
        if (!closing) { viewport.reset(); panel.alpha = 1f; onExpanded() }
        val completion = onComplete
        onComplete = null
        completion?.invoke()
    }

    private fun stopFrames() {
        if (scheduled) Choreographer.getInstance().removeFrameCallback(this)
        scheduled = false
        lastFrame = 0L
    }

    fun cancel() {
        stopFrames()
        tracking = false
        onComplete = null
    }
}
