package cn.wyu.timetable.ui

import android.app.Activity
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.provider.Settings
import android.text.TextUtils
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
import cn.wyu.timetable.update.UpdateDownloads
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
        textSize = 13f
        setSingleLine(true)
        ellipsize = TextUtils.TruncateAt.END
    }
    private val progress = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100 }
    private val action = TextView(context).apply {
        textSize = 13f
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
        textSize = 22f
        gravity = Gravity.CENTER
        setOnClickListener {
            if (UpdateDownloads.state.stage == UpdateDownloads.Stage.DOWNLOADING) UpdateDownloads.cancel(context)
            else UpdateDownloads.dismiss(context)
        }
    }
    private var active = false
    private var shown = false
    private var bottomInset = 0
    private var keyboardInset = 0
    private var dockClearance = 0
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
    private val pull = GlassMaterial.dockPull(surface) { frame ->
        feedback = frame
        // 入场、退场移动外层，跟手反馈只作用于同一平面内的玻璃和内容。
        applyFeedback(surface, frame)
        applyFeedback(row, frame)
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
        elevation = Glass.dp(context, 8).toFloat()
        Glass.clipToRoundedSurface(this, 24)
        clipToOutline = false
        clipChildren = false
        clipToPadding = false
        Glass.clipToRoundedSurface(row, 24)
        visibility = View.GONE
        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(label)
            addView(progress, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, Glass.dp(context, 3)).apply {
                topMargin = Glass.dp(context, 5)
            })
        }
        row.addView(column, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        row.addView(action, LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
            marginStart = Glass.dp(context, 8)
        })
        row.addView(close, LinearLayout.LayoutParams(Glass.dp(context, 48), Glass.dp(context, 48)))
        addView(surface, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(row, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        val night = context.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        retheme(1f, night, night)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        // 浮窗高度由操作行决定，背景玻璃不把 wrap_content 撑满整个视口。
        measureChildWithMargins(row, widthMeasureSpec, 0, heightMeasureSpec, 0)
        setMeasuredDimension(resolveSize(row.measuredWidth, widthMeasureSpec),
            resolveSize(row.measuredHeight, heightMeasureSpec))
        surface.measure(MeasureSpec.makeMeasureSpec(measuredWidth, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(measuredHeight, MeasureSpec.EXACTLY))
    }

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
        UpdateDownloads.removeObserver(changed)
        dragged = true
        finishInteraction(reset = true)
    }

    fun align(bottomInset: Int, keyboardInset: Int) {
        this.bottomInset = bottomInset; this.keyboardInset = keyboardInset
        applyAlignment()
    }

    internal fun alignWithDock(placement: DockPlacement) {
        // 下载期间仍能操作“本周”“今天”、刷新及排序；切页时保持同一提示基线。
        dockClearance = placement.contentBottomPadding(2, Glass.dp(context, 72), Glass.dp(context, 12))
        applyAlignment()
    }

    private fun applyAlignment() {
        val params = layoutParams as? FrameLayout.LayoutParams ?: return
        val margin = maxOf(bottomInset + Glass.dp(context, 82), keyboardInset + Glass.dp(context, 12), dockClearance)
        if (params.bottomMargin != margin) layoutParams = params.apply { bottomMargin = margin }
    }

    private fun render(state: UpdateDownloads.State) {
        val visible = state.stage != UpdateDownloads.Stage.IDLE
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
        label.text = when (state.stage) {
            UpdateDownloads.Stage.DOWNLOADING -> "更新下载 ${state.progress}%"
            UpdateDownloads.Stage.READY -> "更新已下载"
            UpdateDownloads.Stage.FAILED -> "更新下载失败"
            UpdateDownloads.Stage.COMPLETE -> "下载完成"
            else -> ""
        }
        progress.visibility = if (state.stage == UpdateDownloads.Stage.DOWNLOADING) View.VISIBLE else View.GONE
        progress.progress = state.progress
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
            UpdateDownloads.installationStarted(context)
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
        close.setTextColor(color(R.color.on_surface_muted))
        action.setTextColor(color(R.color.accent))
        (action.background as? GradientDrawable)?.setColor(color(R.color.button_fill))
        progress.progressTintList = ColorStateList.valueOf(color(R.color.accent))
        progress.progressBackgroundTintList = ColorStateList.valueOf(color(R.color.grid_line))
    }
}
