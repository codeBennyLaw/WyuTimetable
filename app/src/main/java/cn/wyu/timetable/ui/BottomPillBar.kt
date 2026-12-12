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
import cn.wyu.timetable.ui.dialog.DialogOrigin

/** 顶部子标签和底部主导航共用的玻璃底座、液滴与手势，只配置标签和尺寸。 */
class BottomPillBar(context: Context, private val appearance: Appearance = Appearance()) : LiquidGlassView(context) {

    enum class Tab { TIMETABLE, AGENDA, SETTINGS }

    data class Appearance(
        val labels: List<String> = listOf("课表", "更多", "设置"),
        val tabWidthDp: Int = TAB_WIDTH_DP,
        val dockHeightDp: Int = DOCK_HEIGHT_DP,
        val capsuleHeightDp: Int = CAPSULE_HEIGHT_DP,
        val elevationDp: Int = DOCK_ELEVATION_DP,
        val textSp: Int = 15,
        val fitWidth: Boolean = false,
        val accessibilityPrefix: String? = null,
        val horizontalReleaseDamping: Float = .68f,
        val horizontalReleaseMomentum: Float = .45f
    )

    internal var onIndex: ((Int) -> Unit)? = null
    var onTab: ((Tab) -> Unit)? = null

    /** 第三层：底栏文字。 */
    private val row = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        // 文字只负责显示，触摸由底栏处理。
        isClickable = false
        isFocusable = false
    }
    private val tabs = LinkedHashMap<Int, TextView>()
    internal fun originFor(tab: Tab): DialogOrigin? = originForIndex(tab.ordinal)

    internal fun originForIndex(index: Int): DialogOrigin? {
        val host = capsule.parent as? View ?: return null
        // 取液滴在该标签上静止时的完整轮廓，不跟随移动弹簧及按压形变追逐。
        return DialogOrigin(host) {
            if (width <= 0 || capsule.width <= 0) null else {
                val x = left + capsuleTargetFor(index)
                android.graphics.RectF(x, capsule.top.toFloat(), x + capsule.width, capsule.bottom.toFloat())
            }
        }.withRoundness(1f)
    }
    private val themePalette = ThemePalette(context)

    /** 第二层：选中液滴。 */
    val capsule = LiquidGlassView(context)

    private var contentTarget: ViewGroup? = null
    private var lastMotionAt = 0L
    private var selectedIndex = 0
    private var contentScrolling = false
    private var pressing = false
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var downRawX = 0f
    private var downRawY = 0f
    private var lastRawX = 0f
    private var lastRawY = 0f
    private var lastEventAt = 0L
    private var dragVelocityX = 0f
    private var grabOffset = 0f
    private var downTouchX = 0f
    private var downDockScale = 1f
    private var dragged = false
    private var hapticTab = 0
    private var anchorReady = false
    /** 液滴在底栏内的移动位置。 */
    private var capsuleX = 0f
    /** 液滴移动弹簧。 */
    private var springX: SpringAnimation? = null
    private var settleDirection = 0f
    private var dockFrame = GlassMaterial.PullFrame()
    private var capsuleFrame = GlassMaterial.PullFrame()
    /** 玻璃和文字处于同一浮动平面，共同轻微跟手。 */
    private val dockPull = GlassMaterial.dockPull(this) {
        dockFrame = it
        syncDockFeedback()
    }
    /** 液滴在导航位移之上叠加柔韧的跟手反馈。 */
    private val capsulePull = GlassMaterial.AnchoredPull(
        capsule, maxStretch = 0.065f, pressSwell = 0.085f, damping = 0.52f, maxDragDp = 7f,
        onFrame = { capsuleFrame = it; syncCapsule() }
    )
    private val opticalMotion = GlassMaterial.MotionEnergy { speed ->
        GlassMaterial.applyInteractiveMotion(this, GlassMaterial.Tier.BASE, context, speed)
        GlassMaterial.applyDockDropletRefraction(capsule, context, speed)
    }

    /** 固定标签宽度。 */
    private val tabWidth: Int get() = if (appearance.fitWidth && width > 0)
        (width - paddingLeft - paddingRight) / appearance.labels.size else Glass.dp(context, appearance.tabWidthDp)
    private val tabSpan: Float get() = if (appearance.fitWidth && width > 0)
        (width - paddingLeft - paddingRight).toFloat() / appearance.labels.size else tabWidth.toFloat()

    /** 液滴高度高于底栏并溢出。 */
    private val capsuleHeight = Glass.dp(context, appearance.capsuleHeightDp)

    init {
        // 底栏使用基础玻璃材质。
        GlassMaterial.applyInteractive(this, GlassMaterial.Tier.BASE, context, cornerDp = appearance.dockHeightDp / 2)
        // 添加方向高光和阴影。
        liftAsGlass((appearance.dockHeightDp / 2).toFloat(), appearance.elevationDp, resources.displayMetrics.density)
        initCapsule()
        val shadowColor = context.getColor(R.color.floating_shadow)
        tintGlassShadow(shadowColor)
        capsule.tintGlassShadow(shadowColor)
        appearance.labels.forEachIndexed { index, title ->
            val label = TextView(context).apply {
                text = title
                setAppAutoSize(10..appearance.textSp)
                gravity = Gravity.CENTER
                isClickable = appearance.accessibilityPrefix != null
                isFocusable = appearance.accessibilityPrefix != null
                appearance.accessibilityPrefix?.let { prefix ->
                    contentDescription = "$prefix：$title"
                    setOnClickListener {
                        if (index != selectedIndex) {
                            performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
                            selectIndex(index)
                            emitSelection(index)
                        }
                    }
                }
            }
            tabs[index] = label
            row.addView(label, if (appearance.fitWidth) LinearLayout.LayoutParams(0, -1, 1f)
                else LinearLayout.LayoutParams(tabWidth, LinearLayout.LayoutParams.MATCH_PARENT))
        }
        selectIndex(0, animate = false)
        setScrolling(false)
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
        capsule.elevation = resources.displayMetrics.density * (appearance.elevationDp + 2)
        if (row.parent !== root) {
            (row.parent as? ViewGroup)?.removeView(row)
            root.addView(row, FrameLayout.LayoutParams(
                tabWidth * appearance.labels.size, Glass.dp(context, appearance.dockHeightDp)).apply {
                gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                this.bottomMargin = bottomMargin
            })
            // 文字层级高于液滴。
            row.elevation = resources.displayMetrics.density * (appearance.elevationDp + 4)
        }
        alignOverlays(bottomMargin)
    }

    /** 保持液滴和文字与底栏对齐。 */
    internal fun attachTopOverlays(root: FrameLayout, topMargin: Int, touchHeight: Int) {
        check(capsule.parent == null && row.parent == null)
        root.addView(capsule, FrameLayout.LayoutParams(Glass.dp(context, appearance.tabWidthDp), capsuleHeight).apply {
            gravity = Gravity.TOP or Gravity.LEFT
            this.topMargin = topMargin - (capsuleHeight - Glass.dp(context, appearance.dockHeightDp)) / 2
        })
        capsule.elevation = resources.displayMetrics.density * (appearance.elevationDp + 2)
        root.addView(row, FrameLayout.LayoutParams(-1, touchHeight, Gravity.TOP or Gravity.LEFT))
        row.elevation = resources.displayMetrics.density * (appearance.elevationDp + 4)
    }

    fun alignOverlays(bottomMargin: Int, leftMargin: Int? = null) {
        (capsule.layoutParams as? FrameLayout.LayoutParams)?.let {
            val bottom = bottomMargin - (capsuleHeight - Glass.dp(context, appearance.dockHeightDp)) / 2
            if (it.bottomMargin != bottom) {
                it.bottomMargin = bottom
                capsule.layoutParams = it
            }
        }
        (row.layoutParams as? FrameLayout.LayoutParams)?.let {
            val gravity = if (leftMargin != null) Gravity.BOTTOM or Gravity.LEFT else it.gravity
            val left = leftMargin ?: it.leftMargin
            if (it.bottomMargin != bottomMargin || it.leftMargin != left || it.gravity != gravity) {
                it.gravity = gravity
                it.leftMargin = left
                it.bottomMargin = bottomMargin
                row.layoutParams = it
            }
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

    fun select(tab: Tab) = selectIndex(tab.ordinal)

    internal fun selectIndex(index: Int, animate: Boolean = true) {
        require(index in appearance.labels.indices)
        selectedIndex = index
        tabs.forEach { (key, view) ->
            val selected = key == index
            view.isSelected = selected
            view.setTypeface(null, if (selected) Typeface.BOLD else Typeface.NORMAL)
            view.setTextColor(ContextCompat.getColor(context, if (selected) R.color.dock_selected_foreground else R.color.on_surface_muted))
        }
        moveCapsuleTo(selectedIndex, animate = animate)
    }

    private fun initCapsule() {
        // 液滴使用强调玻璃材质。
        GlassMaterial.applyInteractive(capsule, GlassMaterial.Tier.ACCENT, context, cornerDp = appearance.capsuleHeightDp / 2)
        applyCapsuleClarity()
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
        capsule.foreground = LensReflection(resources.displayMetrics.density, GlassMaterial.controlNightFraction(context))
    }

    /** 根据底栏位置同步液滴。 */
    private fun syncCapsule() {
        // 液滴从父容器起点开始计算位移。
        if (capsule.parent == null || width == 0) return
        val capsuleWidth = capsule.layoutParams.width.toFloat()
        val center = width / 2f + (capsuleX + capsuleWidth / 2f - width / 2f) * dockFrame.scaleX
        capsule.translationX = left + center - capsuleWidth / 2f + dockFrame.offsetX + capsuleFrame.offsetX
        capsule.translationY = dockFrame.offsetY + capsuleFrame.offsetY
        capsule.scaleX = dockFrame.scaleX * capsuleFrame.scaleX
        capsule.scaleY = dockFrame.scaleY * capsuleFrame.scaleY
    }

    private fun syncDockFeedback() {
        translationX = dockFrame.offsetX
        translationY = dockFrame.offsetY
        scaleX = dockFrame.scaleX
        scaleY = dockFrame.scaleY
        row.translationX = dockFrame.offsetX
        row.translationY = dockFrame.offsetY
        row.scaleX = dockFrame.scaleX
        row.scaleY = dockFrame.scaleY
        syncCapsule()
    }

    /** 获取标签中心位置。 */
    private fun tabCenter(index: Int): Float = index * tabSpan + tabSpan / 2f

    /** 标签切换使用独立位置弹簧。 */
    private fun startSpring() {
        springX?.cancel()
        springX = SpringAnimation(this, CAPSULE_X).apply {
            // 程序切换和手势松手使用接近的回弹节奏。
            val positionSpring = SpringForce(capsuleX).apply {
                stiffness = 255f
                dampingRatio = appearance.horizontalReleaseDamping
            }
            spring = positionSpring
            addUpdateListener { _, position, velocity ->
                val destination = positionSpring.finalPosition
                val remaining = (destination - position) * settleDirection
                // 越过落点时宽度收紧，后续随位置弹簧一起恢复。
                val compression = (-remaining / (tabSpan * .24f)).coerceIn(0f, 1f)
                capsulePull.setTravelDeformation(velocity, compression)
            }
            addEndListener { _, cancelled, _, _ ->
                if (!cancelled) capsulePull.setTravelDeformation(0f)
            }
        }
    }

    private fun releaseDragFeel(eventTime: Long, cancelled: Boolean) {
        dockPull.release(eventTime, cancelled, horizontalMomentum = appearance.horizontalReleaseMomentum)
        capsulePull.release(eventTime, cancelled, horizontalMomentum = appearance.horizontalReleaseMomentum)
        opticalMotion.release()
    }

    /** 主题或省电状态变化后重新应用材质。 */
    fun refreshMaterials() {
        GlassMaterial.applyInteractive(this, GlassMaterial.Tier.BASE, context, cornerDp = appearance.dockHeightDp / 2)
        GlassMaterial.applyInteractive(capsule, GlassMaterial.Tier.ACCENT, context, cornerDp = appearance.capsuleHeightDp / 2)
        applyCapsuleClarity()
        capsule.background = if (Glass.canGlass()) null else android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.RECTANGLE
            cornerRadius = capsuleHeight / 2f
            setColor(ContextCompat.getColor(context, R.color.glass_indicator))
        }
        capsule.foreground = LensReflection(resources.displayMetrics.density)
        setScrolling(contentScrolling)
    }

    /** 主题过渡时保持底栏和液滴位置不变。 */
    fun retheme(fraction: Float, startNight: Boolean, endNight: Boolean) {
        val shadowColor = themePalette.color(R.color.floating_shadow, fraction, startNight, endNight)
        tintGlassShadow(shadowColor)
        capsule.tintGlassShadow(shadowColor)
        tabs.forEach { (tab, label) ->
            label.setTextColor(themePalette.color(
                if (tab == selectedIndex) R.color.dock_selected_foreground else R.color.on_surface_muted,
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
            GlassMaterial.rethemeDockDroplet(capsule, night)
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
            GlassMaterial.applyDockDropletRefraction(capsule, context)
            capsule.setBlurRadius(0f)
            GlassMaterial.rethemeDockDroplet(capsule, if (night) 1f else 0f)
        }
    }

    /** 内容滚动时降低玻璃强度。 */
    fun setScrolling(scrolling: Boolean) {
        contentScrolling = scrolling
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
            ?: Glass.dp(context, appearance.dockHeightDp)
        val naturalWidth = Glass.dp(context, appearance.tabWidthDp) * appearance.labels.size + paddingLeft + paddingRight
        val barWidth = if (appearance.fitWidth && MeasureSpec.getMode(widthMeasureSpec) != MeasureSpec.UNSPECIFIED)
            MeasureSpec.getSize(widthMeasureSpec) else naturalWidth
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
        if (params.width != capsuleWidth) {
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
        if (!animate || !android.animation.ValueAnimator.areAnimatorsEnabled()) {
            springX?.cancel()
            springX = null
            capsuleX = target
            capsulePull.setTravelDeformation(0f)
            return
        }
        // 只有更换落点时重新记录来向，回摆经过落点后仍能辨认压缩侧。
        if (springX == null) startSpring()
        springX?.let { animation ->
            if (!animation.isRunning || animation.spring?.finalPosition != target) {
                settleDirection = kotlin.math.sign(target - capsuleX)
            }
            animation.animateToFinalPosition(target)
        }
    }

    private fun touchTargetX(touchX: Float): Float {
        val raw = touchX - grabOffset - capsule.width / 2f
        return raw.coerceIn(capsuleTargetFor(0), capsuleTargetFor(appearance.labels.lastIndex))
    }

    private fun followFinger(dx: Float) {
        val min = capsuleTargetFor(0)
        val max = capsuleTargetFor(appearance.labels.lastIndex)
        val touchX = downTouchX + dx
        val raw = touchX - grabOffset - capsule.width / 2f
        val edge = raw.coerceIn(min, max)
        val limit = Glass.dp(context, 10).toFloat()
        val rubber = kotlin.math.tanh((raw - edge) / (limit * 3f)) * limit
        capsuleX = edge + rubber
    }

    private fun settleTo(index: Int, velocity: Float = 0f) {
        if (android.animation.ValueAnimator.areAnimatorsEnabled()) {
            if (springX == null) startSpring()
            springX?.let { animation ->
                animation.spring?.apply {
                    stiffness = 285f
                    dampingRatio = appearance.horizontalReleaseDamping
                }
                if (!animation.isRunning) {
                    val momentum = velocity.coerceIn(-tabSpan * 5f, tabSpan * 5f) * appearance.horizontalReleaseMomentum
                    animation.setStartVelocity(momentum)
                }
            }
        }
        selectIndex(index)
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean = handleGesture(event)

    private fun handleGesture(event: MotionEvent): Boolean {
        if (width == 0 || !isEnabled) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
                hapticTab = selectedIndex
                pressing = true
                dragged = false
                downRawX = event.rawX
                downRawY = event.rawY
                lastRawX = event.rawX
                lastRawY = event.rawY
                lastEventAt = event.eventTime
                lastMotionAt = 0L
                dragVelocityX = 0f
                val location = IntArray(2)
                getLocationOnScreen(location)
                // 记录按下时的坐标系，微移和回弹不会反过来影响标签命中。
                downDockScale = scaleX
                val touchX = (event.rawX - location[0]) / downDockScale
                downTouchX = touchX
                // 点击液滴时保留抓取偏移，其他位置让液滴中心跟随手指。
                val beadLeft = capsuleX
                val beadRight = beadLeft + capsule.width
                val insideBead = touchX in beadLeft..beadRight
                grabOffset = if (insideBead) {
                    touchX - (capsuleX + capsule.width / 2f)
                } else 0f
                springX?.cancel()
                springX = null
                if (!insideBead && android.animation.ValueAnimator.areAnimatorsEnabled()) {
                    startSpring()
                    springX?.spring?.stiffness = 600f
                    springX?.spring?.dampingRatio = 0.68f
                    val target = touchTargetX(touchX)
                    settleDirection = kotlin.math.sign(target - capsuleX)
                    springX?.animateToFinalPosition(target)
                }
                parent?.requestDisallowInterceptTouchEvent(true)
                dockPull.press(event.eventTime)
                capsulePull.press(event.eventTime)
            }
            MotionEvent.ACTION_MOVE -> {
                if (!pressing) return true
                val dx = event.rawX - downRawX
                val dy = event.rawY - downRawY
                if (!dragged && kotlin.math.hypot(dx, dy) > touchSlop) {
                    dragged = true
                    springX?.cancel()
                    springX = null
                }
                val elapsed = event.eventTime - lastEventAt
                // 导航位置与整体微移分别计算，使用屏幕坐标避免跟手反馈循环。
                if (dragged) {
                    val previousX = capsuleX
                    followFinger(dx / downDockScale)
                    if (elapsed > 0L) {
                        dragVelocityX = .35f * dragVelocityX + .65f * (capsuleX - previousX) * 1000f / elapsed.coerceAtLeast(8L)
                    }
                    capsulePull.setTravelDeformation(dragVelocityX)
                    val index = ((downTouchX + dx / downDockScale) / tabSpan).toInt().coerceIn(0, appearance.labels.lastIndex)
                    if (index != hapticTab) {
                        hapticTab = index
                        performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                    }
                }
                // 从左、右端上拉时，整体稍向抓取侧靠近，保持两端平齐。
                dockPull.pullFromAnchor(dx, dy, downTouchX, width, event.eventTime)
                capsulePull.pull(dx * 0.48f, dy * 1.12f, event.eventTime)
                val dt = elapsed.coerceAtLeast(1L)
                val speedDp = kotlin.math.hypot(event.rawX - lastRawX, event.rawY - lastRawY) *
                    1000f / dt / resources.displayMetrics.density
                if (event.eventTime - lastMotionAt >= 48L) {
                    lastMotionAt = event.eventTime
                    opticalMotion.setSpeed(speedDp)
                }
                lastRawX = event.rawX
                lastRawY = event.rawY
                lastEventAt = event.eventTime
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                dragged = true
                pressing = false
                releaseDragFeel(event.eventTime, cancelled = true)
                settleTo(selectedIndex)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val dx = event.rawX - downRawX
                val dy = event.rawY - downRawY
                val released = pressing && event.actionMasked == MotionEvent.ACTION_UP
                val tap = released && !dragged && kotlin.math.hypot(dx, dy) <= touchSlop
                val horizontalDrag = released && dragged && kotlin.math.abs(dx) > touchSlop &&
                    kotlin.math.abs(dx) > kotlin.math.abs(dy)
                val touchX = downTouchX + dx / downDockScale
                val destination = when {
                    tap -> (touchX / tabSpan).toInt().coerceIn(0, appearance.labels.lastIndex)
                    horizontalDrag -> ((touchX) / tabSpan)
                        .toInt().coerceIn(0, appearance.labels.lastIndex)
                    else -> selectedIndex
                }
                pressing = false
                parent?.requestDisallowInterceptTouchEvent(false)
                releaseDragFeel(event.eventTime, cancelled = !released)
                if (tap) performClick()
                if (released) performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY_RELEASE)
                val changed = destination != selectedIndex
                val momentum = if (horizontalDrag) 1f - ((event.eventTime - lastEventAt) / 80f).coerceIn(0f, 1f) else 0f
                settleTo(destination, dragVelocityX * momentum)
                if (changed) emitSelection(destination)
            }
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    override fun onDetachedFromWindow() {
        pressing = false
        dragged = false
        springX?.cancel()
        springX = null
        dockPull.reset()
        capsulePull.reset()
        opticalMotion.reset()
        anchorReady = false
        super.onDetachedFromWindow()
    }

    private fun emitSelection(index: Int) {
        onIndex?.invoke(index)
        Tab.entries.getOrNull(index)?.let { onTab?.invoke(it) }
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
            }
        }
    }
}
