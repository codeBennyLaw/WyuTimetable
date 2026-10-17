package cn.wyu.timetable.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import cn.wyu.timetable.R

/** 表单与选择器共用胶囊，保留 48dp 触摸区域；选中用勾号，删除用长按。 */
internal class AgendaTagChip(
    context: Context,
    value: String,
    color: Int,
    checked: Boolean = false,
    onSelect: (() -> Unit)? = null,
    textSizeSp: Float = 11f,
    checkable: Boolean = true,
    unavailableReason: String? = null,
    onLongPress: (() -> Unit)? = null
) : FrameLayout(context) {
    init {
        minimumHeight = Glass.dp(context, 48)
        minimumWidth = Glass.dp(context, 48)
        val available = unavailableReason == null
        val tone = if (available) color else context.getColor(R.color.on_surface_muted)
        val capsule = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = RippleDrawable(ColorStateList.valueOf(context.getColor(R.color.row_ripple)),
                AgendaBadge.surface(context, tone).apply {
                    if (checked) setColor(Color.argb(76, Color.red(tone), Color.green(tone), Color.blue(tone)))
                    if (!available) {
                        setColor(Color.argb(14, Color.red(tone), Color.green(tone), Color.blue(tone)))
                        setStroke(Glass.dp(context, 1), Color.argb(44, Color.red(tone), Color.green(tone), Color.blue(tone)))
                    }
                }, AgendaBadge.surface(context, Color.WHITE))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }
        capsule.addView(AgendaBadge.label(context, when {
            !available -> "$value · 不可选"
            checked -> "✓ $value"
            else -> value
        }, tone).apply {
            textSize = textSizeSp
            maxWidth = (resources.displayMetrics.widthPixels * .92f).toInt() - Glass.dp(context, 80)
            if (checkable && available) minimumWidth =
                (kotlin.math.ceil(paint.measureText("✓ $value")).toInt() + paddingLeft + paddingRight).coerceAtMost(maxWidth)
        })
        addView(capsule, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER_VERTICAL))
        contentDescription = when {
            !available -> "标签 $value，不可选，$unavailableReason"
            !checkable -> "标签 $value"
            else -> "${if (checked) "取消选择" else "选择"}标签 $value"
        }
        isSelected = checked
        isEnabled = available
        isFocusable = onSelect != null
        accessibilityDelegate = object : View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = if (checkable) "android.widget.CheckBox" else "android.widget.Button"
                info.isCheckable = checkable
                info.isChecked = checked
            }
        }
        if (onSelect != null) setOnClickListener {
            if (isEnabled) {
                performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
                onSelect()
            }
        }
        if (onLongPress != null) {
            setOnLongClickListener { onLongPress(); true }
            ViewCompat.replaceAccessibilityAction(this, AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_LONG_CLICK,
                "删除标签 $value") { _, _ -> onLongPress(); true }
        }
    }
}
