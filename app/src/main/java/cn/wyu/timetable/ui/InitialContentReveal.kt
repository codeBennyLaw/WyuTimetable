package cn.wyu.timetable.ui

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.view.View
import android.view.animation.DecelerateInterpolator
import androidx.core.view.OneShotPreDrawListener
import androidx.core.view.doOnPreDraw

/** 本地首批数据完成布局后淡入真实内容；缓存页和后续刷新不重播，不创建截图或逐行动画。 */
internal class InitialContentReveal(private val content: View) {
    private var requested = false
    private var pending: OneShotPreDrawListener? = null
    private var animator: ValueAnimator? = null

    init {
        content.alpha = 0f
        content.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) = Unit
            override fun onViewDetachedFromWindow(view: View) { finish() }
        })
    }

    fun reveal(animate: Boolean = true) {
        if (requested) return
        requested = true
        if (!animate || !ValueAnimator.areAnimatorsEnabled()) { finish(); return }
        pending = content.doOnPreDraw {
            pending = null
            if (!content.isShown || !ValueAnimator.areAnimatorsEnabled()) { finish(); return@doOnPreDraw }
            animator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 240L
                interpolator = DecelerateInterpolator(1.4f)
                addUpdateListener {
                    if (!content.isShown) finish() else content.alpha = it.animatedValue as Float
                }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        if (animator === animation) { animator = null; content.alpha = 1f }
                    }
                })
                start()
            }
        }
    }

    fun finish() {
        if (!requested) return
        pending?.removeListener()
        pending = null
        val running = animator
        animator = null
        running?.cancel()
        content.alpha = 1f
    }
}
