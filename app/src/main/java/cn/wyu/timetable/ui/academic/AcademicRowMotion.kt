package cn.wyu.timetable.ui.academic

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.graphics.Rect
import android.view.View
import android.view.animation.PathInterpolator
import android.widget.ListView
import androidx.core.view.doOnPreDraw

/** 延续可见列表行的位置，对同步增删的行做入场与退场。 */
internal class AcademicRowMotion(private val list: ListView, private val itemId: (Int) -> Long?) {
    private var running: ValueAnimator? = null
    private var moving = emptyList<View>()
    data class Outgoing(val view: View, val bounds: Rect)
    private var leaving = emptyList<Outgoing>()
    private var revision = 0

    fun capture(firstRow: Int = 0): Map<Long, Float> {
        if (!list.isShown || !list.isLaidOut || !ValueAnimator.areAnimatorsEnabled()) return emptyMap()
        return buildMap {
            eachVisible { position, view ->
                if (position >= firstRow) itemId(position)?.let { put(it, view.y) }
            }
        }
    }

    fun captureRemoved(ids: Set<Long>): List<Outgoing> {
        if (ids.isEmpty() || !list.isShown || !ValueAnimator.areAnimatorsEnabled()) return emptyList()
        return buildList {
            eachVisible { position, view ->
                if (itemId(position) !in ids) return@eachVisible
                val bounds = Rect(view.left, view.top, view.right, view.bottom)
                if (!Rect.intersects(bounds, Rect(0, 0, list.width, list.height))) return@eachVisible
                val copy = list.adapter.getView(position + list.headerViewsCount, null, list)
                copy.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                copy.measure(View.MeasureSpec.makeMeasureSpec(bounds.width(), View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(bounds.height(), View.MeasureSpec.EXACTLY))
                add(Outgoing(copy, bounds))
            }
        }
    }

    fun play(previous: Map<Long, Float>, inserted: Set<Long> = emptySet(), outgoing: List<Outgoing> = emptyList()) {
        finish()
        if (previous.isEmpty() && inserted.isEmpty() && outgoing.isEmpty()) return
        val request = revision
        list.doOnPreDraw {
            if (revision != request || !list.isShown || !ValueAnimator.areAnimatorsEnabled()) return@doOnPreDraw
            val offsets = buildList {
                eachVisible { position, view ->
                    val id = itemId(position) ?: return@eachVisible
                    val offset = (previous[id] ?: view.top.toFloat()) - view.top
                    if (kotlin.math.abs(offset) > 0.5f || id in inserted) add(Triple(id, view, offset))
                }
            }
            if (offsets.isEmpty() && outgoing.isEmpty()) return@doOnPreDraw
            moving = offsets.map { it.second }
            leaving = outgoing
            leaving.forEach { (view, bounds) ->
                list.overlay.add(view)
                view.layout(bounds.left, bounds.top, bounds.right, bounds.bottom)
            }
            offsets.forEach { (id, view, offset) ->
                view.translationY = offset
                if (id in inserted) view.alpha = 0f
            }
            val animation = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 240L
                interpolator = PathInterpolator(.2f, 0f, 0f, 1f)
                addUpdateListener { frame ->
                    val progress = frame.animatedFraction
                    offsets.forEach { (id, view, offset) ->
                        val position = list.getPositionForView(view) - list.headerViewsCount
                        val sameRow = itemId(position) == id
                        view.translationY = if (sameRow) offset * (1f - progress) else 0f
                        if (id in inserted) view.alpha = if (sameRow) progress else 1f
                    }
                    leaving.forEach { it.view.alpha = 1f - progress }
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
        moving.forEach { it.translationY = 0f; it.alpha = 1f }
        moving = emptyList()
        leaving.forEach { list.overlay.remove(it.view) }
        leaving = emptyList()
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
