package cn.wyu.timetable.ui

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
    private var outgoing: Layout? = null
    private var previous: CharSequence? = null
    private var progress = 1f
    private var revision = 0

    fun show(value: CharSequence, old: CharSequence?, delay: Long = 0) {
        finish()
        if (!TextUtils.equals(text, value)) text = value
        if (old == null || TextUtils.equals(value, old) || !isAttachedToWindow ||
            !ValueAnimator.areAnimatorsEnabled()) return
        previous = old
        progress = 0f
        val request = revision
        doOnPreDraw {
            if (revision != request) return@doOnPreDraw
            val target = layout
            if (!isShown || target == null || target.width <= 0) { finish(); return@doOnPreDraw }
            outgoing = StaticLayout.Builder.obtain(old, 0, old.length, TextPaint(paint), target.width)
                .setAlignment(target.alignment)
                .setIncludePad(includeFontPadding)
                .setLineSpacing(lineSpacingExtra, lineSpacingMultiplier)
                .setMaxLines(maxLines.takeIf { it > 0 } ?: Int.MAX_VALUE)
                .setTextDirection(textDirectionHeuristic)
                .build()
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

    override fun onDraw(canvas: Canvas) {
        val old = outgoing
        if (old == null) { super.onDraw(canvas); return }
        val inset = firstBaselinePadding(old)
        val layer = canvas.save()
        canvas.translate(compoundPaddingLeft.toFloat(), inset)
        old.paint.alpha = ((currentTextColor ushr 24) * (1f - progress)).toInt()
        old.draw(canvas)
        canvas.restoreToCount(layer)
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
        outgoing = null
        previous = null
        progress = 1f
        invalidate()
    }

    override fun onDetachedFromWindow() {
        finish()
        super.onDetachedFromWindow()
    }
}
