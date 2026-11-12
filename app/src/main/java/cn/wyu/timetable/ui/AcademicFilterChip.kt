package cn.wyu.timetable.ui

import android.content.Context
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.TextView
import android.widget.FrameLayout
import cn.wyu.timetable.R
import com.qmdeve.liquidglass.widget.LiquidGlassView

/** 紧凑筛选入口；玻璃、触摸光感与点击范围均限制在胶囊内。 */
internal class AcademicFilterChip(context: Context, source: ViewGroup, size: Int = 14,
    action: () -> Unit) : FrameLayout(context) {
    private val material = Glass.surface(context, 18)
    private val palette = ThemePalette(context)
    private val label = TextView(context).apply {
        textSize = size.toFloat(); gravity = Gravity.CENTER_VERTICAL
        maxLines = 1; ellipsize = TextUtils.TruncateAt.END
        minHeight = Glass.dp(context, 36)
        setPadding(Glass.dp(context, 10), 0, Glass.dp(context, 10), 0)
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    var text: CharSequence
        get() = label.text
        set(value) {
            if (TextUtils.equals(label.text, value)) return
            label.text = value
            // 文字层最后按精确宽度绘制，文本变化时需主动重测外层胶囊。
            label.requestLayout(); requestLayout()
        }

    init {
        addView(material, LayoutParams(-1, -1))
        addView(label, LayoutParams(-1, -2))
        isFocusable = true
        accessibilityDelegate = object : View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = android.widget.Button::class.java.name
            }
        }
        (material as? LiquidGlassView)?.let {
            GlassMaterial.applyInteractive(it, GlassMaterial.Tier.ACCENT, context, 18)
            it.setBlurRadius(0f)
        }
        Glass.clipToRoundedSurface(this, 18)
        Glass.bind(material, source)
        setOnDialogClickListener {
            performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY); action()
        }
        AnchoredTouch.install(this, cornerDp = 18, pull = GlassMaterial.AnchoredPull(this,
            maxStretch = .01f, pressSwell = .02f, maxDragDp = 2f))
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        // 由文字确定紧凑尺寸；装饰玻璃不能把短标签撑成上一轮的宽度。
        label.measure(widthMeasureSpec, heightMeasureSpec)
        setMeasuredDimension(resolveSize(label.measuredWidth, widthMeasureSpec),
            resolveSize(label.measuredHeight, heightMeasureSpec))
        val exactWidth = MeasureSpec.makeMeasureSpec(measuredWidth, MeasureSpec.EXACTLY)
        val exactHeight = MeasureSpec.makeMeasureSpec(measuredHeight, MeasureSpec.EXACTLY)
        material.measure(exactWidth, exactHeight); label.measure(exactWidth, exactHeight)
    }

    fun retheme(t: Float, from: Boolean, to: Boolean) {
        label.setTextColor(palette.color(R.color.accent, t, from, to))
        (material as? LiquidGlassView)?.let {
            GlassMaterial.rethemeDockButton(it, palette.color(R.color.app_bg, t, from, to), t, from, to)
        } ?: (material.background as? android.graphics.drawable.GradientDrawable)?.setColor(palette.color(R.color.surface, t, from, to))
    }
}
