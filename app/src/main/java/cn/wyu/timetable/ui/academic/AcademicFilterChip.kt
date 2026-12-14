package cn.wyu.timetable.ui.academic

import android.content.Context
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import cn.wyu.timetable.R
import cn.wyu.timetable.ui.AnchoredTouch
import cn.wyu.timetable.ui.Glass
import cn.wyu.timetable.ui.GlassMaterial
import cn.wyu.timetable.ui.ThemePalette
import cn.wyu.timetable.ui.dialog.setOnDialogClickListener
import cn.wyu.timetable.ui.setAppTextSize
import com.qmdeve.liquidglass.widget.LiquidGlassView

/** 紧凑筛选入口；玻璃、触摸光感与点击范围均限制在胶囊内。 */
internal class AcademicFilterChip(context: Context, source: ViewGroup, size: Int = 14,
    private val fixedWidthDp: Int? = null, private val glass: Boolean = true,
    alignEnd: Boolean = false, raiseThrough: View? = null, action: () -> Unit) : FrameLayout(context) {
    private val material = if (glass) Glass.surface(context, 18) else null
    private val palette = ThemePalette(context)
    private val label = TextView(context).apply {
        setAppTextSize(size.toFloat()); gravity = Gravity.CENTER_VERTICAL or if (alignEnd) Gravity.END else Gravity.START
        maxLines = 1; ellipsize = TextUtils.TruncateAt.END
        minHeight = Glass.dp(context, 36)
        setPaddingRelative(Glass.dp(context, if (glass) 10 else 12), Glass.dp(context, if (glass) 0 else 8),
            Glass.dp(context, 10), Glass.dp(context, if (glass) 0 else 8))
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private var targetText: CharSequence = ""
    private var textAnimator: android.animation.ValueAnimator? = null
    var text: CharSequence
        get() = targetText
        set(value) = updateText(value, animate = true)

    fun updateText(value: CharSequence, animate: Boolean) {
        if (TextUtils.equals(targetText, value)) return
        targetText = value
        val start = label.alpha
        val previous = textAnimator; textAnimator = null; previous?.cancel()
        if (!animate || !isLaidOut || !isShown || label.text.isEmpty() || !android.animation.ValueAnimator.areAnimatorsEnabled()) {
            finishText(); return
        }
        var swapped = false
        textAnimator = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 180L
            addUpdateListener {
                val t = it.animatedValue as Float
                if (t < .4f) label.alpha = start * (1f - t / .4f)
                else {
                    if (!swapped) { updateLabel(); swapped = true }
                    label.alpha = (t - .4f) / .6f
                }
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    if (textAnimator === animation) { textAnimator = null; updateLabel(); label.alpha = 1f }
                }
            })
            start()
        }
    }

    private fun updateLabel() { label.text = targetText; label.requestLayout(); requestLayout() }
    fun finishText() {
        val previous = textAnimator; textAnimator = null; previous?.cancel()
        if (!TextUtils.equals(label.text, targetText)) updateLabel()
        label.alpha = 1f
    }

    init {
        material?.let { addView(it, LayoutParams(-1, -1)) }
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
        if (glass) Glass.clipToRoundedSurface(this, 18)
        else background = ContextCompat.getDrawable(context, R.drawable.glow_row)
        material?.let { Glass.bind(it, source) }
        setOnDialogClickListener {
            performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY); action()
        }
        if (glass) AnchoredTouch.install(this, cornerDp = 18,
            pull = GlassMaterial.dockPull(this, reflectionView = requireNotNull(material), raiseThrough = raiseThrough))
        else AnchoredTouch.installGlow(this)
    }

    fun fitsLabel(value: String, availableWidth: Int): Boolean {
        val width = minOf(fixedWidthDp?.let { Glass.dp(context, it) } ?: availableWidth, availableWidth)
        return label.paint.measureText(value) <= (width - label.compoundPaddingLeft - label.compoundPaddingRight).coerceAtLeast(0)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        // 由文字确定紧凑尺寸；装饰玻璃不能把短标签撑成上一轮的宽度。
        label.measure(widthMeasureSpec, heightMeasureSpec)
        setMeasuredDimension(resolveSize(fixedWidthDp?.let { Glass.dp(context, it) } ?: label.measuredWidth, widthMeasureSpec),
            resolveSize(label.measuredHeight, heightMeasureSpec))
        val exactWidth = MeasureSpec.makeMeasureSpec(measuredWidth, MeasureSpec.EXACTLY)
        val exactHeight = MeasureSpec.makeMeasureSpec(measuredHeight, MeasureSpec.EXACTLY)
        material?.measure(exactWidth, exactHeight); label.measure(exactWidth, exactHeight)
    }

    override fun onDetachedFromWindow() { finishText(); super.onDetachedFromWindow() }

    fun retheme(t: Float, from: Boolean, to: Boolean) {
        label.setTextColor(palette.color(R.color.accent, t, from, to))
        (material as? LiquidGlassView)?.let {
            GlassMaterial.rethemeDockButton(it, palette.color(R.color.app_bg, t, from, to), t, from, to)
        } ?: (material?.background as? android.graphics.drawable.GradientDrawable)?.setColor(palette.color(R.color.surface, t, from, to))
    }
}
