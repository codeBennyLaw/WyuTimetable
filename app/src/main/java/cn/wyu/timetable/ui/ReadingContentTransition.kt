package cn.wyu.timetable.ui

import android.animation.ValueAnimator
import android.view.View

/** 阅读范围变化时先淡出、再更新真实列表；中断时仍兑现最后一次选择。 */
internal class ReadingContentTransition(private val view: View) {
    private var animator: ValueAnimator? = null
    private var pending: (() -> Unit)? = null

    fun change(action: () -> Unit) {
        val start = view.alpha
        val previous = animator; animator = null; previous?.cancel()
        pending = action
        if (!view.isShown || !ValueAnimator.areAnimatorsEnabled()) { finish(); return }
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 240L
            addUpdateListener {
                val t = it.animatedValue as Float
                if (t < .35f) view.alpha = start * (1f - t / .35f)
                else {
                    applyPending()
                    val progress = (t - .35f) / .65f
                    view.alpha = progress
                    view.translationY = Glass.dp(view.context, 4) * (1f - progress)
                }
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    if (animator === animation) { animator = null; applyPending(); restore() }
                }
            })
            start()
        }
    }

    private fun applyPending() { val action = pending; pending = null; action?.invoke() }
    private fun restore() { view.alpha = 1f; view.translationY = 0f }
    fun finish() {
        val previous = animator; animator = null; previous?.cancel()
        applyPending(); restore()
    }
}
