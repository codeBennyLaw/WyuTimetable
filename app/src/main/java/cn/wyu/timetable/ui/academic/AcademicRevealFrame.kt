package cn.wyu.timetable.ui.academic

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.animation.TimeInterpolator
import android.content.Context
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import cn.wyu.timetable.ui.MotionTiming
import kotlin.math.abs
import kotlin.math.roundToInt

/** 保留退场内容到收起结束，透明度和实际占用高度一起变化；反向操作接续当前进度。 */
internal open class AcademicRevealFrame(context: Context, private val horizontal: Boolean = false) : FrameLayout(context) {
    var onRevealChanged: (() -> Unit)? = null
    private var progress = 0f
    private var expanded = false
    private var motion: ValueAnimator? = null
    val revealFraction: Float get() = progress
    val occupiedFraction: Float get() = sizeFraction(progress)
    val isTransitioning: Boolean get() = motion != null
    protected open val motionInterpolator: TimeInterpolator get() = DecelerateInterpolator()
    protected open fun sizeFraction(value: Float): Float = value
    protected open fun contentAlpha(value: Float): Float = value

    init { visibility = GONE }

    fun reveal(show: Boolean, animate: Boolean) {
        val target = if (show) 1f else 0f
        importantForAccessibility = if (show) IMPORTANT_FOR_ACCESSIBILITY_AUTO else IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        val targetVisibility = if (show) VISIBLE else GONE
        if (expanded == show && ((animate && motion != null) ||
                (motion == null && progress == target && visibility == targetVisibility))) return
        expanded = show
        val previous = motion
        motion = null; previous?.cancel()
        if (!animate || !isAttachedToWindow || !ValueAnimator.areAnimatorsEnabled() || progress == target) {
            settle(); return
        }
        visibility = VISIBLE
        val next = ValueAnimator.ofFloat(progress, target)
        motion = next
        next.duration = (MotionTiming.duration(200) * abs(target - progress)).toLong().coerceAtLeast(1L)
        next.interpolator = motionInterpolator
        next.addUpdateListener { render(it.animatedValue as Float) }
        next.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                if (motion === animation) { motion = null; settle() }
            }
        })
        next.start()
    }

    fun finishReveal() {
        val previous = motion
        motion = null; previous?.cancel()
        settle()
    }

    private fun settle() {
        render(if (expanded) 1f else 0f)
        visibility = if (expanded) VISIBLE else GONE
        onRevealChanged?.invoke()
    }

    private fun render(value: Float) {
        val previousSize = occupiedFraction
        progress = value; alpha = contentAlpha(value)
        if (occupiedFraction != previousSize) requestLayout()
        onRevealChanged?.invoke()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        setMeasuredDimension(if (horizontal) (measuredWidth * occupiedFraction).roundToInt() else measuredWidth,
            if (horizontal) measuredHeight else (measuredHeight * occupiedFraction).roundToInt())
    }

    override fun onDetachedFromWindow() { finishReveal(); super.onDetachedFromWindow() }
}
