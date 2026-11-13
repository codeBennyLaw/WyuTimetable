package cn.wyu.timetable.ui

import android.content.Context
import android.content.res.ColorStateList
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import cn.wyu.timetable.R

/** 贴近刷新入口的短时状态胶囊；后台任务持续时保留进度，完成后自动收起。 */
internal class RefreshFeedback(context: Context, source: ViewGroup) : FrameLayout(context) {
    private val material = Glass.surface(context, 20)
    private val label = TextView(context).apply { textSize = 14f; maxLines = 3 }
    private val progress = ProgressBar(context).apply { isIndeterminate = true }
    private val symbol = TextView(context).apply { textSize = 19f; gravity = Gravity.CENTER }
    private val palette = ThemePalette(context)
    private var tone = R.color.accent
    private var theme = Triple(1f, Glass.isNight(context), Glass.isNight(context))
    private var overlayLayout: FeedbackOverlayLayout? = null
    internal var overlayOffset = 0f
        private set
    private var pageOffset = 0f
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
    private val hide = Runnable {
        if (android.animation.ValueAnimator.areAnimatorsEnabled()) animate().alpha(0f).setDuration(160L).withEndAction { visibility = GONE; syncOverlayLayout() }.start()
        else { visibility = GONE; syncOverlayLayout() }
    }
    private val contentRow = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL; setPadding(dp(14), dp(11), dp(14), dp(11))
        addView(progress, LinearLayout.LayoutParams(dp(22), dp(22)))
        addView(symbol, LinearLayout.LayoutParams(dp(22), dp(24)))
        addView(label, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(10) })
    }
    init {
        visibility = GONE
        addView(material, LayoutParams(-1, -1))
        addView(contentRow, LayoutParams(-2, -2))
        Glass.bind(material, source); Glass.clipToRoundedSurface(this, 20)
        accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
    }
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        contentRow.measure(widthMeasureSpec, heightMeasureSpec)
        setMeasuredDimension(resolveSize(contentRow.measuredWidth, widthMeasureSpec), resolveSize(contentRow.measuredHeight, heightMeasureSpec))
        val width = MeasureSpec.makeMeasureSpec(measuredWidth, MeasureSpec.EXACTLY)
        val height = MeasureSpec.makeMeasureSpec(measuredHeight, MeasureSpec.EXACTLY)
        material.measure(width, height); contentRow.measure(width, height)
    }
    /** 状态条贴近底栏，横向给操作列留空间，不因排序或“本周”按钮增加垂直留白。 */
    internal fun alignWithDock(placement: DockPlacement) {
        val params = layoutParams as? LayoutParams ?: return
        val side = placement.actionEndMargin + placement.actionSize + dp(12)
        val left = if (placement.rtl) side else dp(20)
        val right = if (placement.rtl) dp(20) else side
        val bottom = placement.dockBottomMargin + maxOf(placement.dockHeight, dp(BottomPillBar.CAPSULE_HEIGHT_DP)) + dp(10)
        val gravity = Gravity.BOTTOM or Gravity.START
        if (params.leftMargin == left && params.rightMargin == right && params.bottomMargin == bottom && params.gravity == gravity) return
        layoutParams = params.apply { leftMargin = left; rightMargin = right; bottomMargin = bottom; this.gravity = gravity
            marginStart = if (placement.rtl) right else left; marginEnd = if (placement.rtl) left else right }
    }
    fun show(message: String, busy: Boolean, success: Boolean = true) {
        removeCallbacks(hide); animate().cancel(); alpha = 1f; visibility = VISIBLE
        syncOverlayLayout()
        label.text = message; contentDescription = message
        progress.visibility = if (busy) VISIBLE else GONE; symbol.visibility = if (busy) GONE else VISIBLE
        symbol.text = if (success) "✓" else "!"
        tone = if (busy) R.color.accent else if (success) R.color.countdown_live else R.color.countdown_next
        retheme(theme.first, theme.second, theme.third)
        if (!busy) postDelayed(hide, if (success) 1800 else 4200)
    }
    fun retheme(t: Float, from: Boolean, to: Boolean) {
        theme = Triple(t, from, to)
        label.setTextColor(palette.color(R.color.on_surface, t, from, to)); symbol.setTextColor(palette.color(tone, t, from, to))
        progress.indeterminateTintList = ColorStateList.valueOf(palette.color(tone, t, from, to))
        (material as? com.qmdeve.liquidglass.widget.LiquidGlassView)?.let {
            GlassMaterial.rethemeDockButton(it, palette.color(R.color.app_bg, t, from, to), t, from, to)
        }
    }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); syncOverlayLayout() }
    override fun onDetachedFromWindow() {
        removeCallbacks(hide); animate().cancel(); overlayLayout?.removeFeedback(this); overlayLayout = null
        super.onDetachedFromWindow()
    }
    private fun dp(n: Int) = Glass.dp(context, n)
}
