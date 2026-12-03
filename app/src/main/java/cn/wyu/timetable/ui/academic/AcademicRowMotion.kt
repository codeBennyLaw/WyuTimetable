package cn.wyu.timetable.ui.academic

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.view.View
import android.view.animation.PathInterpolator
import android.widget.ListView
import androidx.core.view.doOnPreDraw

/** 仅移动更新前后均在屏幕中的原生列表行。 */
internal class AcademicRowMotion(private val list: ListView, private val itemId: (Int) -> Long?) {
    private var running: ValueAnimator? = null
    private var moving = emptyList<View>()
    private var revision = 0

    fun capture(firstRow: Int = 0): Map<Long, Float> {
        if (!list.isShown || !list.isLaidOut || !ValueAnimator.areAnimatorsEnabled()) return emptyMap()
        return buildMap {
            eachVisible { position, view ->
                if (position >= firstRow) itemId(position)?.let { put(it, view.y) }
            }
        }
    }

    fun play(previous: Map<Long, Float>) {
        finish()
        if (previous.isEmpty()) return
        val request = revision
        list.doOnPreDraw {
            if (revision != request || !list.isShown || !ValueAnimator.areAnimatorsEnabled()) return@doOnPreDraw
            val offsets = buildList {
                eachVisible { position, view ->
                    val id = itemId(position) ?: return@eachVisible
                    val offset = (previous[id] ?: return@eachVisible) - view.top
                    if (kotlin.math.abs(offset) > 0.5f) add(Triple(id, view, offset))
                }
            }
            if (offsets.isEmpty()) return@doOnPreDraw
            moving = offsets.map { it.second }
            offsets.forEach { (_, view, offset) -> view.translationY = offset }
            val animation = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 240L
                interpolator = PathInterpolator(.2f, 0f, 0f, 1f)
                addUpdateListener { frame ->
                    val progress = frame.animatedFraction
                    offsets.forEach { (id, view, offset) ->
                        val position = list.getPositionForView(view) - list.headerViewsCount
                        view.translationY = if (itemId(position) == id) offset * (1f - progress) else 0f
                    }
                }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        if (running === animation) finish()
                    }
                })
            }
            running = animation
            animation.start()
        }
    }

    fun finish() {
        revision++
        val animation = running
        running = null
        animation?.cancel()
        moving.forEach { it.translationY = 0f }
        moving = emptyList()
    }

    private inline fun eachVisible(block: (Int, View) -> Unit) {
        for (index in 0 until list.childCount) {
            val view = list.getChildAt(index)
            if (view.bottom > list.paddingTop && view.top < list.height - list.paddingBottom) {
                block(list.firstVisiblePosition + index - list.headerViewsCount, view)
            }
        }
    }
}
