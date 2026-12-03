package cn.wyu.timetable.ui

import android.content.Context
import android.content.res.ColorStateList
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewGroup
import android.widget.ImageView
import cn.wyu.timetable.R
import cn.wyu.timetable.ui.dialog.setOnDialogClickListener

/** 与日程“今天”共用尺寸、材质、按压和底栏定位的图标操作按钮。 */
internal class DockRefreshButton(context: Context, description: String, iconResource: Int = R.drawable.ic_refresh,
    dialogAction: Boolean = false, private val refreshControl: Boolean = false, action: () -> Unit) : DockActionHost(context) {
    private val button = Glass.dockButton(context)
    private val icon = ImageView(context).apply {
        setImageResource(iconResource); scaleType = ImageView.ScaleType.CENTER_INSIDE
        val inset = Glass.dp(context, 17); setPadding(inset, inset, inset, inset)
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        imageTintList = ColorStateList.valueOf(GlassMaterial.floatingLabelColor(context))
    }
    private val pull = GlassMaterial.AnchoredPull(button, maxStretch = .06f, pressSwell = .085f,
        damping = .58f, maxDragDp = 6f)
    private val palette = ThemePalette(context)

    init {
        clipChildren = false; clipToPadding = false
        addView(button, LayoutParams(-1, -1)); button.addView(icon, LayoutParams(-1, -1))
        button.contentDescription = description
        val click: (android.view.View) -> Unit = {
            if (!blockedByRefresh() && button.isEnabled) {
                button.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY); action()
            }
        }
        if (dialogAction) button.setOnDialogClickListener(click) else button.setOnClickListener(click)
        AnchoredTouch.install(button, cornerDp = 30, pull = pull, onMotion = { speed ->
            (button as? com.qmdeve.liquidglass.widget.LiquidGlassView)?.let {
                GlassMaterial.applyInteractiveMotion(it, GlassMaterial.Tier.BASE, context, speed)
            }
        })
        blockedByRefresh()
    }

    private fun blockedByRefresh(): Boolean {
        if (!refreshControl || !cn.wyu.timetable.AppCore.syncEngine.isRunning) return false
        setBusy(true)
        return true
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean =
        if (event.actionMasked == MotionEvent.ACTION_DOWN && blockedByRefresh()) true
        else super.dispatchTouchEvent(event)

    fun bind(source: ViewGroup) = Glass.bind(button, source)
    fun describe(value: String) { button.contentDescription = value }
    fun setBusy(busy: Boolean) {
        if (button.isEnabled == !busy) return
        button.isEnabled = !busy
        icon.alpha = if (busy) .35f else 1f
        if (busy) AnchoredTouch.handoff(button)
    }

    fun alignWithDock(placement: DockPlacement, level: Int = 0) {
        layoutParams = (layoutParams as LayoutParams).apply {
            gravity = Gravity.BOTTOM or Gravity.END
            bottomMargin = placement.actionBottomMargin + level * Glass.dp(context, 72)
            leftMargin = if (placement.rtl) placement.actionEndMargin else 0
            rightMargin = if (placement.rtl) 0 else placement.actionEndMargin
        }
    }

    fun retheme(fraction: Float, from: Boolean, to: Boolean) {
        val night = (if (from) 1f - fraction else 0f) + (if (to) fraction else 0f)
        icon.imageTintList = ColorStateList.valueOf(GlassMaterial.floatingLabelColor(context, night))
        (button as? com.qmdeve.liquidglass.widget.LiquidGlassView)?.let {
            GlassMaterial.rethemeDockButton(it, palette.color(R.color.app_bg, fraction, from, to), fraction, from, to)
        }
    }
}
