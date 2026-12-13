package cn.wyu.timetable.ui.agenda

import android.animation.ValueAnimator
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import cn.wyu.timetable.R
import cn.wyu.timetable.ui.AgendaBadge
import cn.wyu.timetable.ui.Glass
import cn.wyu.timetable.ui.dialog.setOnDialogClickListener
import cn.wyu.timetable.ui.dialog.setOnDialogLongClickListener
import cn.wyu.timetable.ui.setAppTextSize

/** 胶囊保留 48dp 触摸区域；勾与锁共用固定位置，切换时不挤动文字。 */
internal class AgendaTagChip(
    context: Context,
    private val value: String,
    private val color: Int,
    checked: Boolean = false,
    onSelect: (() -> Unit)? = null,
    textSizeSp: Float = 11f,
    private val checkable: Boolean = true,
    unavailableReason: String? = null,
    onLongPress: (() -> Unit)? = null
) : FrameLayout(context) {
    private val backdrop = ColorUtils.compositeColors(
        context.getColor(R.color.dialog_surface), context.getColor(R.color.app_bg))
    private val surface = AgendaBadge.surface(context, color)
    private val label = AgendaBadge.label(context, value, color).apply {
        setAppTextSize(textSizeSp)
        maxWidth = (resources.displayMetrics.widthPixels * .92f).toInt() - Glass.dp(context, 100)
    }
    private val icon = StateIcon(context)
    private var animator: ValueAnimator? = null
    private var selectedFraction = 0f
    private var lockedFraction = 0f
    private var checkedState = checked
    private var reason: String? = unavailableReason

    init {
        minimumHeight = Glass.dp(context, 48)
        minimumWidth = Glass.dp(context, 48)
        val capsule = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = RippleDrawable(ColorStateList.valueOf(context.getColor(R.color.row_ripple)),
                surface, AgendaBadge.surface(context, Color.WHITE))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            if (checkable) {
                setPadding(Glass.dp(context, 7), 0, 0, 0)
                addView(icon, LinearLayout.LayoutParams(Glass.dp(context, 16), Glass.dp(context, 22)))
            }
            addView(label)
        }
        addView(capsule, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER_VERTICAL))
        isFocusable = onSelect != null
        accessibilityDelegate = object : View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = if (checkable) "android.widget.CheckBox" else "android.widget.Button"
                info.isCheckable = checkable
                info.isChecked = checkedState
            }
        }
        if (onSelect != null) setOnDialogClickListener {
            if (isEnabled) {
                performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
                onSelect()
            }
        }
        if (onLongPress != null) {
            setOnDialogLongClickListener { onLongPress(); true }
            ViewCompat.replaceAccessibilityAction(this, AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_LONG_CLICK,
                "删除标签 $value") { _, _ -> performLongClick() }
        }
        updateState(checked, unavailableReason, animate = false)
    }

    fun updateState(checked: Boolean, unavailableReason: String?, animate: Boolean = true) {
        val changed = checkedState != checked || reason != unavailableReason
        checkedState = checked
        reason = unavailableReason
        isSelected = checked
        isEnabled = unavailableReason == null
        contentDescription = when {
            unavailableReason != null -> "标签 $value，不可选，$unavailableReason"
            !checkable -> "标签 $value"
            else -> "${if (checked) "取消选择" else "选择"}标签 $value"
        }
        val targetSelected = if (checked) 1f else 0f
        val targetLocked = if (isEnabled) 0f else 1f
        if (!changed && animate) return
        animator?.cancel()
        if (!animate || !isLaidOut || !ValueAnimator.areAnimatorsEnabled()) {
            paintState(targetSelected, targetLocked)
            return
        }
        val fromSelected = selectedFraction
        val fromLocked = lockedFraction
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 200L
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                val progress = it.animatedValue as Float
                paintState(fromSelected + (targetSelected - fromSelected) * progress,
                    fromLocked + (targetLocked - fromLocked) * progress)
            }
            start()
        }
    }

    private fun paintState(selected: Float, locked: Float) {
        selectedFraction = selected
        lockedFraction = locked
        val tone = ColorUtils.blendARGB(color, context.getColor(R.color.on_surface_muted), locked)
        val fillAlpha = ((44 + 32 * selected) * (1 - locked) + 12 * locked).toInt()
        val foreground = AgendaBadge.readableText(tone, backdrop, fillAlpha)
        label.setTextColor(foreground)
        surface.setColor(ColorUtils.setAlphaComponent(tone, fillAlpha))
        surface.setStroke(Glass.dp(context, 1), ColorUtils.setAlphaComponent(tone, (92 - 48 * locked).toInt()))
        icon.tone = foreground
        icon.check = selected * (1 - locked)
        icon.lock = locked
        icon.invalidate()
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        animator = null
        paintState(if (checkedState) 1f else 0f, if (reason == null) 0f else 1f)
        super.onDetachedFromWindow()
    }

    private class StateIcon(context: Context) : View(context) {
        var tone = 0
        var check = 0f
        var lock = 0f
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = 1.6f
            strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
        }
        private val tick = Path().apply { moveTo(3f, 8f); lineTo(6.5f, 11.5f); lineTo(13f, 4.5f) }
        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val save = canvas.save()
            canvas.translate(width / 2f, height / 2f)
            val unit = Glass.dp(context, 16) / 16f
            canvas.scale(unit, unit)
            canvas.translate(-8f, -8f)
            paint.color = tone
            if (check > 0f) {
                val mark = canvas.save()
                canvas.scale(.75f + .25f * check, .75f + .25f * check, 8f, 8f)
                paint.alpha = (255 * check).toInt()
                canvas.drawPath(tick, paint)
                canvas.restoreToCount(mark)
            }
            if (lock > 0f) {
                paint.alpha = (255 * lock).toInt()
                canvas.drawRoundRect(3.5f, 7f, 12.5f, 14f, 1.5f, 1.5f, paint)
                canvas.drawArc(5f, 1.5f, 11f, 10f, 180f, 180f, false, paint)
            }
            canvas.restoreToCount(save)
        }
    }
}
