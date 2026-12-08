package cn.wyu.timetable.ui.feedback

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import cn.wyu.timetable.R
import cn.wyu.timetable.sync.RefreshCancellation
import cn.wyu.timetable.ui.AnchoredTouch
import cn.wyu.timetable.ui.BottomPillBar
import cn.wyu.timetable.ui.DockPlacement
import cn.wyu.timetable.ui.Glass
import cn.wyu.timetable.ui.GlassMaterial
import cn.wyu.timetable.ui.ThemePalette
import cn.wyu.timetable.ui.dialog.GlassDialog
import cn.wyu.timetable.ui.dialog.setOnDialogClickListener
import cn.wyu.timetable.ui.setAppTextSize
import com.qmdeve.liquidglass.widget.LiquidGlassView

internal fun shortFailureMessage(message: String, fallback: String): String = when {
    message.contains(cn.wyu.timetable.net.HttpEngine.CONNECTION_MESSAGE) -> "教务连接失败"
    message.contains("请先") && message.contains("登录") -> "请先登录"
    message.contains("重新登录") || message.contains("登录已失效") || message.contains("登录失效") -> "请重新登录"
    message.contains("账号已变化") -> "账号已变化"
    message.contains("刷新超时") -> "刷新超时"
    message.contains("防火墙") || message.contains("拒绝请求") -> "访问受限"
    else -> fallback
}

internal fun isRefreshWarning(message: String) = message.startsWith("部分") ||
    shortFailureMessage(message, "") in listOf("请先登录", "请重新登录", "账号已变化")

internal enum class FeedbackMark(val glyph: String, val color: Int) {
    SUCCESS("✓", R.color.countdown_live),
    WARNING("!", R.color.countdown_next),
    FAILURE("×", R.color.countdown_next)
}

/** 显示时挂载到主窗口，跨标签页保留任务进度和结果，完成后自动收起。 */
internal class RefreshFeedback(context: Context, source: ViewGroup) : FrameLayout(context) {
    internal data class Message(val text: String, val busy: Boolean, val mark: FeedbackMark, val shortText: String?, val autoDismissMillis: Long? = null,
        val action: (() -> Unit)? = null, val cancelRefresh: RefreshCancellation? = null,
        val updateInPlace: Boolean = false, val afterHidden: (() -> Unit)? = null) {
        val label: String get() {
            val message = shortText ?: text
            return when {
                message.contains(cn.wyu.timetable.net.HttpEngine.CONNECTION_MESSAGE) -> "教务连接失败"
                message == "当前已是最新版本" -> "已是最新版"
                message == "暂时无法检查更新" -> "检查更新失败"
                message == "正在下载" -> "下载中"
                message == "教务信息已更新" -> "更新完成"
                message == "已退出登录" -> "已退出"
                message == "已取消刷新" -> "刷新已取消"
                message == "请填写学号密码" -> "缺少学号或密码"
                !busy && mark != FeedbackMark.SUCCESS -> shortFailureMessage(message, message)
                busy -> message.removePrefix("正在").trimEnd('…', '.')
                else -> message
            }
        }
        fun sameDisplay(other: Message) = label == other.label && busy == other.busy && mark == other.mark &&
            action == null && other.action == null && afterHidden == null && other.afterHidden == null &&
            updateInPlace == other.updateInPlace && cancelRefresh === other.cancelRefresh
    }
    internal var onHidden: (() -> Unit)? = null
    internal val isHiding: Boolean get() = appearanceMotion.isHiding
    private val material = Glass.surface(context, 20)
    private val label = TextView(context).apply { setAppTextSize(14f); maxLines = 3 }
    private val action = TextView(context).apply {
        text = "查看"
        setAppTextSize(14f)
        gravity = Gravity.CENTER
        minHeight = dp(48)
        setPadding(dp(8), 0, dp(8), 0)
        visibility = GONE
    }
    private var confirmation: Dialog? = null
    private val progress = ProgressBar(context).apply { isIndeterminate = true }
    private val symbol = TextView(context).apply { setAppTextSize(19f); gravity = Gravity.CENTER }
    private val palette = ThemePalette(context)
    private var tone = R.color.accent
    private var theme = Triple(1f, Glass.isNight(context), Glass.isNight(context))
    private var overlayLayout: FeedbackOverlayLayout? = null
    internal var overlayOffset = 0f
        private set
    private var pageOffset = 0f
    internal var overlayX = 0f
        private set
    private var maximumWidth = Int.MAX_VALUE
    private var dismissDelay = 0L
    internal fun setOverlayX(value: Float) {
        if (kotlin.math.abs(value - overlayX) < .1f) return
        overlayX = value; translationX = value
    }
    internal fun limitWidth(value: Int): Boolean {
        val target = value.coerceAtLeast(1)
        if (target == maximumWidth) return false
        val needsLayout = width > target || (target > maximumWidth && width >= maximumWidth)
        maximumWidth = target
        if (needsLayout) requestLayout()
        return needsLayout
    }
    override fun setTranslationY(translationY: Float) {
        pageOffset = translationY
        super.setTranslationY(translationY + overlayOffset)
    }
    internal fun setOverlayOffset(value: Float) {
        if (kotlin.math.abs(value - overlayOffset) < .1f) return
        overlayOffset = value
        super.setTranslationY(pageOffset + value)
    }
    private fun syncOverlayLayout() {
        if (isAttachedToWindow && visibility == VISIBLE) {
            val layout = overlayLayout ?: FeedbackOverlayLayout.of(this).also { overlayLayout = it }
            layout.addFeedback(this)
        } else { overlayLayout?.removeFeedback(this); overlayLayout = null }
    }
    private val hide = Runnable { appearanceMotion.hide() }
    private fun finishHiding() {
        visibility = GONE
        confirmation?.let(GlassDialog::dismiss)
        confirmation = null
        action.setOnClickListener(null)
        action.visibility = GONE
        AnchoredTouch.handoff(body)
        syncOverlayLayout()
        onHidden?.invoke()
    }
    internal fun dismissForReplacement() {
        removeCallbacks(hide)
        AnchoredTouch.handoff(body)
        appearanceMotion.hide()
    }
    internal fun dismissProgress(after: () -> Unit) {
        val activity = context as? cn.wyu.timetable.MainActivity
        if (activity != null) activity.dismissRefreshProgress(this, after)
        else {
            if (visibility == VISIBLE && progress.visibility == VISIBLE) hideImmediately()
            after()
        }
    }
    /** 有后续提示时，无限期的进度提示展示一段时间后让位；结果沿用原来的停留时长。 */
    internal fun yieldToNext() {
        if (dismissDelay != 0L) return
        dismissDelay = 1800L
        scheduleHide()
    }
    internal fun hideImmediately() {
        removeCallbacks(hide); appearanceMotion.reset()
        finishHiding()
    }
    private fun scheduleHide() {
        removeCallbacks(hide)
        if (dismissDelay > 0L && visibility == VISIBLE) postDelayed(hide, dismissDelay)
    }
    private val contentRow = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL; setPadding(dp(14), dp(11), dp(14), dp(11))
        addView(progress, LinearLayout.LayoutParams(dp(22), dp(22)))
        addView(symbol, LinearLayout.LayoutParams(dp(22), dp(24)))
        addView(label, LinearLayout.LayoutParams(-2, -2, 1f).apply { marginStart = dp(10) })
        addView(action, LinearLayout.LayoutParams(-2, -2))
    }
    private val body = object : FrameLayout(context) {
        override fun dispatchTouchEvent(event: MotionEvent): Boolean =
            isHiding || super.dispatchTouchEvent(event)
    }.apply { clipChildren = false; clipToPadding = false; isClickable = true }
    private val appearance = FrameLayout(context).apply { clipChildren = false; clipToPadding = false }
    private val appearanceMotion = FeedbackAppearance(appearance, this, ::finishHiding)
    init {
        visibility = GONE
        clipChildren = false; clipToPadding = false; clipToOutline = false
        outlineProvider = null
        body.addView(material, LayoutParams(-1, -1))
        body.addView(contentRow, LayoutParams(-1, -1))
        appearance.addView(body, LayoutParams(-1, -1))
        addView(appearance, LayoutParams(-1, -1))
        (material as? LiquidGlassView)?.apply {
            setTouchEffectEnabled(false); setDraggableEnabled(false); setElasticEnabled(false)
        }
        AnchoredTouch.install(body, cornerDp = 20, onMotion = { speed ->
            (material as? LiquidGlassView)?.let { GlassMaterial.applyInteractiveMotion(it, GlassMaterial.Tier.BASE, context, speed) }
        })
        Glass.bind(material, source)
        accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
    }
    // 外层定位，内部两层分别处理进出场和触摸，避免相互覆盖运动或按静止尺寸裁切。
    override fun hasOverlappingRendering() = false
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val limitedWidth = if (MeasureSpec.getMode(widthMeasureSpec) != MeasureSpec.UNSPECIFIED &&
            maximumWidth < MeasureSpec.getSize(widthMeasureSpec))
            MeasureSpec.makeMeasureSpec(maximumWidth, MeasureSpec.AT_MOST) else widthMeasureSpec
        contentRow.measure(limitedWidth, heightMeasureSpec)
        setMeasuredDimension(resolveSize(contentRow.measuredWidth, widthMeasureSpec), resolveSize(contentRow.measuredHeight, heightMeasureSpec))
        val width = MeasureSpec.makeMeasureSpec(measuredWidth, MeasureSpec.EXACTLY)
        val height = MeasureSpec.makeMeasureSpec(measuredHeight, MeasureSpec.EXACTLY)
        appearance.measure(width, height)
    }
    /** 状态条默认居中贴近底栏，实际遮挡由同窗口协调器最小幅度避让。 */
    internal fun alignWithDock(placement: DockPlacement) {
        val params = layoutParams as? LayoutParams ?: return
        val left = dp(20)
        val right = dp(20)
        val bottom = placement.dockBottomMargin + maxOf(placement.dockHeight, dp(BottomPillBar.CAPSULE_HEIGHT_DP)) + dp(10)
        val gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        if (params.leftMargin == left && params.rightMargin == right && params.bottomMargin == bottom && params.gravity == gravity) return
        layoutParams = params.apply { leftMargin = left; rightMargin = right; bottomMargin = bottom; this.gravity = gravity
            marginStart = if (placement.rtl) right else left; marginEnd = if (placement.rtl) left else right }
    }
    internal fun bindContent(source: ViewGroup) = Glass.bind(material, source)
    fun show(message: String, busy: Boolean, success: Boolean = true, shortMessage: String? = null, autoDismissMillis: Long? = null,
        cancelRefresh: RefreshCancellation? = null, updateInPlace: Boolean = false, afterHidden: (() -> Unit)? = null,
        warning: Boolean = false, action: (() -> Unit)? = null) {
        val mark = when {
            warning -> FeedbackMark.WARNING
            success -> FeedbackMark.SUCCESS
            else -> FeedbackMark.FAILURE
        }
        val notice = Message(message, busy, mark, shortMessage, autoDismissMillis, action, cancelRefresh, updateInPlace, afterHidden)
        val activity = context as? cn.wyu.timetable.MainActivity
        if (activity != null) activity.showRefreshFeedback(this, notice) else present(notice)
    }
    internal fun present(notice: Message) {
        val busy = notice.busy
        visibility = VISIBLE
        appearanceMotion.show()
        syncOverlayLayout()
        label.text = notice.label
        val cancellation = notice.cancelRefresh?.takeIf { busy && it.canCancel }
        action.visibility = if (notice.action != null || cancellation != null) VISIBLE else GONE
        action.isEnabled = true
        action.text = if (cancellation == null) "查看" else "×"
        action.setAppTextSize(if (cancellation == null) 14f else 24f)
        action.minWidth = if (cancellation == null) 0 else dp(48)
        action.contentDescription = if (cancellation == null) null else "取消刷新"
        contentRow.setPaddingRelative(dp(14), dp(if (cancellation == null) 11 else 2),
            dp(if (cancellation == null) 14 else 4), dp(if (cancellation == null) 11 else 2))
        action.setOnClickListener(null)
        if (cancellation != null) action.setOnDialogClickListener { confirmCancellation(cancellation) }
        else notice.action?.let { callback ->
            action.setOnClickListener { dismissForReplacement(); callback() }
        }
        contentDescription = if (action.visibility == VISIBLE) null else notice.text
        progress.visibility = if (busy) VISIBLE else GONE; symbol.visibility = if (busy) GONE else VISIBLE
        symbol.text = notice.mark.glyph
        tone = if (busy) R.color.accent else notice.mark.color
        retheme(theme.first, theme.second, theme.third)
        dismissDelay = notice.autoDismissMillis ?: if (busy) 0L else if (notice.mark == FeedbackMark.SUCCESS) 1800L else 4200L
        scheduleHide()
    }
    private fun confirmCancellation(refresh: RefreshCancellation) {
        val host = context as? Activity ?: return
        if (host.isFinishing || host.isDestroyed || !refresh.canCancel || confirmation?.isShowing == true) return
        confirmation = GlassDialog.show(host, "停止刷新？", message = "保留刷新前的数据。",
            positive = "确认", negative = null, positiveColor = R.color.countdown_next,
            onPositive = { if (refresh.cancel()) action.isEnabled = false },
            onDismissed = { confirmation = null })
    }

    fun retheme(t: Float, from: Boolean, to: Boolean) {
        theme = Triple(t, from, to)
        label.setTextColor(palette.color(R.color.on_surface, t, from, to)); symbol.setTextColor(palette.color(tone, t, from, to))
        action.setTextColor(palette.color(R.color.accent, t, from, to))
        progress.indeterminateTintList = ColorStateList.valueOf(palette.color(tone, t, from, to))
        (material as? com.qmdeve.liquidglass.widget.LiquidGlassView)?.let {
            GlassMaterial.rethemeDockButton(it, palette.color(R.color.app_bg, t, from, to), t, from, to)
        }
    }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); syncOverlayLayout() }
    override fun onDetachedFromWindow() {
        removeCallbacks(hide); appearanceMotion.reset(); overlayLayout?.removeFeedback(this); overlayLayout = null
        confirmation?.let(GlassDialog::dismiss)
        confirmation = null
        AnchoredTouch.handoff(body)
        super.onDetachedFromWindow()
    }
    private fun dp(n: Int) = Glass.dp(context, n)
}
