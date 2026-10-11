package cn.wyu.timetable.ui

import android.content.Context
import android.graphics.Typeface
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.dynamicanimation.animation.FloatPropertyCompat
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce
import cn.wyu.timetable.R
import com.qmdeve.liquidglass.widget.LiquidGlassView

/** 居中的三页玻璃底栏。 */
class BottomPillBar(context: Context) : LiquidGlassView(context) {

    enum class Tab { TIMETABLE, AGENDA, SETTINGS }

    var onTab: ((Tab) -> Unit)? = null

    /** 第三层：底栏文字。 */
    private val row = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        // 文字只负责显示，触摸由底栏处理。
        isClickable = false
        isFocusable = false
    }
    private val tabs = LinkedHashMap<Tab, TextView>()
    private val themePalette = ThemePalette(context)

    /** 第二层：选中液滴。 */
    val capsule = LiquidGlassView(context)

    private var contentTarget: ViewGroup? = null
    private var lastMotionAt = 0L
    private var selectedIndex = 0
    private var pressing = false
    private var pressedAt = 0L
    private val releaseCapsule = Runnable { if (!pressing) capsulePull.release() }
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var downRawX = 0f
    private var downRawY = 0f
    private var lastRawX = 0f
    private var lastRawY = 0f
    private var lastEventAt = 0L
    private var downTab = 0
    private var grabOffset = 0f
    private var downTouchX = 0f
    private var dragStartX = 0f
    private var downDockX = 0f
    private var dragged = false
    private var hapticTab = 0
    private var anchorReady = false
    /** 液滴在底栏内的移动位置。 */
    private var capsuleX = 0f
    /** 液滴移动弹簧。 */
    private var springX: SpringAnimation? = null
    /** 底栏固定中心的拉伸效果。 */
    private val dockPull = GlassMaterial.AnchoredPull(this, maxStretch = 0.16f, damping = 0.34f)
    /** 液滴自身的拉伸效果。 */
    private val capsulePull = GlassMaterial.AnchoredPull(
        capsule, maxStretch = 0.44f, pressSwell = 0.24f, damping = 0.22f, kickVelocity = 0.90f
    )

    /** 固定标签宽度。 */
    private val tabWidth = Glass.dp(context, TAB_WIDTH_DP)

    /** 液滴高度高于底栏并溢出。 */
    private val capsuleHeight = Glass.dp(context, CAPSULE_HEIGHT_DP)

    init {
        // 底栏使用基础玻璃材质。
        GlassMaterial.applyInteractive(this, GlassMaterial.Tier.BASE, context, cornerDp = DOCK_RADIUS_DP)
        runCatching {
            setElasticEnabled(false)
            // 触摸反馈由液滴处理。
            setTouchEffectEnabled(false)
        }
        // 添加方向高光和阴影。
        liftAsGlass(DOCK_RADIUS_DP.toFloat(), DOCK_ELEVATION_DP, resources.displayMetrics.density)
        initCapsule()
        Tab.values().forEach { tab ->
            val label = TextView(context).apply {
                text = when (tab) { Tab.TIMETABLE -> "课表"; Tab.AGENDA -> "日程"; Tab.SETTINGS -> "设置" }
                textSize = 15f
                setAutoSizeTextTypeUniformWithConfiguration(10, 15, 1, TextView.AUTO_SIZE_TEXT_TYPE_UNIFORM)
                gravity = Gravity.CENTER
                isClickable = false
            }
            tabs[tab] = label
            row.addView(label, LinearLayout.LayoutParams(
                tabWidth, LinearLayout.LayoutParams.MATCH_PARENT))
        }
        select(Tab.TIMETABLE)
    }

    /** 按玻璃、液滴、文字顺序添加覆盖层。 */
    fun attachOverlays(root: ViewGroup, bottomMargin: Int) {
        if (capsule.parent !== root) {
            (capsule.parent as? ViewGroup)?.removeView(capsule)
            // 从父容器起点定位，避免首次布局偏移。
            root.addView(capsule, FrameLayout.LayoutParams(
                Glass.dp(context, 120), capsuleHeight).apply {
                gravity = Gravity.BOTTOM or Gravity.START
                this.bottomMargin = bottomMargin
            })
        }
        // 提高覆盖层层级，避免被底栏遮挡。
        capsule.elevation = resources.displayMetrics.density * (DOCK_ELEVATION_DP + 2)
        if (row.parent !== root) {
            (row.parent as? ViewGroup)?.removeView(row)
            root.addView(row, FrameLayout.LayoutParams(
                tabWidth * Tab.values().size, Glass.dp(context, DOCK_HEIGHT_DP)).apply {
                gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                this.bottomMargin = bottomMargin
            })
            // 文字层级高于液滴。
            row.elevation = resources.displayMetrics.density * (DOCK_ELEVATION_DP + 4)
        }
        alignOverlays(bottomMargin)
    }

    /** 保持液滴和文字与底栏对齐。 */
    fun alignOverlays(bottomMargin: Int) {
        (capsule.layoutParams as? FrameLayout.LayoutParams)?.let {
            it.bottomMargin = bottomMargin - (capsuleHeight - Glass.dp(context, DOCK_HEIGHT_DP)) / 2
            capsule.layoutParams = it
        }
        (row.layoutParams as? FrameLayout.LayoutParams)?.let {
            it.bottomMargin = bottomMargin
            row.layoutParams = it
        }
    }

    /** 绑定底栏和液滴的采样内容。 */
    fun bindContent(target: ViewGroup, beadSource: ViewGroup = target) {
        // 采样源不能包含自身，避免渲染递归。
        var ancestor: android.view.ViewParent? = parent
        while (ancestor != null) {
            require(ancestor !== target) { "Glass source must exclude the dock and its overlays" }
            ancestor = ancestor.parent
        }
        if (contentTarget === target) return
        contentTarget = target
        bind(target)
        var beadAncestor: android.view.ViewParent? = capsule.parent
        while (beadAncestor != null) {
            require(beadAncestor !== beadSource) { "Bead source must exclude the bead" }
            beadAncestor = beadAncestor.parent
        }
        capsule.bind(beadSource)
    }

    fun select(tab: Tab) {
        selectedIndex = tab.ordinal
        tabs.forEach { (key, view) ->
            val selected = key == tab
            view.setTypeface(null, if (selected) Typeface.BOLD else Typeface.NORMAL)
            view.setTextColor(ContextCompat.getColor(context, if (selected) R.color.accent else R.color.on_surface_muted))
        }
        moveCapsuleTo(selectedIndex, animate = true)
    }

    private fun initCapsule() {
        // 液滴使用强调玻璃材质。
        GlassMaterial.applyInteractive(capsule, GlassMaterial.Tier.ACCENT, context, cornerDp = CAPSULE_HEIGHT_DP / 2)
        applyCapsuleClarity()
        runCatching {
            // 变形由下方弹簧逻辑控制。
            capsule.setElasticEnabled(false)
            capsule.setTouchEffectEnabled(false)
            // 拖动由底栏处理，避免首次移动跳回旧位置。
            capsule.setDraggableEnabled(false)
        }
        // 液滴上下溢出区域也需要转发触摸。
        capsule.isClickable = true
        capsule.isFocusable = false
        capsule.setOnTouchListener { _, event -> handleGesture(event) }
        // 低版本使用纯填充降级效果。
        capsule.background = if (Glass.canGlass()) null else android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.RECTANGLE
            cornerRadius = capsuleHeight / 2f
            setColor(ContextCompat.getColor(context, R.color.glass_indicator))
        }
        // 添加局部边缘高光。
        capsule.foreground = LensReflection(resources.displayMetrics.density)
    }

    /** 根据底栏位置同步液滴。 */
    private fun syncCapsule() {
        // 液滴从父容器起点开始计算位移。
        if (capsule.parent == null || width == 0) return
        capsule.translationX = left + capsuleX
    }

    /** 获取标签中心位置。 */
    private fun tabCenter(index: Int): Float = index * tabWidth + tabWidth / 2f

    /** 标签切换使用独立位置弹簧。 */
    private fun startSpring() {
        springX?.cancel()
        springX = SpringAnimation(this, CAPSULE_X).apply {
            // 弹簧从液滴当前位置开始，并设置明确终点。
            spring = SpringForce(capsuleX).apply {
                // 使用较软阻尼，保留液滴回弹感。
                stiffness = SpringForce.STIFFNESS_LOW * 0.55f
                dampingRatio = 0.42f
            }
            addUpdateListener { _, _, velocity ->
                syncCapsule()
                capsulePull.setTravelVelocity(velocity)
            }
            addEndListener { _, _, _, _ -> capsulePull.setTravelVelocity(0f) }
        }
    }

    private fun releaseDragFeel() {
        dockPull.release()
        capsulePull.release()
        capsule.animate().cancel()
        capsule.animate().scaleX(1f).scaleY(1f).setDuration(360L)
            .setInterpolator(android.view.animation.OvershootInterpolator(1.25f)).start()
        removeCallbacks(releaseCapsule)
        // 快速点击也保留完整回弹动画。
        val remaining = (180L - (android.os.SystemClock.uptimeMillis() - pressedAt)).coerceAtLeast(0L)
        postDelayed(releaseCapsule, remaining)
        GlassMaterial.applyInteractiveMotion(this, GlassMaterial.Tier.BASE, context, 0f)
        GlassMaterial.applyInteractiveMotion(capsule, GlassMaterial.Tier.ACCENT, context, 0f)
    }

    /** 主题或省电状态变化后重新应用材质。 */
    fun refreshMaterials() {
        GlassMaterial.applyInteractive(this, GlassMaterial.Tier.BASE, context, cornerDp = DOCK_RADIUS_DP)
        GlassMaterial.applyInteractive(capsule, GlassMaterial.Tier.ACCENT, context, cornerDp = CAPSULE_HEIGHT_DP / 2)
        applyCapsuleClarity()
        capsule.background = if (Glass.canGlass()) null else android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.RECTANGLE
            cornerRadius = capsuleHeight / 2f
            setColor(ContextCompat.getColor(context, R.color.glass_indicator))
        }
        capsule.foreground = LensReflection(resources.displayMetrics.density)
    }

    /** 主题过渡时保持底栏和液滴位置不变。 */
    fun retheme(fraction: Float, startNight: Boolean, endNight: Boolean) {
        tabs.forEach { (tab, label) ->
            label.setTextColor(themePalette.color(
                if (tab.ordinal == selectedIndex) R.color.accent else R.color.on_surface_muted,
                fraction, startNight, endNight
            ))
        }
        val night = (if (startNight) 1f - fraction else 0f) +
            (if (endNight) fraction else 0f)
        runCatching {
            setTintColorRed(0.82f - 0.20f * night)
            setTintColorGreen(0.86f - 0.19f * night)
            setTintColorBlue(0.92f - 0.16f * night)
            setTintAlpha(0.035f + 0.065f * night)
            capsule.setBlurRadius(0f)
            capsule.setTintAlpha(0.035f + 0.025f * night)
            capsule.setSurfaceAlpha(0.42f + 0.06f * night)
        }
        if (!Glass.canGlass()) {
            (capsule.background as? android.graphics.drawable.GradientDrawable)?.setColor(
                themePalette.color(R.color.glass_indicator, fraction, startNight, endNight))
        }
        invalidate()
        capsule.invalidate()
    }

    /** 选中液滴只保留折射和边缘，不叠加自身背景模糊。 */
    private fun applyCapsuleClarity() {
        runCatching {
            val night = Glass.isNight(context)
            capsule.setBlurRadius(0f)
            capsule.setSurfaceAlpha(if (night) 0.48f else 0.42f)
            capsule.setTintAlpha(if (night) 0.06f else 0.035f)
        }
    }

    /** 内容滚动时降低玻璃强度。 */
    fun setScrolling(scrolling: Boolean) {
        if (GlassMaterial.Budget.level(context) == 2) return
        runCatching { setBlurRadius(if (scrolling || GlassMaterial.Budget.level(context) == 1) 4f else 2.5f) }
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        for (i in 0 until childCount) {
            // 玻璃渲染器填满底栏。
            getChildAt(i).layout(paddingLeft, paddingTop, paddingLeft + width, paddingTop + height)
        }
        updateCapsuleGeometry()
    }

    /** 按标签宽度测量底栏。 */
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val height = MeasureSpec.getSize(heightMeasureSpec)
            .takeIf { MeasureSpec.getMode(heightMeasureSpec) != MeasureSpec.UNSPECIFIED }
            ?: Glass.dp(context, DOCK_HEIGHT_DP)
        val barWidth = tabWidth * Tab.values().size + paddingLeft + paddingRight
        setMeasuredDimension(barWidth, height)
        // 测量内部渲染器，避免玻璃区域为零。
        for (i in 0 until childCount) {
            val child = getChildAt(i)
            if (child.visibility == GONE) continue
            child.measure(
                MeasureSpec.makeMeasureSpec(barWidth, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY)
            )
        }
    }

    /** 液滴宽度和位置跟随标签布局。 */
    private fun updateCapsuleGeometry() {
        if (width <= 0 || height <= 0) return
            // 液滴接近标签宽度，保持大液滴视觉。
        val capsuleWidth = minOf(Glass.dp(context, 78), tabWidth - Glass.dp(context, 6))
            .coerceAtLeast(Glass.dp(context, 44))
        val params = capsule.layoutParams
        if (params != null && params.width != capsuleWidth) {
            params.width = capsuleWidth
            params.height = capsuleHeight
            capsule.layoutParams = params
        }
            // 高度取半，保证两端圆润。
        runCatching { capsule.setCornerRadius(capsuleHeight / 2f) }
            // 渲染器创建和布局不能取消标签弹簧。
        if (!anchorReady) {
            moveCapsuleTo(selectedIndex, animate = false)
            anchorReady = true
        } else if (!pressing && springX?.isRunning != true) {
            moveCapsuleTo(selectedIndex, animate = false)
        }
        syncCapsule()
    }

    private fun capsuleTargetFor(index: Int): Float {
        val capsuleWidth = capsule.layoutParams.width.toFloat()
        return (tabCenter(index) - capsuleWidth / 2f)
            .coerceIn(0f, (width - capsuleWidth).coerceAtLeast(0f))
    }

    private fun moveCapsuleTo(index: Int, animate: Boolean) {
        if (width == 0) return
        val target = capsuleTargetFor(index)
        if (!animate) {
            springX?.cancel()
            springX = null
            capsuleX = target
            syncCapsule()
            return
        }
            // 使用同一弹簧回位，保留轻微晃动。
        if (springX == null) startSpring()
        springX?.animateToFinalPosition(target)
    }

    private fun touchTargetX(touchX: Float): Float {
        val raw = touchX - grabOffset - capsule.width / 2f
        return raw.coerceIn(capsuleTargetFor(0), capsuleTargetFor(Tab.values().lastIndex))
    }

    private fun followFinger(dx: Float) {
        val min = capsuleTargetFor(0)
        val max = capsuleTargetFor(Tab.values().lastIndex)
        val touchX = downTouchX + dx
        val raw = touchX - grabOffset - capsule.width / 2f
        val edge = raw.coerceIn(min, max)
        val limit = Glass.dp(context, 10).toFloat()
        val rubber = kotlin.math.tanh((raw - edge) / (limit * 3f)) * limit
        springX?.animateToFinalPosition(edge + rubber)
    }

    private fun settleTo(index: Int) {
        springX?.spring?.stiffness = 170f
        springX?.spring?.dampingRatio = 0.34f
        select(Tab.values()[index])
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean = handleGesture(event)

    private fun handleGesture(event: MotionEvent): Boolean {
        if (width == 0 || !isEnabled) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
                hapticTab = selectedIndex
                pressing = true
                pressedAt = android.os.SystemClock.uptimeMillis()
                removeCallbacks(releaseCapsule)
                dragged = false
                downRawX = event.rawX
                downRawY = event.rawY
                lastRawX = event.rawX
                lastRawY = event.rawY
                lastEventAt = event.eventTime
                lastMotionAt = 0L
                val location = IntArray(2)
                getLocationOnScreen(location)
                downDockX = location[0].toFloat()
                val touchX = event.rawX - downDockX
                downTouchX = touchX
                downTab = (touchX / tabWidth).toInt().coerceIn(0, Tab.values().lastIndex)
        // 点击液滴时保留抓取偏移，其他位置让液滴中心跟随手指。
                dragStartX = capsuleX
                val beadLeft = capsuleX
                val beadRight = beadLeft + capsule.width
                val insideBead = touchX in beadLeft..beadRight
                grabOffset = if (insideBead) {
                    touchX - (capsuleX + capsule.width / 2f)
                } else 0f
                springX?.cancel()
                startSpring()
                if (!insideBead) {
                    springX?.spring?.stiffness = 420f
                    springX?.spring?.dampingRatio = 0.68f
                    springX?.animateToFinalPosition(touchTargetX(touchX))
                }
                springX?.spring?.stiffness = 420f
                springX?.spring?.dampingRatio = 0.62f
                parent?.requestDisallowInterceptTouchEvent(true)
                dockPull.press()
                capsulePull.press()
            }
            MotionEvent.ACTION_MOVE -> {
                if (!pressing) return true
                val dx = event.rawX - downRawX
                val dy = event.rawY - downRawY
                if (kotlin.math.hypot(dx, dy) > touchSlop) dragged = true
        // 底栏固定，液滴在内部移动；使用屏幕坐标避免缩放反馈。
                if (dragged) {
                    followFinger(dx)
                    val index = ((downTouchX + dx) / tabWidth).toInt().coerceIn(0, Tab.values().lastIndex)
                    if (index != hapticTab) {
                        hapticTab = index
                        performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                    }
                }
                dockPull.pull(dx * 0.30f, dy)
                capsulePull.pull(dx * 0.48f, dy * 1.12f)
                val dt = (event.eventTime - lastEventAt).coerceAtLeast(1L)
                val speedDp = kotlin.math.hypot(event.rawX - lastRawX, event.rawY - lastRawY) *
                    1000f / dt / resources.displayMetrics.density
                if (event.eventTime - lastMotionAt >= 48L) {
                    lastMotionAt = event.eventTime
                    GlassMaterial.applyInteractiveMotion(this, GlassMaterial.Tier.BASE, context, speedDp)
                    GlassMaterial.applyInteractiveMotion(capsule, GlassMaterial.Tier.ACCENT, context, speedDp)
                }
                lastRawX = event.rawX
                lastRawY = event.rawY
                lastEventAt = event.eventTime
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                dragged = true
                pressing = false
                releaseDragFeel()
                settleTo(selectedIndex)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val dx = event.rawX - downRawX
                val dy = event.rawY - downRawY
                val released = pressing && event.actionMasked == MotionEvent.ACTION_UP
                val tap = released && !dragged && kotlin.math.hypot(dx, dy) <= touchSlop
                val horizontalDrag = released && dragged && kotlin.math.abs(dx) > touchSlop &&
                    kotlin.math.abs(dx) > kotlin.math.abs(dy)
                val touchX = downTouchX + dx
                val touchTarget = (touchX - grabOffset - capsule.width / 2f)
                    .coerceIn(capsuleTargetFor(0), capsuleTargetFor(Tab.values().lastIndex))
                if (tap || horizontalDrag) springX?.animateToFinalPosition(touchTarget)
                val destination = when {
                    tap -> (touchX / tabWidth).toInt().coerceIn(0, Tab.values().lastIndex)
                    horizontalDrag -> ((touchX) / tabWidth)
                        .toInt().coerceIn(0, Tab.values().lastIndex)
                    else -> selectedIndex
                }
                pressing = false
                parent?.requestDisallowInterceptTouchEvent(false)
                releaseDragFeel()
                if (tap) performClick()
                if (released) performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY_RELEASE)
                val changed = destination != selectedIndex
                settleTo(destination)
                if (changed) onTab?.invoke(Tab.values()[destination])
            }
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(releaseCapsule)
        pressing = false
        dragged = false
        springX?.cancel()
        springX = null
        dockPull.reset()
        capsulePull.reset()
        anchorReady = false
        super.onDetachedFromWindow()
    }

    companion object {
        /** 底栏高度。 */
        const val DOCK_HEIGHT_DP = 52

        /** 单个标签宽度。 */
        const val TAB_WIDTH_DP = 72

        /** 液滴高度。 */
        const val CAPSULE_HEIGHT_DP = 58

        /** 底栏阴影深度。 */
        const val DOCK_ELEVATION_DP = 12

        /** 底栏圆角半径。 */
        const val DOCK_RADIUS_DP = 26

        /** 液滴横向移动属性。 */
        val CAPSULE_X = object : FloatPropertyCompat<BottomPillBar>("capsuleX") {
            override fun getValue(host: BottomPillBar): Float = host.capsuleX
            override fun setValue(host: BottomPillBar, value: Float) {
                host.capsuleX = value
                host.syncCapsule()
            }
        }
    }
}
