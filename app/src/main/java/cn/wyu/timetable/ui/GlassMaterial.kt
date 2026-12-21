package cn.wyu.timetable.ui

import android.content.Context
import android.animation.ValueAnimator
import android.content.res.Configuration
import android.graphics.RectF
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.R
import cn.wyu.timetable.data.PrefsRepository
import androidx.dynamicanimation.animation.FloatValueHolder
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce
import com.qmdeve.liquidglass.widget.LiquidGlassView
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sign
import kotlin.math.sqrt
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

        private fun isPowerSave(context: Context): Boolean =
            context.getSystemService(PowerManager::class.java).isPowerSaveMode
    }

    fun apply(view: LiquidGlassView, tier: Tier, context: Context, cornerDp: Int? = null) {
        val budget = Budget.level(context)
        val night = isNight(context)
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

    /** 弹窗使用更强的半透明材质。 */
    fun applyDialog(view: LiquidGlassView, context: Context, cornerDp: Int = 28) {
        apply(view, Tier.OVERLAY, context, cornerDp)
        val budget = Budget.level(context)
        view.setBlurRadius(if (budget == 0) 20f else 12f)
        view.setRefractionHeight(Glass.dp(context, 22).toFloat())
        view.setRefractionOffset(Glass.dp(context, 38).toFloat())
        view.setSurfaceAlpha(if (isNight(context)) 0.82f else 0.84f)
        view.setTintAlpha(if (isNight(context)) 0.22f else 0.16f)
        view.setTouchEffectEnabled(false)
    }

    /** 底栏、液滴和按钮使用清晰折射。 */
    fun applyInteractive(view: LiquidGlassView, tier: Tier, context: Context, cornerDp: Int) {
        apply(view, tier, context, cornerDp)
        val budget = Budget.level(context)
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
        applyInteractiveMotion(view, tier, context, 0f)
    }

    /** 与 Dock 共用颜色和透明度，按钮采样空白处使用主题底色。 */
    fun applyDockButton(view: LiquidGlassView, context: Context, cornerDp: Int = 30) {
        applyInteractive(view, Tier.BASE, context, cornerDp)
        view.setBlurRadius(0f)
        view.background = null
        view.elevation = 0f
        updateControlContrast(view, controlNightFraction(context))
        view.setSampleBackgroundColor(context.getColor(cn.wyu.timetable.R.color.app_bg))
    }

    /** 滑条和开关的清晰液滴，在精确数值上提供柔韧的触摸反馈。 */
    fun applyControlDroplet(view: LiquidGlassView, context: Context, heightDp: Int) {
        applyInteractive(view, Tier.ACCENT, context, cornerDp = heightDp / 2)
        view.setBlurRadius(0f)
        view.setRefractionHeight(Glass.dp(context, (heightDp / 3).coerceAtLeast(3)).toFloat())
        view.setRefractionOffset(Glass.dp(context, 4).toFloat())
        view.setDispersion(0.30f)
        updateControlContrast(view, controlNightFraction(context))
    }

    /** 只更新边缘轮廓，透明度、折射、色散和模糊全部由现有材质管理。 */
    internal fun updateControlContrast(view: View, nightFraction: Float) {
        val reflection = view.foreground as? LensReflection ?: controlReflection(view, nightFraction)
            .also { view.foreground = it }
        reflection.setNightFraction(nightFraction)
    }

    internal fun controlReflection(view: View, night: Float = controlNightFraction(view.context),
        singleRim: Boolean = false): LensReflection {
        val radius = (view as? LiquidGlassView)?.let { surface -> { surface.cornerRadius } }
        return LensReflection(view.resources.displayMetrics.density, night, singleRim, radius)
    }

    // 应用主题可独立于系统主题，轮廓和字色以用户的选择为准。
    internal fun controlNightFraction(context: Context): Float = when {
        AppCore.initialized && AppCore.prefs.themeMode == PrefsRepository.THEME_LIGHT -> 0f
        AppCore.initialized && AppCore.prefs.themeMode == PrefsRepository.THEME_DARK -> 1f
        else -> if (isNight(context)) 1f else 0f
    }

    internal fun floatingLabelColor(context: Context,
        nightFraction: Float = controlNightFraction(context)): Int = ThemePalette.blend(
        context.getColor(R.color.floating_control_foreground),
        context.getColor(R.color.floating_control_foreground_dark), nightFraction)

    /** 下载浮窗沿用 Dock 液滴的折射和色散，仅增加轻微模糊。 */
    fun applyUpdateProgress(view: LiquidGlassView, context: Context) {
        applyInteractive(view, Tier.ACCENT, context, cornerDp = 24)
        applyDockDropletRefraction(view, context)
        view.setBlurRadius(1.6f)
        view.background = null
        view.foreground = controlReflection(view)
        view.setSampleBackgroundColor(context.getColor(cn.wyu.timetable.R.color.app_bg))
    }

    /** Dock 液滴与进度浮窗共用更宽的折射边，拖动时在该强度上继续增强。 */
    fun applyDockDropletRefraction(view: LiquidGlassView, context: Context, speedDpPerSecond: Float = 0f) {
        val boost = (speedDpPerSecond / 2600f).coerceIn(0f, 1f)
        view.setRefractionHeight(Glass.dp(context, 14).toFloat())
        view.setRefractionOffset(Glass.dp(context, 60) + boost * Glass.dp(context, 20))
        view.setDispersion(0.44f + boost * 0.16f)
    }

    /** 提高折射层的占比，避免背景原图把折射稀释；着色仍保持清透。 */
    fun rethemeDockDroplet(view: LiquidGlassView, nightFraction: Float) {
        val daylight = 1f - nightFraction
        view.setTintColorRed(1f - 0.29f * daylight)
        view.setTintColorGreen(1f - 0.18f * daylight)
        view.setTintColorBlue(1f - 0.10f * daylight)
        view.setTintAlpha(0.11f - 0.05f * nightFraction)
        view.setSurfaceAlpha(0.78f + 0.06f * nightFraction)
        (view.foreground as? LensReflection)?.setNightFraction(nightFraction)
    }

    fun rethemeDockButton(view: LiquidGlassView, backgroundColor: Int,
        fraction: Float, startNight: Boolean, endNight: Boolean) {
        val night = (if (startNight) 1f - fraction else 0f) + (if (endNight) fraction else 0f)
        rethemeDockButton(view, backgroundColor, night)
    }

    internal fun rethemeDockButton(view: LiquidGlassView, backgroundColor: Int,
        night: Float, emphasized: Boolean = false) {
        rethemeControlSurface(view, backgroundColor, night, emphasized)
        updateControlContrast(view, night)
    }

    private fun rethemeControlSurface(view: LiquidGlassView, backgroundColor: Int,
        night: Float, emphasized: Boolean) {
        val daylightEmphasis = if (emphasized) 1f - night else 0f
        view.setTintColorRed(0.82f - 0.20f * night - 0.22f * daylightEmphasis)
        view.setTintColorGreen(0.86f - 0.19f * night - 0.12f * daylightEmphasis)
        view.setTintColorBlue(0.92f - 0.16f * night - 0.055f * daylightEmphasis)
        view.setTintAlpha(0.035f + 0.065f * night + 0.14f * daylightEmphasis)
        view.setSurfaceAlpha(0.86f)
        view.setSampleBackgroundColor(backgroundColor)
    }

    /** 按速度增强折射，不绘制额外边框。 */
    fun applyInteractiveMotion(view: LiquidGlassView, tier: Tier, context: Context, speedDpPerSecond: Float) {
        val budget = Budget.level(context)
        if (budget == 2) return
        val boost = (speedDpPerSecond / 2600f).coerceIn(0f, 1f)
        val baseOffset = if (tier == Tier.BASE) 38 else 34
        view.setRefractionOffset(Glass.dp(context, baseOffset + 4) + boost * Glass.dp(context, 16))
        view.setDispersion(if (budget == 0) (0.34f + boost * 0.16f) else 0.22f)
    }

    /** 同一浮动平面内的位移和形变，可交给多层组件共同应用。 */
    data class PullFrame(
        val offsetX: Float = 0f,
        val offsetY: Float = 0f,
        val scaleX: Float = 1f,
        val scaleY: Float = 1f
    )

    /** 光学响应保留少量惯性，跟随速度变化并平滑消退，避免松手时折射突然切回。 */
    internal class MotionEnergy(private val onSpeed: (Float) -> Unit) {
        private var lastX = 0f
        private var lastY = 0f
        private var lastAt = 0L
        private var motionAt = 0L
        private val spring = SpringAnimation(FloatValueHolder(0f)).apply {
            this.spring = SpringForce(0f).apply { stiffness = 260f; dampingRatio = .90f }
            setMinimumVisibleChange(8f)
            addUpdateListener { _, speed, _ -> onSpeed(speed.coerceIn(0f, 3200f)) }
        }

        fun beginTouch(event: android.view.MotionEvent) {
            lastX = event.rawX
            lastY = event.rawY
            lastAt = event.eventTime
            motionAt = 0L
        }

        fun trackTouch(event: android.view.MotionEvent, density: Float) {
            if (event.eventTime - motionAt >= 48L) {
                val elapsed = (event.eventTime - lastAt).coerceAtLeast(1L)
                setSpeed(hypot(event.rawX - lastX, event.rawY - lastY) * 1000f / elapsed / density)
                motionAt = event.eventTime
            }
            lastX = event.rawX
            lastY = event.rawY
            lastAt = event.eventTime
        }

        fun setSpeed(speed: Float) {
            if (!ValueAnimator.areAnimatorsEnabled()) { reset(); return }
            spring.spring?.apply {
                stiffness = if (speed > 0f) 480f else 260f
                dampingRatio = if (speed > 0f) .80f else .90f
            }
            spring.animateToFinalPosition(speed.coerceIn(0f, 3200f))
        }

        fun release() = setSpeed(0f)

        fun reset() {
            spring.cancel()
            spring.setStartValue(0f)
            spring.setStartVelocity(0f)
            onSpeed(0f)
        }
    }

    /** Dock 与下载浮窗共用整体跟手的阻尼、幅度和回弹。 */
    fun dockPull(view: View, reflectionView: View = view, raiseThrough: View? = null,
        onFrame: ((PullFrame) -> Unit)? = null) = AnchoredPull(
        view, maxStretch = 0.045f, pressSwell = 0.030f, damping = 0.49f,
        maxDragDp = 12f, maxHorizontalDragDp = 10f, reflectionView = reflectionView,
        raiseThrough = raiseThrough, onFrame = onFrame
    )

    /** 贴近屏幕边缘的浮动按钮有更长的纵向行程，横向受窄窗口的留边约束。 */
    fun dockActionPull(view: View, raiseThrough: View = view) = AnchoredPull(
        view, maxStretch = .06f, pressSwell = .085f, damping = .58f,
        maxDragDp = 14f, maxHorizontalDragDp = 6f, windowDrag = true, raiseThrough = raiseThrough
    )

    /** 锚点保持布局稳定；浮动控件可选择沿手指方向轻微拖拽。 */
    class AnchoredPull(
        private val view: View,
        private val maxStretch: Float = 0.045f,
        private val pressSwell: Float = 0.045f,
        damping: Float = 0.49f,
        private val maxDragDp: Float = 9f,
        private val maxHorizontalDragDp: Float = maxDragDp,
        private val reflectionView: View = view,
        internal val windowDrag: Boolean = false,
        private val raiseThrough: View? = null,
        private val onFrame: ((PullFrame) -> Unit)? = null
    ) {
        private val density = view.resources.displayMetrics.density
        private val resistanceLength = (35f + 2.5f * maxDragDp) * density
        private val restDamping = damping.coerceIn(.15f, 1f)
        private var x = 0f
        private var y = 0f
        private var swell = 0f
        private var travel = 0f
        private var tracking = false
        private var inputAt = 0L
        private var pickupX = 0f
        private var pickupY = 0f
        private var pullAxisX = 0f
        private var pullAxisY = 0f
        private var fingerX = 0f
        private var fingerY = 0f
        private var velocityX = 0f
        private var velocityY = 0f
        private val windowSpace = if (windowDrag) RectF() else null
        private val screenPosition = IntArray(2)
        private val restingDepth = linkedMapOf<View, Float>()
        private val xSpring = makeSpring(damping, .006f) { x = it }
        private val ySpring = makeSpring(damping, .006f) { y = it }
        private val swellSpring = makeSpring((damping + 0.10f).coerceAtMost(1f)) { swell = it }
        private val widthStretch = if (windowDrag) AxisStretch() else null
        private val heightStretch = if (windowDrag) AxisStretch() else null

        private inner class AxisStretch {
            var amount = 0f
                private set
            val isReturning get() = returnSpring.isRunning
            private var pickup = 0f
            private var direction = 0f
            private val returnSpring = makeSpring(.42f) { amount = it }.apply {
                spring?.stiffness = 240f
            }

            fun press() {
                returnSpring.cancel()
                pickup = amount
            }

            fun pull(target: Float, remaining: Float, fingerOffset: Float) {
                amount = target + pickup * remaining
                direction = sign(fingerOffset)
            }

            fun release(velocity: Float) {
                val stretchVelocity = (velocity * direction * .15f).coerceIn(-2.1f, 2.1f)
                returnSpring.setStartValue(amount).setStartVelocity(stretchVelocity)
                returnSpring.animateToFinalPosition(0f)
            }

            fun reset() {
                returnSpring.cancel()
                amount = 0f
                pickup = 0f
                direction = 0f
            }
        }

        private fun makeSpring(damping: Float, minimumChange: Float = .001f, set: (Float) -> Unit): SpringAnimation =
            SpringAnimation(FloatValueHolder(0f)).apply {
                spring = SpringForce(0f).apply {
                    stiffness = 220f
                    dampingRatio = damping.coerceIn(0.15f, 1f)
                }
                setMinimumVisibleChange(minimumChange)
                addUpdateListener { _, value, _ ->
                    set(value)
                    render()
                }
                addEndListener { _, cancelled, _, _ ->
                    if (!cancelled && !tracking && !xSpring.isRunning && !ySpring.isRunning && !swellSpring.isRunning &&
                        widthStretch?.isReturning != true && heightStretch?.isReturning != true) restoreDepth()
                }
            }

        private fun raiseDepth() {
            val boundary = raiseThrough ?: return
            if (restingDepth.isNotEmpty()) return
            // 每层只在自己的兄弟视图之上绘制，止于所属卡片或浮动操作区。
            var layer = view
            while (true) {
                val parent = layer.parent as? ViewGroup ?: break
                var foreground = layer.z
                for (index in 0 until parent.childCount) foreground = maxOf(foreground, parent.getChildAt(index).z)
                restingDepth[layer] = layer.translationZ
                layer.z = foreground + 1f
                if (layer === boundary) break
                layer = parent
            }
        }

        private fun restoreDepth() {
            restingDepth.forEach { (layer, depth) -> layer.translationZ = depth }
            restingDepth.clear()
        }

        private fun positionResponse(stiffness: Float, damping: Float) {
            xSpring.spring?.apply { this.stiffness = stiffness; dampingRatio = damping }
            ySpring.spring?.apply { this.stiffness = stiffness; dampingRatio = damping }
        }

        fun press(eventTime: Long = SystemClock.uptimeMillis()) {
            if (!ValueAnimator.areAnimatorsEnabled()) { reset(); return }
            xSpring.cancel(); ySpring.cancel()
            pickupX = x
            pickupY = y
            widthStretch?.press()
            heightStretch?.press()
            measureWindowSpace()
            tracking = true
            raiseDepth()
            inputAt = eventTime
            fingerX = 0f; fingerY = 0f
            velocityX = 0f; velocityY = 0f
            swellSpring.spring?.apply { stiffness = 600f; dampingRatio = .78f }
            swellSpring.animateToFinalPosition(pressSwell.coerceIn(0f, 0.22f))
        }

        fun pull(dxPx: Float, dyPx: Float, eventTime: Long = SystemClock.uptimeMillis()) {
            pull(dxPx, dyPx, eventTime, windowProgress = 0f)
        }

        private fun pull(dxPx: Float, dyPx: Float, eventTime: Long, windowProgress: Float,
                         targetWidthStretch: Float = 0f, targetHeightStretch: Float = 0f,
                         fingerDx: Float = dxPx) {
            if (!ValueAnimator.areAnimatorsEnabled()) { reset(); return }
            // 输入直接作用于受力位置，不再让第二层弹簧追赶手指。
            val distance = hypot(dxPx, dyPx)
            val engagement = if (windowDrag) {
                // 短拖仍灵敏，给后续跨窗口的移动留出一部分位移。
                .78f * tanh(distance / (resistanceLength * .62f)) + .22f * windowProgress
            } else tanh(distance / resistanceLength)
            val resistance = if (distance > 0f) engagement / distance else 0f
            // 回弹途中重新抓住时从当前形变起步，随新的拖动距离交接。
            val remaining = 1f - engagement
            val nextX = dxPx * resistance + pickupX * remaining
            val nextY = dyPx * resistance + pickupY * remaining
            val displacement = hypot(nextX, nextY)
            val pickupDisplacement = hypot(pickupX, pickupY)
            widthStretch?.pull(targetWidthStretch, remaining, fingerDx)
            heightStretch?.pull(targetHeightStretch, remaining, dyPx)
            val elapsed = eventTime - inputAt
            if (elapsed > 0L) {
                val sample = 1000f / elapsed.coerceAtLeast(8L)
                // 长拖时控件位移受限，圆形按钮仍从手指本身取得松手速度。
                val speedLimit = if (windowDrag) 26f else 12f
                val deltaX = if (windowDrag) (fingerDx - fingerX) / (108f * density) else nextX - x
                val deltaY = if (windowDrag) (dyPx - fingerY) / (108f * density) else nextY - y
                velocityX = (.35f * velocityX + .65f * deltaX * sample).coerceIn(-speedLimit, speedLimit)
                velocityY = (.35f * velocityY + .65f * deltaY * sample).coerceIn(-speedLimit, speedLimit)
                fingerX = fingerDx; fingerY = dyPx
                inputAt = eventTime
            }
            // 重新抓住压缩中的玻璃时，先沿用受力轴，直到新手势接管形变。
            if (!windowDrag && displacement > .001f && (engagement > .24f || pickupDisplacement < .001f)) {
                pullAxisX = nextX / displacement
                pullAxisY = nextY / displacement
            }
            x = nextX; y = nextY
            render()
        }

        fun release(eventTime: Long = SystemClock.uptimeMillis(), cancelled: Boolean = false,
                    horizontalMomentum: Float = 1f) {
            if (!ValueAnimator.areAnimatorsEnabled()) { reset(); return }
            if (windowDrag) positionResponse(195f, .37f)
            else positionResponse(265f, (restDamping - .07f).coerceAtLeast(.15f))
            swellSpring.spring?.apply { stiffness = 380f; dampingRatio = .86f }
            if (tracking) {
                val retentionMs = if (windowDrag) 115f else 80f
                val momentum = if (cancelled) 0f else 1f - ((eventTime - inputAt) / retentionMs).coerceIn(0f, 1f)
                val releaseX = velocityX * momentum * horizontalMomentum
                val releaseY = velocityY * momentum
                xSpring.setStartValue(x).setStartVelocity(releaseX)
                ySpring.setStartValue(y).setStartVelocity(releaseY)
                widthStretch?.release(releaseX)
                heightStretch?.release(releaseY)
                tracking = false
            }
            xSpring.animateToFinalPosition(0f)
            ySpring.animateToFinalPosition(0f)
            swellSpring.animateToFinalPosition(0f)
        }

        fun pullFromAnchor(dxPx: Float, dyPx: Float, grabX: Float, width: Int,
                           eventTime: Long = SystemClock.uptimeMillis()) {
            val engagement = tanh(hypot(dxPx, dyPx) / resistanceLength)
            val anchorPull = (grabX - width / 2f) * 0.18f * engagement
            val offsetX = dxPx * 0.62f + anchorPull
            if (!windowDrag) {
                pull(offsetX, dyPx, eventTime)
                return
            }
            val window = view.rootView
            val horizontal = (abs(dxPx) / window.width).coerceAtMost(1f)
            val vertical = (abs(dyPx) / window.height).coerceAtMost(1f)
            // 两轴各自跟随手指位移，等高横移只改变宽度。
            val shortSide = minOf(window.width, window.height).toFloat()
            pull(offsetX, dyPx, eventTime, maxOf(horizontal, vertical),
                axisStretch(dxPx, horizontal, window.width / shortSide),
                axisStretch(dyPx, vertical, window.height / shortSide), fingerDx = dxPx)
        }

        private fun axisStretch(distancePx: Float, windowProgress: Float, aspect: Float): Float {
            // 短拖按实际距离起拉，长拖在靠近窗口边缘时仍有形变空间。
            val earlyProgress = 1f - (1f - windowProgress).pow(aspect)
            val progress = .90f * earlyProgress + .10f * windowProgress
            val engagement = .78f * tanh(abs(distancePx) / (resistanceLength * .62f)) + .22f * progress
            val extension = ((progress - .10f) / .90f).coerceAtLeast(0f)
            return engagement * (maxStretch + .27f * extension)
        }

        /** 位移弹簧同帧驱动液滴轮廓。 */
        fun setTravelDeformation(velocityPxPerSecond: Float, compression: Float = 0f) {
            if (!ValueAnimator.areAnimatorsEnabled()) { reset(); return }
            val speed = (abs(velocityPxPerSecond) / density / 2300f).coerceAtMost(1f)
            travel = speed * .15f * (1f - compression) - compression * .16f
            render()
        }

        fun reset() {
            listOf(xSpring, ySpring, swellSpring).forEach {
                it.cancel(); it.setStartValue(0f); it.setStartVelocity(0f)
            }
            x = 0f; y = 0f; swell = 0f; travel = 0f
            pickupX = 0f; pickupY = 0f
            widthStretch?.reset()
            heightStretch?.reset()
            pullAxisX = 0f; pullAxisY = 0f
            tracking = false
            fingerX = 0f; fingerY = 0f
            velocityX = 0f; velocityY = 0f
            windowSpace?.setEmpty()
            render()
            restoreDepth()
        }

        private fun measureWindowSpace() {
            val space = windowSpace ?: return
            val window = view.rootView
            if (window === view) { space.setEmpty(); return }
            window.getLocationOnScreen(screenPosition)
            space.set(screenPosition[0].toFloat(), screenPosition[1].toFloat(),
                (screenPosition[0] + window.width).toFloat(), (screenPosition[1] + window.height).toFloat())
            view.getLocationOnScreen(screenPosition)
            val centerX = screenPosition[0] + view.width / 2f + view.pivotX * (view.scaleX - 1f) - view.translationX
            val centerY = screenPosition[1] + view.height / 2f + view.pivotY * (view.scaleY - 1f) - view.translationY
            space.offset(-centerX, -centerY)
        }

        private fun render() {
            val magnitude = hypot(x, y)
            // 所有控件保持在同一平面，不使用剪切、透视或两端翘动。
            // 快甩松手后，超过拖拽行程的部分仍连续衰减，避免撞上硬限位。
            val bounded = if (magnitude <= 1f) magnitude else 1f + .22f * tanh((magnitude - 1f) / .22f)
            val nx = if (magnitude > 0.001f) x / magnitude else 0f
            val ny = if (magnitude > 0.001f) y / magnitude else 0f
            // 过中点后，位移在原受力轴上的投影为负，玻璃由拉长变为横向鼓起。
            val strain = ((nx * pullAxisX + ny * pullAxisY) * bounded).coerceAtLeast(-.36f)
            val stretch = (if (strain < 0f) strain * 2f else strain) * maxStretch
            val base = 1f + swell.coerceIn(-0.06f, 0.14f)
            val alongX = 1f + stretch * 2f * pullAxisX * pullAxisX + travel
            val alongY = 1f + stretch * 2f * pullAxisY * pullAxisY
            val conserveArea = 1f / sqrt(alongX * alongY)
            val widthScale = widthStretch?.let { 1f + it.amount } ?: (alongX * conserveArea)
            val heightScale = heightStretch?.let { 1f + it.amount } ?: (alongY * conserveArea)
            val scaleX = base * widthScale
            val scaleY = base * heightScale
            var offsetX = nx * bounded * maxHorizontalDragDp * density
            var offsetY = ny * bounded * maxDragDp * density
            windowSpace?.takeUnless { it.isEmpty }?.let { space ->
                // 靠近窗口边沿时给完整轮廓留出空间，拉伸仍随手指变化。
                val halfWidth = minOf(view.width * scaleX / 2f + 1f, space.width() / 2f)
                val halfHeight = minOf(view.height * scaleY / 2f + 1f, space.height() / 2f)
                offsetX = offsetX.coerceIn(space.left + halfWidth, space.right - halfWidth)
                offsetY = offsetY.coerceIn(space.top + halfHeight, space.bottom - halfHeight)
            }
            val frame = PullFrame(offsetX, offsetY, scaleX, scaleY)
            val deformation = maxOf(abs(stretch), abs(widthStretch?.amount ?: 0f), abs(heightStretch?.amount ?: 0f))
            (reflectionView.foreground as? LensReflection)?.setInteraction(
                nx * bounded, ny * bounded, deformation + abs(swell) + abs(travel))
            if (onFrame != null) onFrame.invoke(frame) else {
                view.translationX = frame.offsetX
                view.translationY = frame.offsetY
                view.scaleX = frame.scaleX
                view.scaleY = frame.scaleY
            }
        }
    }

    private fun isNight(context: Context): Boolean =
        (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
}
