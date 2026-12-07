package cn.wyu.timetable.ui.academic

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.graphics.drawable.BitmapDrawable
import android.view.View
import android.view.animation.PathInterpolator
import android.widget.ListView
import androidx.core.view.doOnPreDraw

/** 延续可见列表行的位置，对同步增删的行做入场与退场。 */
internal class AcademicRowMotion(private val list: ListView, private val itemId: (Int) -> Long?) {
    private var running: ValueAnimator? = null
    private var moving = emptyList<View>()
    private var leaving = emptyList<BitmapDrawable>()
    private var revision = 0

    fun capture(firstRow: Int = 0): Map<Long, Float> {
        if (!list.isShown || !list.isLaidOut || !ValueAnimator.areAnimatorsEnabled()) return emptyMap()
        return buildMap {
            eachVisible { position, view ->
                if (position >= firstRow) itemId(position)?.let { put(it, view.y) }
            }
        }
    }

    fun captureRemoved(ids: Set<Long>): List<BitmapDrawable> {
        if (ids.isEmpty() || !list.isShown || !ValueAnimator.areAnimatorsEnabled()) return emptyList()
        return buildList {
            eachVisible { position, view ->
                if (itemId(position) !in ids) return@eachVisible
                val bounds = Rect(view.left, view.top, view.right, view.bottom)
                if (!bounds.intersect(0, 0, list.width, list.height)) return@eachVisible
                val image = Bitmap.createBitmap(bounds.width(), bounds.height(), Bitmap.Config.ARGB_8888)
                view.draw(Canvas(image).apply { translate((view.left - bounds.left).toFloat(), (view.top - bounds.top).toFloat()) })
                add(BitmapDrawable(list.resources, image).apply { this.bounds = bounds })
            }
        }
    }

    fun play(previous: Map<Long, Float>, inserted: Set<Long> = emptySet(), outgoing: List<BitmapDrawable> = emptyList()) {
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
            leaving.forEach { list.overlay.add(it) }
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
                    leaving.forEach { it.alpha = ((1f - progress) * 255).toInt() }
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
        leaving.forEach { list.overlay.remove(it) }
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
