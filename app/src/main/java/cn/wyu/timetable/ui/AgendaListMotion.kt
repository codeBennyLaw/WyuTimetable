package cn.wyu.timetable.ui

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.ViewGroup
import android.view.animation.PathInterpolator
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.core.view.doOnPreDraw
import kotlin.math.roundToInt

/** 文字保持原尺寸：退场淡出、相邻行平移、分区背景变形在同一次动画中进行。 */
internal class AgendaListMotion(private val root: ViewGroup) {
    data class Before(val rows: Map<String, Rect>, val sections: Map<String, Rect>,
        val ghosts: List<Pair<View, Rect>>, val surfaces: Map<String, GradientDrawable>,
        val textColors: Map<String, List<Pair<String, Int>>>, val minimumHeight: Int, val viewport: Rect)

    private var animator: ValueAnimator? = null
    private var cleanup: (() -> Unit)? = null
    private var generation = 0

    fun finish() {
        generation++
        animator?.cancel()
        animator = null
        cleanup?.invoke()
        cleanup = null
    }

    fun capture(nextNames: Set<String>): Before {
        finish()
        val rows = namedViews().filterKeys { !it.startsWith("agenda:section:") }
        val sections = namedViews().filterKeys { it.startsWith("agenda:section:") }
        val viewport = Rect().also { root.getLocalVisibleRect(it) }
        val positions = rows.mapValues { bounds(it.value) }
        val ghosts = rows.mapNotNull { (name, view) ->
            val rect = positions.getValue(name)
            if (name !in nextNames && Rect.intersects(rect, viewport)) view to rect else null
        }
        val minimumHeight = root.minimumHeight
        // 先缩短列表会让 ScrollView 按新边界裁掉仍在旧位置的行；过渡结束再收回空间。
        root.minimumHeight = maxOf(minimumHeight, root.height)
        cleanup = {
            root.minimumHeight = minimumHeight
        }
        return Before(positions, sections.mapValues { bounds(it.value) }, ghosts,
            sections.mapNotNull { (name, view) -> (view.background as? GradientDrawable)?.let { name to it } }.toMap(),
            rows.mapValues { (_, view) -> textViews(view).map { it.text.toString() to it.currentTextColor } }, minimumHeight, viewport)
    }

    fun play(before: Before, reordered: Boolean = false) {
        val token = generation
        root.doOnPreDraw {
            if (token != generation || !root.isAttachedToWindow) return@doOnPreDraw
            val views = namedViews()
            val viewport = Rect().apply { root.getLocalVisibleRect(this); union(before.viewport) }
            val targets = views.filterKeys { !it.startsWith("agenda:section:") }.mapValues { bounds(it.value) }
            val rows = targets.filter { (name, target) ->
                val previous = before.rows[name]
                val swept = Rect(target).apply { previous?.let(::union) }
                Rect.intersects(swept, viewport)
            }.mapValues { views.getValue(it.key) }
            val phaseChanges = rows.filter { (name, view) ->
                val oldColor = before.textColors[name]?.firstOrNull()?.second
                val color = textViews(view).firstOrNull()?.currentTextColor
                oldColor != null && color != null && oldColor != color
            }.values.toSet()
            val updated = rows.filter { (name, view) ->
                before.textColors[name]?.map { it.first }?.let { old ->
                    old != textViews(view).map { it.text.toString() }
                } == true
            }.values.toSet()
            val moves = rows.mapNotNull { (name, view) ->
                val previous = before.rows[name]
                val offset = previous?.let { (it.top - targets.getValue(name).top).toFloat() } ?: Glass.dp(root.context, 8).toFloat()
                if (offset == 0f && view !in updated && view !in phaseChanges) null else Triple(view, offset, previous == null)
            }
            val textColors = rows.flatMap { (name, row) ->
                textViews(row).zip(before.textColors[name].orEmpty()).mapNotNull { (view, old) ->
                    if (view.text.toString() != old.first || view.currentTextColor == old.second) null
                    else Triple(view, old.second, view.currentTextColor)
                }
            }
            val surfaces = views.filterKeys { it.startsWith("agenda:section:") }.mapNotNull { (name, view) ->
                val shape = view.background as? GradientDrawable ?: return@mapNotNull null
                val target = bounds(view)
                val from = before.sections[name] ?: Rect(target.left, target.top, target.right, target.top)
                if (from == target) return@mapNotNull null
                val surface = MovingSurface(shape)
                view.background = surface
                Triple(view, surface, from to target)
            }
            val removedSurfaces = before.sections.filterKeys { it !in views }.mapNotNull { (name, rect) ->
                before.surfaces[name]?.let { it to rect }
            }
            // 退场条目保留原视图，放入不接收触摸的叠加层，在原位置淡出。
            before.ghosts.forEach { (view, rect) ->
                root.overlay.add(view)
                view.layout(rect.left, rect.top, rect.right, rect.bottom)
            }
            removedSurfaces.forEach { (drawable, rect) -> drawable.bounds = rect; root.overlay.add(drawable) }
            cleanup = {
                root.minimumHeight = before.minimumHeight
                moves.forEach { (view, _, _) -> view.translationX = 0f; view.translationY = 0f; view.alpha = 1f }
                textColors.forEach { (view, _, target) -> view.setTextColor(target) }
                surfaces.forEach { (view, surface, _) -> view.background = surface.shape }
                before.ghosts.forEach { (view, _) ->
                    root.overlay.remove(view)
                    view.alpha = 1f
                    view.translationX = 0f
                }
                removedSurfaces.forEach { (drawable, _) -> root.overlay.remove(drawable); drawable.alpha = 255 }
            }
            fun frame(fraction: Float) {
                textColors.forEach { (view, from, to) -> view.setTextColor(ColorUtils.blendARGB(from, to, fraction)) }
                moves.forEach { (view, offset, added) ->
                    view.translationY = offset * (1f - fraction)
                    // 位移完成大部分后再显示新文字，继续共享同一时间线。
                    if (added) view.alpha = ((fraction - 0.80f) / 0.20f).coerceIn(0f, 1f)
                    else if (reordered && view !in phaseChanges && kotlin.math.abs(offset) > 1f) {
                        // 在淡出中点交换位置，避免两行文字移动时相互穿过。
                        view.translationY = if (fraction < 0.5f) offset else 0f
                        view.alpha = (kotlin.math.abs(fraction - 0.5f) * 2f).coerceIn(0f, 1f)
                        view.translationX = kotlin.math.sign(offset) * Glass.dp(root.context, 8) *
                            kotlin.math.sin(Math.PI * fraction).toFloat()
                    } else if (view in updated) view.alpha = .72f + .28f * fraction
                }
                surfaces.forEach { (_, surface, rectangles) ->
                    val (from, to) = rectangles
                    surface.rect.set(0, ((from.top - to.top) * (1f - fraction)).roundToInt(), to.width(),
                        (to.height() + (from.bottom - to.bottom) * (1f - fraction)).roundToInt())
                    surface.invalidateSelf()
                }
                before.ghosts.forEach { (view, _) ->
                    view.alpha = (1f - fraction * 3f).coerceAtLeast(0f)
                    view.translationX = -Glass.dp(root.context, 8) * fraction
                }
                removedSurfaces.forEach { (drawable, rect) ->
                    drawable.alpha = (255 * (1f - fraction)).roundToInt()
                    drawable.bounds = Rect(rect.left, rect.top, rect.right,
                        rect.top + (rect.height() * (1f - fraction)).roundToInt())
                }
            }
            frame(0f)
            animator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 300L
                interpolator = PathInterpolator(0.2f, 0f, 0f, 1f)
                addUpdateListener { frame(it.animatedValue as Float) }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        cleanup?.invoke(); cleanup = null; animator = null
                    }
                })
                start()
            }
        }
    }

    private fun bounds(view: View): Rect {
        val rootPosition = IntArray(2); val position = IntArray(2)
        root.getLocationInWindow(rootPosition); view.getLocationInWindow(position)
        val x = position[0] - rootPosition[0]; val y = position[1] - rootPosition[1]
        return Rect(x, y, x + view.width, y + view.height)
    }

    private fun namedViews(): Map<String, View> = buildMap {
        fun visit(view: View) {
            view.transitionName?.takeIf { it.startsWith("agenda:") }?.let { put(it, view) }
            if (view is ViewGroup) (0 until view.childCount).forEach { visit(view.getChildAt(it)) }
        }
        visit(root)
    }

    private fun textViews(view: View): List<TextView> = buildList {
        fun visit(child: View) {
            if (child is TextView) add(child)
            if (child is ViewGroup) (0 until child.childCount).forEach { visit(child.getChildAt(it)) }
        }
        visit(view)
    }

    private class MovingSurface(val shape: GradientDrawable) : Drawable() {
        val rect = Rect()
        override fun draw(canvas: Canvas) { shape.bounds = rect; shape.draw(canvas) }
        override fun setAlpha(alpha: Int) { shape.alpha = alpha }
        override fun setColorFilter(colorFilter: ColorFilter?) { shape.colorFilter = colorFilter }
        @Suppress("DEPRECATION") override fun getOpacity() = PixelFormat.TRANSLUCENT
    }
}
