package cn.wyu.timetable.ui

import android.content.Context
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.TextView
import cn.wyu.timetable.R
import com.qmdeve.liquidglass.widget.LiquidGlassView

/** 筛选入口的可见胶囊即点击范围，保留 48dp 高度并约束长学期名。 */
internal class AcademicFilterChip(context: Context, source: ViewGroup, size: Int = 14,
    action: () -> Unit) : AcademicGlassPanel(context, source, 24) {
    private val palette = ThemePalette(context)
    private val label = TextView(context).apply {
        textSize = size.toFloat(); gravity = Gravity.CENTER_VERTICAL
        maxLines = 1; ellipsize = TextUtils.TruncateAt.END
        minHeight = Glass.dp(context, 48)
        setPadding(Glass.dp(context, 12), 0, Glass.dp(context, 12), 0)
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    var text: CharSequence
        get() = label.text
        set(value) { label.text = value }

    init {
        addView(label, LayoutParams(-1, -2))
        isFocusable = true
        accessibilityDelegate = object : View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = android.widget.Button::class.java.name
            }
        }
        (material as? LiquidGlassView)?.let {
            GlassMaterial.applyInteractive(it, GlassMaterial.Tier.ACCENT, context, 24)
        }
        setOnDialogClickListener {
            performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY); action()
        }
        AnchoredTouch.install(this, cornerDp = 24)
    }

    fun retheme(t: Float, from: Boolean, to: Boolean) {
        rethemePanel(t, from, to)
        label.setTextColor(palette.color(R.color.accent, t, from, to))
        (material as? LiquidGlassView)?.let {
            GlassMaterial.rethemeDockButton(it, palette.color(R.color.app_bg, t, from, to), t, from, to)
        }
    }
}
