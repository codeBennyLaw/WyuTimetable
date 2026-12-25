package cn.wyu.timetable.ui.feedback

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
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
import cn.wyu.timetable.ui.academic.DataValueText
import cn.wyu.timetable.ui.setAppTextSize
import com.qmdeve.liquidglass.widget.LiquidGlassView

/** 显示时挂载到主窗口，跨标签页保留任务进度和结果，完成后自动收起。 */
internal class RefreshFeedback(context: Context, source: ViewGroup) : FrameLayout(context) {
    internal var onHidden: (() -> Unit)? = null
    internal val isHiding: Boolean get() = appearanceMotion.isHiding
    private val material = Glass.notice(context)
    private val label = DataValueText(context).apply { setAppTextSize(14f); maxLines = 3 }
    private val action = TextView(context).apply {
        text = "查看"
        setAppTextSize(14f)
        gravity = Gravity.CENTER
        includeFontPadding = false
        setPadding(dp(8), 0, dp(8), 0)
        visibility = GONE
    }
    // 确认窗口由用户和 Activity 管理，不随通知退场或移出宿主而关闭。
    private var confirmation: Dialog? = null
    private val indicator = FeedbackIndicator(context)
    private val palette = ThemePalette(context)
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
        indicator.clear()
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
            if (visibility == VISIBLE && indicator.isSpinning) hideImmediately()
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
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = resources.getDimensionPixelSize(R.dimen.notice_min_height)
        addView(indicator, LinearLayout.LayoutParams(dp(22), dp(24)))
        // 留白跟随正文，按钮占满整行，切换操作时不会撑高单行通知。
        addView(label, LinearLayout.LayoutParams(-2, -2, 1f).apply {
            marginStart = dp(10)
            topMargin = dp(8)
            bottomMargin = dp(8)
        })
        addView(action, LinearLayout.LayoutParams(-2, LayoutParams.MATCH_PARENT))
    }
    private val body = object : FrameLayout(context) {
        override fun dispatchTouchEvent(event: MotionEvent): Boolean =
            isHiding || super.dispatchTouchEvent(event)

        override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
            super.onLayout(changed, left, top, right, bottom)
            if (changed) {
                // 玻璃先完成尺寸更新，再按新高度设置胶囊，避免被旧高度限制。
                val radius = minOf(width, height) / 2f
                if (material is LiquidGlassView) material.setCornerRadius(radius)
                else (material.background as GradientDrawable).cornerRadius = radius
            }
        }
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
        AnchoredTouch.install(body, cornerDp = null, onMotion = { speed ->
            (material as? LiquidGlassView)?.let { GlassMaterial.applyDockDropletRefraction(it, context, speed) }
        })
        Glass.bind(material, source)
        accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
        val night = Glass.isNight(context)
        retheme(1f, night, night)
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
        val notice = FeedbackMessage(message, busy, mark, shortMessage, autoDismissMillis, action, cancelRefresh, updateInPlace, afterHidden)
        val activity = context as? cn.wyu.timetable.MainActivity
        if (activity != null) activity.showRefreshFeedback(this, notice) else present(notice)
    }
    internal fun present(notice: FeedbackMessage, fromProgress: Boolean = false) {
        val busy = notice.busy
        val previousLabel = label.text.takeIf { isShown && it.isNotEmpty() }
        visibility = VISIBLE
        appearanceMotion.show()
        syncOverlayLayout()
        label.show(notice.label, previousLabel)
        val cancellation = notice.cancelRefresh?.takeIf { busy && it.canCancel }
        action.visibility = if (notice.action != null || cancellation != null) VISIBLE else GONE
        action.isEnabled = true
        action.text = if (cancellation == null) "查看" else "×"
        action.setAppTextSize(if (cancellation == null) 14f else 24f)
        action.minWidth = if (cancellation == null) 0 else dp(48)
        action.contentDescription = if (cancellation == null) null else "取消刷新"
        contentRow.setPaddingRelative(dp(14), 0, dp(if (cancellation == null) 14 else 4), 0)
        action.setOnClickListener(null)
        if (cancellation != null) action.setOnDialogClickListener { confirmCancellation(cancellation) }
        else notice.action?.let { callback ->
            action.setOnClickListener { dismissForReplacement(); callback() }
        }
        contentDescription = if (action.visibility == VISIBLE) null else notice.text
        if (fromProgress) indicator.show(FeedbackMark.PROGRESS, animate = false)
        indicator.show(if (busy) FeedbackMark.PROGRESS else notice.mark)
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
        label.setTextColor(palette.color(R.color.on_surface, t, from, to))
        action.setTextColor(palette.color(R.color.accent, t, from, to))
        indicator.retheme(t, from, to)
        val night = (if (from) 1f - t else 0f) + (if (to) t else 0f)
        Glass.rethemeNotice(material, palette.color(R.color.app_bg, t, from, to),
            palette.color(R.color.grid_line, t, from, to), night)
    }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); syncOverlayLayout() }
    override fun onDetachedFromWindow() {
        removeCallbacks(hide); appearanceMotion.reset(); overlayLayout?.removeFeedback(this); overlayLayout = null
        AnchoredTouch.handoff(body)
        super.onDetachedFromWindow()
    }
    private fun dp(n: Int) = Glass.dp(context, n)
}
