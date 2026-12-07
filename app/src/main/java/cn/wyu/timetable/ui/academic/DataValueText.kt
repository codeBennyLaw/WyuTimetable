package cn.wyu.timetable.ui.academic

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.view.Gravity
import android.widget.TextView
import androidx.core.view.doOnPreDraw

/** 交叠变化的文字，尺寸、点击范围和读屏文本以新值为准。 */
internal class DataValueText(context: Context) : TextView(context) {
    private var animation: ValueAnimator? = null
    private data class Glyphs(val layout: Layout, val alpha: Float)
    private var outgoing = emptyList<Glyphs>()
    private var progress = 1f
    private var revision = 0
    internal val isTransitioning: Boolean get() = progress < 1f

    fun show(value: CharSequence, old: CharSequence?, delay: Long = 0, oldColor: Int = currentTextColor) {
        if (old != null && TextUtils.equals(text, value) && (isTransitioning || TextUtils.equals(old, value))) return
        val previousLayout = layout
        val carry = if (outgoing.isEmpty() || !TextUtils.equals(text, old) || previousLayout == null) emptyList()
            else (outgoing.map { Glyphs(it.layout, it.alpha * (1f - progress)) } +
                Glyphs(makeLayout(text, previousLayout), progress)).filter { it.alpha > .01f }
                .sortedByDescending { it.alpha }.take(2)
        finish()
        if (!TextUtils.equals(text, value)) text = value
        if (old == null || TextUtils.equals(value, old) || !isAttachedToWindow ||
            !ValueAnimator.areAnimatorsEnabled()) return
        progress = 0f
        val request = revision
        doOnPreDraw {
            if (revision != request) return@doOnPreDraw
            val target = layout
            if (!isShown || target == null || target.width <= 0) { finish(); return@doOnPreDraw }
            outgoing = carry.ifEmpty { listOf(Glyphs(makeLayout(old, target, oldColor), 1f)) }
            val animator = ValueAnimator.ofFloat(0f, 1f).apply {
                startDelay = delay
                duration = 170L
                addUpdateListener {
                    progress = it.animatedFraction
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

    private fun makeLayout(value: CharSequence, target: Layout, color: Int = currentTextColor): Layout =
        StaticLayout.Builder.obtain(value, 0, value.length, TextPaint(paint).apply { this.color = color }, target.width)
            .setAlignment(target.alignment)
            .setIncludePad(includeFontPadding)
            .setLineSpacing(lineSpacingExtra, lineSpacingMultiplier)
            .setMaxLines(maxLines.takeIf { it > 0 } ?: Int.MAX_VALUE)
            .setEllipsize(ellipsize)
            .setTextDirection(textDirectionHeuristic)
            .build()

    override fun onDraw(canvas: Canvas) {
        if (outgoing.isEmpty()) { super.onDraw(canvas); return }
        outgoing.forEach { glyphs ->
            val layer = canvas.save()
            canvas.clipRect(0, 0, width, height)
            canvas.translate(compoundPaddingLeft.toFloat(), firstBaselinePadding(glyphs.layout))
            glyphs.layout.paint.alpha = ((currentTextColor ushr 24) * glyphs.alpha * (1f - progress)).toInt()
            glyphs.layout.draw(canvas)
            canvas.restoreToCount(layer)
        }
        if (progress <= 0f) return
        val current = canvas.saveLayerAlpha(0f, 0f, width.toFloat(), height.toFloat(), (255f * progress).toInt())
        super.onDraw(canvas)
        canvas.restoreToCount(current)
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
        progress = 1f
        invalidate()
    }

    override fun onDetachedFromWindow() {
        finish()
        super.onDetachedFromWindow()
    }
}
