package cn.wyu.timetable.ui.academic

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextDirectionHeuristics
import android.text.TextUtils
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import androidx.appcompat.widget.AppCompatTextView
import androidx.core.widget.TextViewCompat
import androidx.core.view.doOnPreDraw

/** 交叠变化的文字，尺寸、点击范围和读屏文本以新值为准。 */
internal open class DataValueText(context: Context) : AppCompatTextView(context) {
    private var animation: ValueAnimator? = null
    private data class Glyphs(val layout: Layout, val alpha: Float)
    private var outgoing = emptyList<Glyphs>()
    private var unchanged: Layout? = null
    private var incoming: Layout? = null
    private var progress = 1f
    private var revision = 0
    internal val isTransitioning: Boolean get() = progress < 1f

    fun show(value: CharSequence, old: CharSequence?, delay: Long = 0, oldColor: Int = currentTextColor,
        numbersOnly: Boolean = false, duration: Long = cn.wyu.timetable.ui.MotionTiming.duration(170), onFrame: ((Float) -> Unit)? = null) {
        if (old != null && TextUtils.equals(text, value) && (isTransitioning || TextUtils.equals(old, value))) return
        val previousLayout = layout
        val carry = if (numbersOnly || outgoing.isEmpty() || !TextUtils.equals(text, old) || previousLayout == null) emptyList()
            else (outgoing.map { Glyphs(it.layout, it.alpha * (1f - progress)) } +
                Glyphs(makeLayout(text, previousLayout), progress)).filter { it.alpha > .01f }
                .sortedByDescending { it.alpha }.take(2)
        finish()
        if (!TextUtils.equals(text, value)) text = value
        if (old == null || TextUtils.equals(value, old) || !isAttachedToWindow ||
            !ValueAnimator.areAnimatorsEnabled()) {
            onFrame?.invoke(1f)
            return
        }
        progress = 0f
        val request = revision
        doOnPreDraw {
            if (revision != request) return@doOnPreDraw
            val target = layout
            if (!isShown || target == null || target.width <= 0) {
                finish()
                onFrame?.invoke(1f)
                return@doOnPreDraw
            }
            val numeric = if (numbersOnly) numericLayers(old, value) else null
            if (numeric != null) {
                unchanged = makeLayout(numeric.second, target)
                incoming = makeLayout(numeric.third, target)
            } else incoming = makeLayout(value, target)
            outgoing = carry.ifEmpty { listOf(Glyphs(makeLayout(numeric?.first ?: old, target, oldColor), 1f)) }
            val animator = ValueAnimator.ofFloat(0f, 1f).apply {
                startDelay = delay
                this.duration = duration
                interpolator = android.view.animation.DecelerateInterpolator(1.4f)
                addUpdateListener {
                    progress = it.animatedFraction
                    onFrame?.invoke(progress)
                    invalidate()
                }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        if (this@DataValueText.animation === animation) finish()
                    }
                })
            }
            animation = animator
            animator.start()
        }
        invalidate()
    }

    private fun numericLayers(old: CharSequence, value: CharSequence): Triple<CharSequence, CharSequence, CharSequence>? {
        if (digits.replace(old, "#") != digits.replace(value, "#")) return null
        val changed = digits.findAll(old).zip(digits.findAll(value)).filter { it.first.value != it.second.value }.toList()
        if (changed.isEmpty()) return null
        fun masked(text: CharSequence, ranges: List<IntRange>, hideNumbers: Boolean): CharSequence =
            SpannableString(text).apply {
                var start = 0
                fun hide(from: Int, until: Int) {
                    if (from < until) setSpan(ForegroundColorSpan(Color.TRANSPARENT), from, until,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                ranges.forEach { range ->
                    val end = range.last + 1
                    if (hideNumbers) hide(range.first, end) else hide(start, range.first)
                    start = end
                }
                if (!hideNumbers) hide(start, length)
            }
        val ranges = changed.map { it.second.range }
        return Triple(masked(old, changed.map { it.first.range }, false),
            masked(value, ranges, true), masked(value, ranges, false))
    }

    private fun makeLayout(value: CharSequence, target: Layout, color: Int = currentTextColor): Layout =
        StaticLayout.Builder.obtain(value, 0, value.length, TextPaint(paint).apply { this.color = color }, target.width)
            .setAlignment(target.alignment)
            .setIncludePad(includeFontPadding)
            .setLineSpacing(lineSpacingExtra, lineSpacingMultiplier)
            .setMaxLines(maxLines.takeIf { it > 0 } ?: Int.MAX_VALUE)
            .setEllipsize(ellipsize)
            .setTextDirection(TextViewCompat.getTextMetricsParams(this).textDirection ?: TextDirectionHeuristics.FIRSTSTRONG_LTR)
            .build()

    override fun onDraw(canvas: Canvas) {
        if (outgoing.isEmpty()) { super.onDraw(canvas); return }
        fun drawGlyphs(layout: Layout, alpha: Float) {
            val layer = canvas.save()
            canvas.clipRect(0, 0, width, height)
            canvas.translate(compoundPaddingLeft.toFloat(), firstBaselinePadding(layout))
            layout.paint.alpha = ((currentTextColor ushr 24) * alpha).toInt()
            layout.draw(canvas)
            canvas.restoreToCount(layer)
        }
        unchanged?.let { it.paint.color = currentTextColor; drawGlyphs(it, 1f) }
        outgoing.forEach { drawGlyphs(it.layout, it.alpha * (1f - progress)) }
        if (progress <= 0f) return
        // 只改变字形透明度，不为整块 TextView 逐帧创建离屏图层。
        incoming?.let { it.paint.color = currentTextColor; drawGlyphs(it, progress) }
    }

    private fun firstBaselinePadding(old: Layout): Float {
        val top = (gravity and Gravity.VERTICAL_GRAVITY_MASK) == Gravity.TOP
        val baseline = if (top || baseline < 0) compoundPaddingTop + old.getLineBaseline(0) else baseline
        return (baseline - old.getLineBaseline(0)).toFloat()
    }

    fun finish() {
        revision++
        val running = animation
        animation = null
        running?.cancel()
        outgoing = emptyList()
        unchanged = null
        incoming = null
        progress = 1f
        invalidate()
    }

    override fun onDetachedFromWindow() {
        finish()
        super.onDetachedFromWindow()
    }

    private companion object { val digits = Regex("\\d+") }
}
