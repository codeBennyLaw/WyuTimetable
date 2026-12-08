package cn.wyu.timetable.ui.updates

import android.animation.ValueAnimator
import android.app.Activity
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.provider.Settings
import android.text.TextUtils
import android.transition.ChangeBounds
import android.transition.Fade
import android.transition.TransitionManager
import android.transition.TransitionSet
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import cn.wyu.timetable.R
import cn.wyu.timetable.ui.Glass
import cn.wyu.timetable.ui.GlassMaterial
import cn.wyu.timetable.ui.ThemePalette
import cn.wyu.timetable.ui.TouchGlow
import cn.wyu.timetable.ui.feedback.FeedbackMark
import cn.wyu.timetable.ui.feedback.FeedbackOverlayLayout
import cn.wyu.timetable.update.UpdateDownloads
import cn.wyu.timetable.ui.setAppTextSize
import com.qmdeve.liquidglass.widget.LiquidGlassView

/** 应用内下载浮窗，不占用对话框窗口，不拦截页面和底栏操作。 */
class UpdateProgressOverlay(private val activity: ComponentActivity) : FrameLayout(activity) {
    private val palette = ThemePalette(activity)
    private val fallback = GradientDrawable().apply { cornerRadius = Glass.dp(context, 24).toFloat() }
    private val surface = Glass.updateProgress(activity)
    private val row = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(Glass.dp(context, 16), Glass.dp(context, 4), Glass.dp(context, 4), Glass.dp(context, 4))
    }
    private val label = TextView(context).apply {
        setAppTextSize(13f)
        setSingleLine(true)
        ellipsize = TextUtils.TruncateAt.END
    }
    private val spinner = ProgressBar(context).apply { isIndeterminate = true }
    private val statusMark = TextView(context).apply {
        setAppTextSize(14f)
        includeFontPadding = false
        gravity = Gravity.CENTER
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val statusSize = Glass.dp(context, 20)
    private val statusGap = Glass.dp(context, 8)
    private var statusColors = Triple(0, 0, 0)
    private val progress = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100 }
    private val action = TextView(context).apply {
        setAppTextSize(13f)
        gravity = Gravity.CENTER
        minHeight = Glass.dp(context, 48)
        setPadding(Glass.dp(context, 12), 0, Glass.dp(context, 12), 0)
        setBackgroundResource(R.drawable.glass_button)
        setOnClickListener {
            when (UpdateDownloads.state.stage) {
                UpdateDownloads.Stage.READY -> beginInstallation()
                UpdateDownloads.Stage.FAILED -> UpdateDownloads.state.update?.let { UpdateDownloads.start(context, it) }
                else -> Unit
            }
        }
    }
    private val close = TextView(context).apply {
        text = "×"
        setAppTextSize(22f)
        gravity = Gravity.CENTER
        setOnClickListener {
            if (UpdateDownloads.state.stage == UpdateDownloads.Stage.DOWNLOADING) UpdateDownloads.cancel(context)
            else UpdateDownloads.dismiss(context)
        }
    }
    private val body = object : FrameLayout(activity) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            // 只由操作行决定高度，玻璃背景不参与 wrap_content 的内容尺寸计算。
            measureChildWithMargins(row, widthMeasureSpec, 0, heightMeasureSpec, 0)
            setMeasuredDimension(resolveSize(row.measuredWidth, widthMeasureSpec),
                resolveSize(row.measuredHeight, heightMeasureSpec))
            surface.measure(MeasureSpec.makeMeasureSpec(measuredWidth, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(measuredHeight, MeasureSpec.EXACTLY))
        }
    }
    private var active = false
    private var shown = false
    private var renderedStage: UpdateDownloads.Stage? = null
    private var bottomInset = 0
    private var keyboardInset = 0
    private var obstructionLift = 0
    private var normalLeftMargin = 0
    private var normalRightMargin = 0
    private val parentPosition = IntArray(2)
    private val baseBounds = RectF()
    private var overlayLayout: FeedbackOverlayLayout? = null
    private fun syncOverlayLayout() {
        if (isAttachedToWindow && visibility == View.VISIBLE) {
            val layout = overlayLayout ?: FeedbackOverlayLayout.of(this).also { overlayLayout = it }
            layout.addDownload(this)
        } else { overlayLayout?.removeDownload(this); overlayLayout = null }
    }
    private var pressing = false
    private var dragged = false
    private var downX = 0f
    private var downY = 0f
    private var grabX = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var lastEventAt = 0L
    private var lastMotionAt = 0L
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val glow = TouchGlow(surface, 24)
    private val opticalMotion = GlassMaterial.MotionEnergy(::applyMotion)
    private var feedback = GlassMaterial.PullFrame()
    private val pull = GlassMaterial.dockPull(body) { frame ->
        feedback = frame
        // 玻璃、文字与阴影属于同一个运动实体，外层只负责布局及入退场。
        applyFeedback(body, frame)
    }
    private var installUiOpen = false
    private val permission = activity.registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        installUiOpen = false
        if (UpdateDownloads.state.stage == UpdateDownloads.Stage.READY) {
            if (activity.packageManager.canRequestPackageInstalls()) beginInstallation()
            else UpdateDownloads.deferInstallation()
        }
    }
    private val installer = activity.registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        installUiOpen = false
        if (result.resultCode == Activity.RESULT_OK) UpdateDownloads.dismiss(context)
        else UpdateDownloads.deferInstallation()
    }
    private val changed: (UpdateDownloads.State) -> Unit = { render(it) }

    init {
        // 定位层不保留静止轮廓；真实阴影跟随条体一起缩放、移动。
        elevation = 0f
        outlineProvider = null
        clipToOutline = false
        clipChildren = false
        clipToPadding = false
        body.elevation = Glass.dp(context, 8).toFloat()
        Glass.clipToRoundedSurface(body, 24)
        body.clipToOutline = false
        body.clipChildren = false; body.clipToPadding = false
        Glass.clipToRoundedSurface(row, 24)
        visibility = View.GONE
        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(FrameLayout(context).apply {
                    addView(spinner, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
                    addView(statusMark, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
                }, LinearLayout.LayoutParams(statusSize, statusSize).apply { marginEnd = statusGap })
                addView(label, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            }, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            addView(progress, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, Glass.dp(context, 3)).apply {
                topMargin = Glass.dp(context, 5)
            })
        }
        row.addView(column, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        row.addView(action, LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
            marginStart = Glass.dp(context, 8)
        })
        row.addView(close, LinearLayout.LayoutParams(Glass.dp(context, 48), Glass.dp(context, 48)))
        body.addView(surface, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        body.addView(row, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(body, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        val night = context.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        retheme(1f, night, night)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        measureChildWithMargins(body, widthMeasureSpec, 0, heightMeasureSpec, 0)
        setMeasuredDimension(resolveSize(body.measuredWidth, widthMeasureSpec),
            resolveSize(body.measuredHeight, heightMeasureSpec))
    }

    // 外层只有一个完整条体。淡出时直接合成条体，避免按静止外框创建离屏层并截断放大的边缘。
    override fun hasOverlappingRendering(): Boolean = false

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                pressing = true
                dragged = false
                downX = event.rawX; downY = event.rawY
                lastX = downX; lastY = downY
                grabX = event.x
                lastEventAt = event.eventTime
                lastMotionAt = 0L
                pull.press()
                moveGlow(event, show = true)
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            }
            MotionEvent.ACTION_MOVE -> if (pressing) {
                val dx = event.rawX - downX
                val dy = event.rawY - downY
                val distance = kotlin.math.hypot(dx, dy)
                if (distance > touchSlop) dragged = true
                pull.pullFromAnchor(dx, dy, grabX, width)
                moveGlow(event)
                val dt = (event.eventTime - lastEventAt).coerceAtLeast(1L)
                if (event.eventTime - lastMotionAt >= 48L) {
                    val speed = kotlin.math.hypot(event.rawX - lastX, event.rawY - lastY) *
                        1000f / dt / resources.displayMetrics.density
                    opticalMotion.setSpeed(speed)
                    lastMotionAt = event.eventTime
                }
                lastX = event.rawX; lastY = event.rawY
                lastEventAt = event.eventTime
            }
            MotionEvent.ACTION_UP -> {
                if (pressing) performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY_RELEASE)
                finishInteraction()
            }
            MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> {
                dragged = true
                finishInteraction()
            }
        }
        return super.dispatchTouchEvent(event)
    }

    // 子按钮仍接收点击；开始拖动后由父容器发送 CANCEL，避免松手误触取消或安装。
    override fun onInterceptTouchEvent(event: MotionEvent): Boolean = dragged

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_UP && !dragged) performClick()
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    private fun moveGlow(event: MotionEvent, show: Boolean = false) {
        val x = width / 2f + (event.x - width / 2f - feedback.offsetX) / feedback.scaleX
        val y = height / 2f + (event.y - height / 2f - feedback.offsetY) / feedback.scaleY
        if (show) glow.show(x, y) else glow.move(x, y)
    }

    private fun applyFeedback(view: View, frame: GlassMaterial.PullFrame) {
        view.translationX = frame.offsetX
        view.translationY = frame.offsetY
        view.scaleX = frame.scaleX
        view.scaleY = frame.scaleY
    }

    private fun applyMotion(speedDp: Float = 0f) {
        (surface as? LiquidGlassView)?.let { GlassMaterial.applyDockDropletRefraction(it, context, speedDp) }
    }

    private fun finishInteraction(reset: Boolean = false) {
        pressing = false
        if (reset) { pull.reset(); glow.reset() } else { pull.release(); glow.hide() }
        if (reset) opticalMotion.reset() else opticalMotion.release()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        (layoutParams as? LayoutParams)?.let {
            normalLeftMargin = it.leftMargin; normalRightMargin = it.rightMargin
        }
        surface.overlay.add(glow)
        syncOverlayLayout()
    }

    override fun onDetachedFromWindow() {
        animate().cancel()
        finishInteraction(reset = true)
        surface.overlay.remove(glow)
        overlayLayout?.removeDownload(this); overlayLayout = null
        super.onDetachedFromWindow()
    }

    fun bindContent(source: ViewGroup) {
        Glass.bind(surface, source)
    }

    fun resume() {
        active = true
        UpdateDownloads.observe(context, changed)
    }

    fun pause() {
        active = false
        renderedStage = null
        TransitionManager.endTransitions(row)
        UpdateDownloads.removeObserver(changed)
        dragged = true
        finishInteraction(reset = true)
    }

    fun align(bottomInset: Int, keyboardInset: Int) {
        this.bottomInset = bottomInset; this.keyboardInset = keyboardInset
        applyAlignment()
    }

    private fun baselineMargin() = maxOf(bottomInset + Glass.dp(context, 82), keyboardInset + Glass.dp(context, 12))

    /** 常规高度优先；实际相交时先让出横向空间，仅在窄到无法容纳操作时上移。 */
    internal fun avoidControls(controls: List<RectF>): Boolean {
        val params = layoutParams as? LayoutParams ?: return false
        val host = parent as? View ?: return false
        if (height == 0 || host.width == 0) return false
        host.getLocationOnScreen(parentPosition)
        val left = parentPosition[0] + normalLeftMargin
        val right = parentPosition[0] + host.width - normalRightMargin
        val bottom = parentPosition[1] + host.height - baselineMargin()
        baseBounds.set(left.toFloat(), (bottom - height).toFloat(), right.toFloat(), bottom.toFloat())
        val gap = Glass.dp(context, 12)
        val clearance = Glass.dp(context, 4)
        var availableLeft = left
        var availableRight = right
        controls.forEach { obstacle ->
            if (baseBounds.top < obstacle.bottom + clearance && baseBounds.bottom > obstacle.top - clearance &&
                baseBounds.left < obstacle.right && baseBounds.right > obstacle.left) {
                if (obstacle.centerX() >= baseBounds.centerX())
                    availableRight = minOf(availableRight, kotlin.math.floor(obstacle.left).toInt() - gap)
                else availableLeft = maxOf(availableLeft, kotlin.math.ceil(obstacle.right).toInt() + gap)
            }
        }
        var lift = 0
        val actionSpace = if (action.visibility == View.VISIBLE) {
            val actionParams = action.layoutParams as LinearLayout.LayoutParams
            action.measuredWidth + actionParams.leftMargin + actionParams.rightMargin
        } else 0
        val minimumWidth = maxOf(Glass.dp(context, 152), row.paddingLeft + row.paddingRight + close.measuredWidth + actionSpace + statusSize + statusGap +
            kotlin.math.ceil(label.paint.measureText(label.text.toString())).toInt() + Glass.dp(context, 4))
        if (availableRight - availableLeft < minimumWidth) {
            availableLeft = left; availableRight = right
            // 极窄窗口才逐个避让真实障碍，不固定为两排按钮预留空白。
            repeat(controls.size) {
                controls.forEach { obstacle ->
                    if (baseBounds.top - lift < obstacle.bottom + clearance && baseBounds.bottom - lift > obstacle.top - clearance &&
                        baseBounds.left < obstacle.right && baseBounds.right > obstacle.left)
                        lift = maxOf(lift, kotlin.math.ceil(baseBounds.bottom - obstacle.top).toInt() + gap)
                }
            }
        }
        // 常规窗口使用紧凑宽度并居中；只有真实操作列挡住时才收窄或小幅平移。
        val targetWidth = minOf(availableRight - availableLeft, maxOf(Glass.dp(context, 232), minimumWidth))
        val centeredLeft = parentPosition[0] + (host.width - targetWidth) / 2
        val targetLeft = centeredLeft.coerceIn(availableLeft, maxOf(availableLeft, availableRight - targetWidth)) - parentPosition[0]
        val targetRight = host.width - targetLeft - targetWidth
        val targetBottom = baselineMargin() + lift
        val gravity = Gravity.BOTTOM or Gravity.LEFT
        obstructionLift = lift
        if (params.leftMargin == targetLeft && params.rightMargin == targetRight && params.bottomMargin == targetBottom &&
            params.width == targetWidth && params.gravity == gravity) return false
        layoutParams = params.apply { leftMargin = targetLeft; rightMargin = targetRight; bottomMargin = targetBottom
            width = targetWidth; this.gravity = gravity }
        return true
    }

    private fun applyAlignment() {
        val params = layoutParams as? FrameLayout.LayoutParams ?: return
        val margin = baselineMargin() + obstructionLift
        if (params.bottomMargin != margin) layoutParams = params.apply { bottomMargin = margin }
    }

    private fun render(state: UpdateDownloads.State) {
        val visible = state.stage != UpdateDownloads.Stage.IDLE
        val before = renderedStage
        renderedStage = state.stage
        val motion = active && isShown && row.isLaidOut && ValueAnimator.areAnimatorsEnabled()
        val changeStage = motion && shown && visible && before != null &&
            before != UpdateDownloads.Stage.IDLE && before != state.stage
        if (visible && !shown) {
            shown = true
            animate().cancel()
            if (visibility != View.VISIBLE) {
                alpha = 0f
                translationY = Glass.dp(context, 10).toFloat()
            }
            visibility = View.VISIBLE
            syncOverlayLayout()
            animate().alpha(1f).translationY(0f).setDuration(220L).start()
        } else if (!visible && shown) {
            shown = false
            dragged = true
            finishInteraction()
            animate().cancel()
            animate().alpha(0f).translationY(Glass.dp(context, 8).toFloat()).setDuration(180L)
                .withEndAction {
                    if (!shown) { visibility = View.GONE; syncOverlayLayout(); finishInteraction(reset = true) }
                }.start()
        }
        if (!visible) return
        if (changeStage) {
            TransitionManager.beginDelayedTransition(row, TransitionSet()
                .addTransition(ChangeBounds())
                .addTransition(Fade().addTarget(progress).addTarget(action))
                .setDuration(180L))
        }
        val copy = when (state.stage) {
            UpdateDownloads.Stage.DOWNLOADING -> "下载 ${state.progress}%"
            UpdateDownloads.Stage.READY, UpdateDownloads.Stage.COMPLETE -> "下载完成"
            UpdateDownloads.Stage.FAILED -> "下载失败"
            else -> ""
        }
        // 图标与提示文本同帧交付，进度条和操作按钮继续过渡。
        if (label.text.toString() != copy) label.text = copy
        val downloading = state.stage == UpdateDownloads.Stage.DOWNLOADING
        val failed = state.stage == UpdateDownloads.Stage.FAILED
        if (before != state.stage) {
            spinner.visibility = if (downloading) View.VISIBLE else View.GONE
            statusMark.visibility = if (downloading) View.GONE else View.VISIBLE
            statusMark.text = if (failed) FeedbackMark.FAILURE.glyph else FeedbackMark.SUCCESS.glyph
            statusMark.setTextColor(if (failed) statusColors.third else statusColors.second)
        }
        progress.visibility = if (downloading) View.VISIBLE else View.GONE
        progress.setProgress(state.progress, motion && before == UpdateDownloads.Stage.DOWNLOADING &&
            state.stage == before && state.progress >= progress.progress)
        action.visibility = if (state.stage == UpdateDownloads.Stage.READY || state.stage == UpdateDownloads.Stage.FAILED)
            View.VISIBLE else View.GONE
        action.text = if (state.stage == UpdateDownloads.Stage.FAILED) "重试" else "安装"
        close.contentDescription = if (state.stage == UpdateDownloads.Stage.DOWNLOADING) "取消下载" else "关闭更新进度"
        if (state.stage == UpdateDownloads.Stage.READY && state.autoInstall) {
            post { if (active && UpdateDownloads.state.autoInstall) beginInstallation() }
        }
    }

    private fun beginInstallation() {
        if (installUiOpen || activity.isFinishing || activity.isDestroyed) return
        val state = UpdateDownloads.state
        val file = state.file ?: return
        if (!file.isFile) {
            UpdateDownloads.dismiss(context)
            Toast.makeText(context, "安装包已失效，请重新下载", Toast.LENGTH_SHORT).show()
            return
        }
        installUiOpen = true
        if (!activity.packageManager.canRequestPackageInstalls()) {
            UpdateDownloads.permissionRequested()
            runCatching {
                permission.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${context.packageName}")))
            }.onFailure { installationFailed("请在系统设置中允许安装应用") }
        } else {
            UpdateDownloads.installationStarted()
            runCatching {
                val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", file)
                @Suppress("DEPRECATION")
                val intent = Intent(Intent.ACTION_INSTALL_PACKAGE).setData(uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    .putExtra(Intent.EXTRA_RETURN_RESULT, true)
                installer.launch(intent)
            }.onFailure { installationFailed("无法打开安装界面，请稍后重试") }
        }
    }

    private fun installationFailed(message: String) {
        installUiOpen = false
        UpdateDownloads.deferInstallation()
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    }

    fun retheme(fraction: Float, startNight: Boolean, endNight: Boolean) {
        fun color(id: Int) = palette.color(id, fraction, startNight, endNight)
        if (surface is LiquidGlassView) {
            val night = (if (startNight) 1f - fraction else 0f) + (if (endNight) fraction else 0f)
            GlassMaterial.rethemeDockDroplet(surface, night)
            surface.setSampleBackgroundColor(color(R.color.app_bg))
        } else {
            fallback.setColor(color(R.color.app_bg))
            fallback.setStroke(Glass.dp(context, 1), color(R.color.grid_line))
            surface.background = fallback
        }
        label.setTextColor(color(R.color.on_surface))
        statusColors = Triple(color(R.color.accent), color(FeedbackMark.SUCCESS.color), color(FeedbackMark.FAILURE.color))
        spinner.indeterminateTintList = ColorStateList.valueOf(statusColors.first)
        statusMark.setTextColor(if (renderedStage == UpdateDownloads.Stage.FAILED) statusColors.third else statusColors.second)
        close.setTextColor(color(R.color.on_surface_muted))
        action.setTextColor(color(R.color.accent))
        (action.background as? GradientDrawable)?.setColor(color(R.color.button_fill))
        progress.progressTintList = ColorStateList.valueOf(color(R.color.accent))
        progress.progressBackgroundTintList = ColorStateList.valueOf(color(R.color.grid_line))
    }
}
