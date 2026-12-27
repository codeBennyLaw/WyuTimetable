package cn.wyu.timetable.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewGroup
import android.widget.ImageView
import cn.wyu.timetable.R
import cn.wyu.timetable.ui.dialog.DialogButtonScene
import cn.wyu.timetable.ui.dialog.DialogFrostedColumn
import cn.wyu.timetable.ui.dialog.setOnDialogClickListener
import com.qmdeve.liquidglass.GlassSource
import com.qmdeve.liquidglass.widget.LiquidGlassView

/** 与日程“今天”共用尺寸、材质、按压和底栏定位的图标操作按钮。 */
internal class DockRefreshButton(context: Context, description: String, iconResource: Int = R.drawable.ic_refresh,
    dialogAction: Boolean = false, private val refreshControl: Boolean = false, compact: Boolean = false,
    floating: Boolean = true, action: () -> Unit) : DockActionHost(context, floating), GlassSource {
    private val button = Glass.dockButton(context, cornerDp = if (compact) 24 else 30)
    private val icon = ImageView(context).apply {
        setImageResource(iconResource); scaleType = ImageView.ScaleType.CENTER_INSIDE
        val inset = Glass.dp(context, if (compact) 13 else 17); setPadding(inset, inset, inset, inset)
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        imageTintList = ColorStateList.valueOf(GlassMaterial.floatingLabelColor(context))
    }
    private val pull = GlassMaterial.dockActionPull(button, raiseThrough = this)
    private val palette = ThemePalette(context)
    private var nightFraction = GlassMaterial.controlNightFraction(context)
    private var dialogScene: DialogScene? = null
    private var disabledFraction = 0f
    private var availabilityAnimator: android.animation.ValueAnimator? = null

    init {
        addView(button, LayoutParams(-1, -1)); button.addView(icon, LayoutParams(-1, -1))
        button.contentDescription = description
        val click: (android.view.View) -> Unit = {
            if (!blockedByRefresh() && button.isEnabled) {
                button.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY); action()
            }
        }
        if (dialogAction) button.setOnDialogClickListener(click) else button.setOnClickListener(click)
        AnchoredTouch.install(button, cornerDp = if (compact) 24 else 30, pull = pull, onMotion = { speed ->
            (button as? LiquidGlassView)?.let {
                val tier = if (dialogScene == null) GlassMaterial.Tier.BASE else GlassMaterial.Tier.ACCENT
                GlassMaterial.applyInteractiveMotion(it, tier, context, speed)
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

    fun bindDialogSurface(surface: DialogFrostedColumn) {
        val panelColor = context.getColor(R.color.dialog_surface) or Color.BLACK
        dialogScene = DialogScene(surface, panelColor)
        (button as? LiquidGlassView)?.let {
            GlassMaterial.applyInteractive(it, GlassMaterial.Tier.ACCENT, context, cornerDp = 24)
            it.setBlurRadius(0f)
            it.setSampleBackgroundColor(panelColor)
        }
        Glass.bind(button, this)
    }

    fun setSamplingEnabled(enabled: Boolean) {
        (button as? LiquidGlassView)?.setSamplingEnabled(enabled)
    }

    override fun drawGlassSource(canvas: Canvas) {
        val scene = dialogScene ?: return
        canvas.drawColor(scene.panelColor)
        DialogButtonScene.drawBelow(canvas, scene.surface, this, scene.transform, scene.step)
    }

    override fun getGlassSourceRevision(): Long = dialogScene?.surface?.samplingRevision ?: -1L

    private class DialogScene(val surface: DialogFrostedColumn, val panelColor: Int) {
        val transform = Matrix()
        val step = Matrix()
    }
    fun describe(value: String) { button.contentDescription = value }

    fun resetInteraction() {
        AnchoredTouch.handoff(button)
    }

    fun setBusy(busy: Boolean) {
        if (button.isEnabled == !busy) return
        button.isEnabled = !busy
        availabilityAnimator?.cancel()
        availabilityAnimator = null
        val target = if (busy) 1f else 0f
        if (isAttachedToWindow && isShown && android.animation.ValueAnimator.areAnimatorsEnabled()) {
            availabilityAnimator = android.animation.ValueAnimator.ofFloat(disabledFraction, target).apply {
                duration = MotionTiming.duration(150)
                addUpdateListener { disabledFraction = it.animatedValue as Float; updateIconOpacity() }
                start()
            }
        } else { disabledFraction = target; updateIconOpacity() }
        if (busy) AnchoredTouch.handoff(button)
    }

    private fun updateIconOpacity() {
        val disabled = .35f + .11f * (1f - nightFraction)
        icon.alpha = 1f - disabledFraction * (1f - disabled)
    }

    override fun onDetachedFromWindow() {
        availabilityAnimator?.cancel(); availabilityAnimator = null
        disabledFraction = if (button.isEnabled) 0f else 1f
        updateIconOpacity()
        super.onDetachedFromWindow()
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
        nightFraction = (if (from) 1f - fraction else 0f) + (if (to) fraction else 0f)
        icon.imageTintList = ColorStateList.valueOf(GlassMaterial.floatingLabelColor(context, nightFraction))
        updateIconOpacity()
        (button as? LiquidGlassView)?.let {
            GlassMaterial.rethemeDockButton(it, palette.color(R.color.app_bg, fraction, from, to), fraction, from, to)
        }
    }
}
