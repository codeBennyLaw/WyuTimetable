package cn.wyu.timetable.ui

import android.animation.ValueAnimator
import android.view.View
import android.widget.ListView

/** 排序只过渡结果分区，列表自身和前面的待考等内容保持原位及不透明。 */
internal class ListSectionTransition(private val list: ListView, private val firstRow: () -> Int) {
    private var animator: ValueAnimator? = null
    private var pending: (() -> Unit)? = null
    private var opacity = 1f
    private var entering = false
    fun style(view: View, position: Int) {
        val affected = position >= firstRow()
        view.alpha = if (affected) opacity else 1f
        view.translationY = if (affected && entering) Glass.dp(view.context, 4) * (1f - opacity) else 0f
    }
    private fun styleVisible() {
        for (index in 0 until list.childCount) style(list.getChildAt(index), list.firstVisiblePosition + index - list.headerViewsCount)
    }
    fun change(action: () -> Unit) {
        val previous = animator; animator = null; previous?.cancel()
        val start = opacity
        pending = action; entering = false
        if (!list.isShown || !ValueAnimator.areAnimatorsEnabled()) { finish(); return }
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 240L
            addUpdateListener {
                val t = it.animatedValue as Float
                if (t < .35f) opacity = start * (1f - t / .35f)
                else {
                    opacity = 0f
                    val change = pending; pending = null; change?.invoke()
                    entering = true; opacity = (t - .35f) / .65f
                }
                styleVisible()
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    if (animator === animation) { animator = null; opacity = 1f; entering = false; styleVisible() }
                }
            })
            start()
        }
    }
    fun finish() {
        val previous = animator; animator = null; previous?.cancel()
        val action = pending; pending = null; action?.invoke()
        opacity = 1f; entering = false; styleVisible()
    }
}
