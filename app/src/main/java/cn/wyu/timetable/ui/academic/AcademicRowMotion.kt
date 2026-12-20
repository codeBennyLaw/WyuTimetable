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
    private var active = emptyList<Shift>()
    private var revision = 0
    private val frameIds = java.util.IdentityHashMap<View, Long?>()

    data class Outgoing(val view: View, val bounds: Rect)
    data class SortSnapshot(val ranks: Map<Long, Int>, val rows: Map<Long, Outgoing>)
    private data class Shift(
        val view: View,
        val from: Float = 0f,
        val to: Float = 0f,
        val id: Long? = null,
        val fadeIn: Boolean = false,
        val outgoing: Outgoing? = null,
        val fadeOut: Boolean = false
    )

    fun capture(includePadding: Boolean = false): Map<Long, Float> {
        if (!list.isShown || !list.isLaidOut || !ValueAnimator.areAnimatorsEnabled()) return emptyMap()
        return buildMap {
            eachVisible(includePadding) { position, view ->
                itemId(position)?.let { put(it, view.y) }
            }
        }
    }

    fun captureRemoved(ids: Set<Long>, includePadding: Boolean = false): List<Outgoing> {
        if (ids.isEmpty() || !list.isShown || !ValueAnimator.areAnimatorsEnabled()) return emptyList()
        return buildList {
            eachVisible(includePadding) { position, view ->
                if (itemId(position) !in ids) return@eachVisible
                add(copyRow(position, view))
            }
        }
    }

    fun captureSort(ids: List<Long>): SortSnapshot? {
        if (!list.isShown || !list.isLaidOut || !ValueAnimator.areAnimatorsEnabled()) return null
        val ranks = ids.withIndex().associate { (rank, id) -> id to rank }
        val rows = buildMap {
            eachVisible(includePadding = true) { position, view ->
                val id = itemId(position)
                if (id != null && id in ranks) put(id, copyRow(position, view))
            }
        }
        return SortSnapshot(ranks, rows)
    }

    private fun copyRow(position: Int, view: View): Outgoing {
        val top = kotlin.math.round(view.y).toInt()
        val bounds = Rect(view.left, top, view.right, top + view.height)
        val copy = list.adapter.getView(position + list.headerViewsCount, null, list)
        copy.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        copy.measure(View.MeasureSpec.makeMeasureSpec(bounds.width(), View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(bounds.height(), View.MeasureSpec.EXACTLY))
        return Outgoing(copy, bounds)
    }

    fun playSort(snapshot: SortSnapshot?, ids: List<Long>) {
        finish()
        if (snapshot == null) return
        val ranks = ids.withIndex().associate { (rank, id) -> id to rank }
        nextLayout {
            val visible = linkedMapOf<Long, View>()
            eachVisible(includePadding = true) { position, view ->
                val id = itemId(position)
                if (id != null && id in ranks) visible[id] = view
            }
            val firstBefore = snapshot.rows.keys.firstOrNull()?.let(snapshot.ranks::get)
            val firstAfter = visible.keys.firstOrNull()?.let(ranks::get)
            // 固定表头和待考区留在排序动画之外。
            val top = maxOf(0, visible[ids.first()]?.top ?: 0)
            val bottom = list.height
            fun edgePosition(above: Boolean, height: Int) = if (above) top - height else bottom
            val shifts = buildList {
                visible.forEach { (id, view) ->
                    val oldRank = snapshot.ranks.getValue(id)
                    val newRank = ranks.getValue(id)
                    val above = oldRank < (firstBefore ?: newRank)
                    val start = snapshot.rows[id]?.bounds?.top ?: edgePosition(above, view.height)
                    if (start != view.top) add(Shift(view, from = (start - view.top).toFloat(), id = id))
                }
                snapshot.rows.forEach { (id, copy) ->
                    if (id in visible) return@forEach
                    val newRank = ranks.getValue(id)
                    val oldRank = snapshot.ranks.getValue(id)
                    val above = newRank < (firstAfter ?: oldRank)
                    val end = edgePosition(above, copy.bounds.height())
                    add(Shift(copy.view, to = (end - copy.bounds.top).toFloat(), outgoing = copy))
                }
            }
            animate(shifts, top until bottom)
        }
    }

    fun play(previous: Map<Long, Float>, inserted: Set<Long> = emptySet(), outgoing: List<Outgoing> = emptyList(),
        resultsTop: (() -> Int)? = null) {
        finish()
        if (previous.isEmpty() && inserted.isEmpty() && outgoing.isEmpty()) return
        nextLayout {
            val travel = if (resultsTop == null) 0f else cn.wyu.timetable.ui.Glass.dp(list.context, 12).toFloat()
            val shifts = buildList {
                eachVisible(includePadding = resultsTop != null) { position, view ->
                    val id = itemId(position) ?: return@eachVisible
                    val entering = id in inserted
                    val offset = previous[id]?.minus(view.top) ?: if (entering) travel else 0f
                    if (kotlin.math.abs(offset) > .5f || entering) {
                        add(Shift(view, from = offset, id = id, fadeIn = entering))
                    }
                }
                outgoing.forEach { add(Shift(it.view, to = -travel, outgoing = it, fadeOut = true)) }
            }
            animate(shifts, resultsTop?.let { it() until list.height })
        }
    }

    private fun nextLayout(action: () -> Unit) {
        val request = revision
        list.doOnPreDraw {
            if (revision == request && list.isShown && ValueAnimator.areAnimatorsEnabled()) action()
        }
    }

    private fun animate(shifts: List<Shift>, clip: IntRange? = null) {
        if (shifts.isEmpty()) return
        active = shifts
        shifts.forEach { shift ->
            shift.outgoing?.let { (view, bounds) ->
                list.overlay.add(view)
                view.layout(bounds.left, bounds.top, bounds.right, bounds.bottom)
            }
        }
        val crop = Rect()
        val layoutTops = shifts.associate { it.view to it.view.top }
        fun drawFrame(progress: Float) {
            frameIds.clear()
            for (index in 0 until list.childCount) {
                frameIds[list.getChildAt(index)] = itemId(list.firstVisiblePosition + index - list.headerViewsCount)
            }
            shifts.forEach { (view, from, to, id, fadeIn, _, fadeOut) ->
                val matches = id == null || frameIds[view] == id
                val layoutShift = layoutTops.getValue(view) - view.top
                view.translationY = if (matches) from + (to - from) * progress + layoutShift * (1f - progress) else 0f
                if (fadeIn || fadeOut) view.alpha = when {
                    fadeOut -> 1f - progress
                    matches -> progress
                    else -> 1f
                }
                if (clip != null) {
                    val top = view.y
                    crop.set(0, kotlin.math.ceil(clip.first - top).toInt().coerceIn(0, view.height),
                        view.width, kotlin.math.floor(clip.last + 1 - top).toInt().coerceIn(0, view.height))
                    view.clipBounds = if (matches && (crop.top > 0 || crop.bottom < view.height)) crop else null
                }
            }
        }
        drawFrame(0f)
        val animation = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = cn.wyu.timetable.ui.MotionTiming.duration(240)
            interpolator = PathInterpolator(.2f, 0f, 0f, 1f)
            addUpdateListener { drawFrame(it.animatedFraction) }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (running === animation) finish()
                }
            })
        }
        running = animation
        animation.start()
    }

    fun finish() {
        revision++
        val animation = running
        running = null
        animation?.cancel()
        active.forEach { shift ->
            shift.view.translationY = 0f
            shift.view.alpha = 1f
            shift.view.clipBounds = null
            if (shift.outgoing != null) list.overlay.remove(shift.view)
        }
        active = emptyList()
        frameIds.clear()
    }

    private inline fun eachVisible(includePadding: Boolean = false, block: (Int, View) -> Unit) {
        val top = if (includePadding) 0 else list.paddingTop
        val bottom = if (includePadding) list.height else list.height - list.paddingBottom
        for (index in 0 until list.childCount) {
            val view = list.getChildAt(index)
            if (view.bottom > top && view.top < bottom) {
                block(list.firstVisiblePosition + index - list.headerViewsCount, view)
            }
        }
    }
}
