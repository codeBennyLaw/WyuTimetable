package cn.wyu.timetable.ui

import android.content.Context
import android.content.res.Configuration
import android.graphics.Matrix
import android.os.Build
import android.os.PowerManager
import android.view.View
import androidx.dynamicanimation.animation.FloatValueHolder
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce
import com.qmdeve.liquidglass.widget.LiquidGlassView
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.tanh

/** 统一管理玻璃材质和设备性能档位。 */
object GlassMaterial {

    enum class Tier { OVERLAY, BASE, ACCENT }

    /** 0=完整，1=省电，2=不支持着色器。 */
    object Budget {
        fun level(context: Context): Int = when {
            Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU -> 2
            isPowerSave(context) -> 1
            else -> 0
        }

        private fun isPowerSave(context: Context): Boolean = runCatching {
            (context.getSystemService(Context.POWER_SERVICE) as PowerManager).isPowerSaveMode
        }.getOrDefault(false)
    }

    fun apply(view: LiquidGlassView, tier: Tier, context: Context, cornerDp: Int? = null) {
        val budget = Budget.level(context)
        val night = isNight(context)
        runCatching {
            when (tier) {
                Tier.OVERLAY -> {
                    view.setCornerRadius(Glass.dp(context, cornerDp ?: 28).toFloat())
                    view.setRefractionHeight(Glass.dp(context, 18).toFloat())
                    view.setRefractionOffset(Glass.dp(context, 34).toFloat())
                    view.setBlurRadius(if (budget == 0) 12f else 7f)
                    view.setDispersion(if (budget == 0) 0.85f else 0.45f)
                    view.setTintAlpha(if (night) 0.16f else 0.08f)
                }
                // 底部栏使用窄边折射。
                Tier.BASE -> {
                    view.setCornerRadius(Glass.dp(context, cornerDp ?: 32).toFloat())
                    view.setRefractionHeight(Glass.dp(context, 20).toFloat())
                    view.setRefractionOffset(Glass.dp(context, 40).toFloat())
                    view.setBlurRadius(if (budget == 0) 9f else 5f)
                    view.setDispersion(if (budget == 0) 0.7f else 0.4f)
                    view.setTintAlpha(if (night) 0.12f else 0.05f)
                }
                // 胶囊和按钮使用细折射边。
                Tier.ACCENT -> {
                    view.setCornerRadius(Glass.dp(context, cornerDp ?: 24).toFloat())
                    view.setRefractionHeight(Glass.dp(context, 9).toFloat())
                    view.setRefractionOffset(Glass.dp(context, 22).toFloat())
                    view.setBlurRadius(if (budget == 0) 7f else 4f)
                    view.setDispersion(if (budget == 0) 0.55f else 0.3f)
                }
            }
            // 胶囊和按钮保持明亮通透。
            if (tier == Tier.ACCENT) {
                // 表面和颜色透明度分开控制。
                view.setSurfaceAlpha(if (night) 0.68f else 0.62f)
                // 避免液滴变成灰色实心块。
                view.setTintAlpha(if (night) 0.20f else 0.30f)
                view.setTintColorRed(1f); view.setTintColorGreen(1f); view.setTintColorBlue(1f)
            } else if (night) {
                view.setSurfaceAlpha(if (tier == Tier.OVERLAY) 0.76f else 0.70f)
                view.setTintAlpha(0.17f)
                view.setTintColorRed(0.62f); view.setTintColorGreen(0.67f); view.setTintColorBlue(0.76f)
            } else {
                view.setSurfaceAlpha(if (tier == Tier.OVERLAY) 0.78f else 0.72f)
                // 浅色背景增加少量灰度，避免玻璃消失。
                view.setTintAlpha(0.22f)
                view.setTintColorRed(0.82f); view.setTintColorGreen(0.86f); view.setTintColorBlue(0.92f)
            }
            if (budget == 2) {
                view.setBlurRadius(6f)
                view.setDispersion(0.15f)
            }
            view.setTouchEffectEnabled(budget < 2)
        }
    }

    /** 弹窗使用更强的半透明材质。 */
    fun applyDialog(view: LiquidGlassView, context: Context, cornerDp: Int = 28) {
        apply(view, Tier.OVERLAY, context, cornerDp)
        val budget = Budget.level(context)
        runCatching {
            view.setBlurRadius(if (budget == 0) 20f else 12f)
            view.setRefractionHeight(Glass.dp(context, 22).toFloat())
            view.setRefractionOffset(Glass.dp(context, 38).toFloat())
            view.setSurfaceAlpha(if (isNight(context)) 0.82f else 0.84f)
            view.setTintAlpha(if (isNight(context)) 0.22f else 0.16f)
            view.setTouchEffectEnabled(false)
        }
    }

    /** 底栏、液滴和按钮使用清晰折射。 */
    fun applyInteractive(view: LiquidGlassView, tier: Tier, context: Context, cornerDp: Int) {
        apply(view, tier, context, cornerDp)
        val budget = Budget.level(context)
        runCatching {
            // 细折射边，保持主体清晰。
            view.setRefractionHeight(Glass.dp(context, if (tier == Tier.BASE) 12 else 9).toFloat())
            view.setBlurRadius(if (budget == 0) 1.6f else 3f)
            view.setTintAlpha(if (tier == Tier.BASE) 0.055f else 0.025f)
            // 根据主题设置颜色和透明度。
            if (tier == Tier.BASE) {
                view.setSurfaceAlpha(if (budget == 0) 0.86f else 0.74f)
                view.setTintAlpha(if (isNight(context)) 0.10f else 0.035f)
            } else {
                view.setSurfaceAlpha(if (isNight(context)) 0.72f else 0.68f)
                view.setTintAlpha(if (isNight(context)) 0.14f else 0.10f)
            }
            view.setDraggableEnabled(false)
            view.setElasticEnabled(false)
            view.setTouchEffectEnabled(false)
        }
        applyInteractiveMotion(view, tier, context, 0f)
    }

    /** 与 Dock 共用颜色和透明度，按钮采样空白处使用主题底色。 */
    fun applyDockButton(view: LiquidGlassView, context: Context) {
        applyInteractive(view, Tier.BASE, context, cornerDp = 30)
        view.setBlurRadius(0f)
        view.background = null
        view.elevation = 0f
        view.foreground = LensReflection(context.resources.displayMetrics.density)
        view.setSampleBackgroundColor(context.getColor(cn.wyu.timetable.R.color.app_bg))
    }

    /** 下载浮窗沿用 Dock 液滴的折射和色散，仅增加轻微模糊。 */
    fun applyUpdateProgress(view: LiquidGlassView, context: Context) {
        applyInteractive(view, Tier.ACCENT, context, cornerDp = 24)
        applyDockDropletRefraction(view, context)
        view.setBlurRadius(1.6f)
        view.background = null
        view.foreground = LensReflection(context.resources.displayMetrics.density)
        view.setSampleBackgroundColor(context.getColor(cn.wyu.timetable.R.color.app_bg))
    }

    /** Dock 液滴与进度浮窗共用更宽的折射边，拖动时在该强度上继续增强。 */
    fun applyDockDropletRefraction(view: LiquidGlassView, context: Context, speedDpPerSecond: Float = 0f) {
        val boost = (speedDpPerSecond / 2600f).coerceIn(0f, 1f)
        view.setRefractionHeight(Glass.dp(context, 14).toFloat())
        view.setRefractionOffset(Glass.dp(context, 60 + (boost * 16).toInt()).toFloat())
        view.setDispersion(0.44f + boost * 0.12f)
    }

    /** 提高折射层的占比，避免背景原图把折射稀释；着色仍保持清透。 */
    fun rethemeDockDroplet(view: LiquidGlassView, nightFraction: Float) {
        view.setTintAlpha(0.035f + 0.025f * nightFraction)
        view.setSurfaceAlpha(0.78f + 0.06f * nightFraction)
    }

    fun rethemeDockButton(view: LiquidGlassView, backgroundColor: Int,
        fraction: Float, startNight: Boolean, endNight: Boolean) {
        val night = (if (startNight) 1f - fraction else 0f) + (if (endNight) fraction else 0f)
        view.setTintColorRed(0.82f - 0.20f * night)
        view.setTintColorGreen(0.86f - 0.19f * night)
        view.setTintColorBlue(0.92f - 0.16f * night)
        view.setTintAlpha(0.035f + 0.065f * night)
        view.setSurfaceAlpha(0.86f)
        view.setSampleBackgroundColor(backgroundColor)
    }

    /** 按速度增强折射，不绘制额外边框。 */
    fun applyInteractiveMotion(view: LiquidGlassView, tier: Tier, context: Context, speedDpPerSecond: Float) {
        val budget = Budget.level(context)
        if (budget == 2) return
        val boost = (speedDpPerSecond / 2600f).coerceIn(0f, 1f)
        val baseOffset = if (tier == Tier.BASE) 38 else 34
        runCatching {
            view.setRefractionOffset(Glass.dp(context, baseOffset + 4 + (boost * 16).toInt()).toFloat())
            view.setDispersion(if (budget == 0) (0.34f + boost * 0.16f) else 0.22f)
        }
    }

    /** 同一浮动平面内的位移和形变，可交给多层组件共同应用。 */
    data class PullFrame(
        val offsetX: Float = 0f,
        val offsetY: Float = 0f,
        val scaleX: Float = 1f,
        val scaleY: Float = 1f
    )

    /** 锚点保持布局稳定；浮动控件可选择沿手指方向轻微拖拽。 */
    class AnchoredPull(
        private val view: View,
        private val maxStretch: Float = 0.22f,
        private val pressSwell: Float = 0.07f,
        damping: Float = 0.42f,
        private val kickVelocity: Float = 0f,
        private val maxDragDp: Float = 0f,
        private val onFrame: ((PullFrame) -> Unit)? = null
    ) {
        private val density = view.resources.displayMetrics.density
        private var x = 0f
        private var y = 0f
        private var swell = 0f
        private var travel = 0f
        private val deformation = Matrix()
        private val matrixValues = FloatArray(9)
        private val xSpring = makeSpring(damping) { x = it }
        private val ySpring = makeSpring(damping) { y = it }
        private val swellSpring = makeSpring((damping + 0.10f).coerceAtMost(1f)) { swell = it }

        private fun makeSpring(damping: Float, set: (Float) -> Unit): SpringAnimation =
            SpringAnimation(FloatValueHolder(0f)).apply {
                spring = SpringForce(0f).apply {
                    stiffness = 220f
                    dampingRatio = damping.coerceIn(0.15f, 1f)
                }
                setMinimumVisibleChange(0.001f)
                addUpdateListener { _, value, _ ->
                    set(value)
                    render()
                }
            }

        fun press() {
            xSpring.animateToFinalPosition(0f)
            ySpring.animateToFinalPosition(0f)
            swellSpring.animateToFinalPosition(pressSwell.coerceIn(0f, 0.22f))
        }

        fun pull(dxPx: Float, dyPx: Float) {
            // 径向阻尼，限制斜向拉伸。
            val distance = hypot(dxPx, dyPx)
            val resistance = if (distance > 0f) tanh(distance / (64f * density)) / distance else 0f
            xSpring.animateToFinalPosition(dxPx * resistance)
            ySpring.animateToFinalPosition(dyPx * resistance)
        }

        fun release() {
            xSpring.animateToFinalPosition(0f)
            ySpring.animateToFinalPosition(0f)
            if (kickVelocity != 0f) {
                swellSpring.cancel()
                swellSpring.setStartValue(swell)
                swellSpring.setStartVelocity(-abs(kickVelocity).coerceAtMost(2f))
            }
            swellSpring.animateToFinalPosition(0f)
        }

        /** 设置底栏移动速度。 */
        fun setTravelVelocity(velocityPxPerSecond: Float) {
            travel = (velocityPxPerSecond / density / 3000f).coerceIn(-1f, 1f) * 0.16f
            render()
        }

        fun reset() {
            listOf(xSpring, ySpring, swellSpring).forEach { it.cancel(); it.setStartValue(0f) }
            x = 0f; y = 0f; swell = 0f; travel = 0f
            render()
        }

        private fun render() {
            val magnitude = hypot(x, y)
            if (maxDragDp > 0f) {
                // 光学表面和内容整体跟手，不引入剪切或透视，避免两端翘动。
                val bounded = magnitude.coerceAtMost(1.1f)
                val nx = if (magnitude > 0.001f) x / magnitude else 0f
                val ny = if (magnitude > 0.001f) y / magnitude else 0f
                val stretch = bounded * maxStretch
                val base = 1f + swell.coerceIn(-0.06f, 0.14f) - stretch * 0.28f
                val frame = PullFrame(
                    nx * bounded * maxDragDp * density,
                    ny * bounded * maxDragDp * density,
                    base + stretch * nx * nx + abs(travel) * 0.25f,
                    base + stretch * ny * ny - abs(travel) * 0.08f
                )
                if (onFrame != null) onFrame.invoke(frame) else {
                    view.translationX = frame.offsetX
                    view.translationY = frame.offsetY
                    view.scaleX = frame.scaleX
                    view.scaleY = frame.scaleY
                }
                return
            }
            val amount = magnitude.coerceAtMost(1.15f) * maxStretch
            val nx = if (magnitude > 0.001f) x / magnitude else 0f
            val ny = if (magnitude > 0.001f) y / magnitude else 0f
            val base = 1f + swell.coerceIn(-0.12f, 0.25f) - amount * 0.32f
            val xx = base + amount * 1.32f * nx * nx + abs(travel)
            val yy = base + amount * 1.32f * ny * ny - abs(travel) * 0.32f
            val xy = amount * 1.32f * nx * ny
            val halfWidth = view.width / 2f
            val halfHeight = view.height / 2f
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                // 矩阵变形与位移分离，避免拉伸放大移动距离。
                val cx = halfWidth + view.translationX
                val cy = halfHeight + view.translationY
                val px = -(x * 0.025f + travel * 0.12f) / halfWidth.coerceAtLeast(1f)
                val py = -y * 0.025f / halfHeight.coerceAtLeast(1f)
                matrixValues[0] = xx + cx * px
                matrixValues[1] = xy + cx * py
                matrixValues[2] = cx - matrixValues[0] * cx - matrixValues[1] * cy
                matrixValues[3] = xy + cy * px
                matrixValues[4] = yy + cy * py
                matrixValues[5] = cy - matrixValues[3] * cx - matrixValues[4] * cy
                matrixValues[6] = px
                matrixValues[7] = py
                matrixValues[8] = 1f - px * cx - py * cy
                deformation.setValues(matrixValues)
                view.setAnimationMatrix(if (deformation.isIdentity) null else deformation)
            } else {
                view.pivotX = halfWidth
                view.pivotY = halfHeight
                view.scaleX = xx
                view.scaleY = yy
                view.rotationX = -y * 6f
                view.rotationY = x * 6f
            }
        }
    }

    private fun isNight(context: Context): Boolean =
        (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
}
