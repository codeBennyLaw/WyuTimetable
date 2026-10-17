package cn.wyu.timetable.ui

import android.content.Context
import android.graphics.Rect
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.view.Gravity
import android.view.TouchDelegate
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import cn.wyu.timetable.R

/** 胶囊外保留透明触摸区域，紧凑的视觉尺寸与日程标签一致。 */
internal class AgendaTagChip(
    context: Context,
    value: String,
    color: Int,
    checked: Boolean = false,
    onSelect: (() -> Unit)? = null,
    action: Action? = null,
    onAction: (() -> Unit)? = null,
    textSizeSp: Float = 11f
) : FrameLayout(context) {
    enum class Action { REMOVE, DELETE }
    init {
        minimumHeight = Glass.dp(context, 48)
        val capsule = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = RippleDrawable(ColorStateList.valueOf(context.getColor(R.color.row_ripple)),
                AgendaBadge.surface(context, color).apply {
                    if (checked) setColor(android.graphics.Color.argb(76, android.graphics.Color.red(color),
                        android.graphics.Color.green(color), android.graphics.Color.blue(color)))
                }, AgendaBadge.surface(context, android.graphics.Color.WHITE))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val label = AgendaBadge.label(context, if (checked) "✓ $value" else value, color).apply {
            textSize = textSizeSp
            maxWidth = (resources.displayMetrics.widthPixels * 0.92f).toInt() - Glass.dp(context, 120)
            if (onSelect != null) minimumWidth = (kotlin.math.ceil(paint.measureText("✓ $value")).toInt() +
                paddingLeft + paddingRight).coerceAtMost(maxWidth)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        capsule.addView(label)
        var control: View? = null
        if (action != null && onAction != null) {
            control = ImageView(context).apply {
                setImageResource(if (action == Action.REMOVE) R.drawable.ic_tag_remove else R.drawable.ic_tag_delete)
                imageTintList = ColorStateList.valueOf(if (action == Action.DELETE)
                    context.getColor(R.color.on_surface_muted) else color)
                setPadding(Glass.dp(context, 7), Glass.dp(context, 4), Glass.dp(context, 7), Glass.dp(context, 4))
                background = RippleDrawable(ColorStateList.valueOf(context.getColor(R.color.row_ripple)),
                    null, AgendaBadge.surface(context, android.graphics.Color.WHITE))
                contentDescription = if (action == Action.REMOVE) "从本次日程移除标签 $value" else "从标签库删除标签 $value"
                isFocusable = true
                setOnClickListener {
                    performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
                    onAction()
                }
            }
            capsule.addView(control, LinearLayout.LayoutParams(Glass.dp(context, 32), Glass.dp(context, 24)))
        }
        addView(capsule, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER_VERTICAL))
        contentDescription = if (onSelect != null) "${if (checked) "取消选择" else "选择"}标签 $value" else "标签 $value"
        isSelected = checked
        if (onSelect != null) {
            isFocusable = true
            setOnClickListener {
                performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
                onSelect()
            }
        }
        val target = control
        if (target != null) addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            val bounds = Rect()
            target.getDrawingRect(bounds)
            offsetDescendantRectToMyCoords(target, bounds)
            bounds.top = 0; bounds.bottom = height
            // 限制在操作区，避免放大删除区域后抢走标签选择点击。
            touchDelegate = TouchDelegate(bounds, target)
        }
    }
}
