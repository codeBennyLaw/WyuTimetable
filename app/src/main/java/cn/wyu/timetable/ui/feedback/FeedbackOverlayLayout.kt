package cn.wyu.timetable.ui.feedback

import android.graphics.Matrix
import android.graphics.RectF
import android.view.View
import android.view.ViewTreeObserver
import cn.wyu.timetable.R
import cn.wyu.timetable.ui.Glass
import cn.wyu.timetable.ui.updates.UpdateProgressOverlay

/** 同一窗口中的提示各自管理任务，只协调显示位置；下载在下，刷新按实际高度向上排列。 */
internal class FeedbackOverlayLayout private constructor(private val root: View) : ViewTreeObserver.OnPreDrawListener {
    private class Entry(val view: View, val bounds: RectF = RectF(), var scaleY: Float = 1f, var scaleX: Float = 1f)
    private val downloads = linkedMapOf<UpdateProgressOverlay, Entry>()
    private val controls = linkedMapOf<View, Entry>()
    private val visibleControls = ArrayList<RectF>()
    private val feedbacks = linkedMapOf<RefreshFeedback, Entry>()
    private val occupied = ArrayList<RectF>()
    private val matrix = Matrix()
    private val values = FloatArray(9)
    private val location = IntArray(2)
    private val point = FloatArray(2)
    private var observer: ViewTreeObserver? = null
    private val gap = Glass.dp(root.context, 12).toFloat()

    fun addDownload(view: UpdateProgressOverlay) { downloads.getOrPut(view) { Entry(view) }; watch() }
    fun removeDownload(view: UpdateProgressOverlay) { downloads.remove(view); watch() }
    fun addControl(view: View) { controls.getOrPut(view) { Entry(view) }; root.invalidate() }
    fun removeControl(view: View) { controls.remove(view); root.invalidate() }
    fun addFeedback(view: RefreshFeedback) { feedbacks.getOrPut(view) { Entry(view) }; watch() }
    fun removeFeedback(view: RefreshFeedback) { feedbacks.remove(view); view.setOverlayOffset(0f); view.setOverlayX(0f); watch() }

    private fun watch() {
        val needed = feedbacks.isNotEmpty() || downloads.isNotEmpty()
        if (needed && observer == null) {
            observer = root.viewTreeObserver.also { it.addOnPreDrawListener(this) }
            root.invalidate()
        } else if (!needed) {
            observer?.takeIf { it.isAlive }?.removeOnPreDrawListener(this); observer = null
            feedbacks.keys.forEach { it.setOverlayOffset(0f) }
        }
    }

    private fun measure(entry: Entry, extra: Float = 0f, extraX: Float = 0f): Boolean {
        val view = entry.view
        if (!view.isShown || view.width == 0 || view.height == 0) return false
        screenMatrix(view); matrix.getValues(values)
        entry.scaleY = values[Matrix.MSCALE_Y]
        entry.scaleX = values[Matrix.MSCALE_X]
        if (entry.scaleY <= .001f || entry.scaleX <= .001f) return false
        entry.bounds.set(0f, 0f, view.width.toFloat(), view.height.toFloat())
        matrix.mapRect(entry.bounds)
        // 扣除本协调器的偏移，始终从页面自己的目标位置计算，避免逐帧越抬越高。
        entry.bounds.offset(-extraX * entry.scaleX, -extra * entry.scaleY)
        return true
    }

    /** 与转场入口相同的坐标语义，同时兼容 Android 8–9 尚未公开全局矩阵 API 的设备。 */
    private fun screenMatrix(view: View) {
        val parent = view.parent as? View
        if (parent != null) {
            screenMatrix(parent)
            matrix.preTranslate(-parent.scrollX.toFloat(), -parent.scrollY.toFloat())
            matrix.preTranslate(view.left.toFloat(), view.top.toFloat())
            matrix.preConcat(view.matrix)
        } else {
            view.getLocationOnScreen(location)
            matrix.set(view.matrix); point.fill(0f); matrix.mapPoints(point)
            matrix.postTranslate(location[0] - point[0], location[1] - point[1])
        }
    }

    override fun onPreDraw(): Boolean {
        visibleControls.clear()
        controls.values.forEach {
            if (stableControl(it.view) && measure(it)) visibleControls.add(it.bounds)
        }
        var changed = false
        downloads.keys.forEach { if (it.avoidControls(visibleControls)) changed = true }
        // 只在尺寸确实改变时重排一次，让提示和它上方的刷新反馈使用同一份最终位置。
        if (changed) return false
        occupied.clear()
        downloads.values.forEach { if (measure(it)) occupied.add(it.bounds) }
        feedbacks.forEach { (view, entry) ->
            if (!measure(entry, view.overlayOffset, view.overlayX)) { view.setOverlayOffset(0f); view.setOverlayX(0f); return@forEach }
            var offset = 0f
            occupied.forEach { other ->
                if (entry.bounds.left < other.right && entry.bounds.right > other.left)
                    offset = minOf(offset, other.top - gap - entry.bounds.bottom)
            }
            view.setOverlayOffset(offset / entry.scaleY)
            entry.bounds.offset(0f, offset)
            if (alignHorizontal(view, entry)) changed = true
            occupied.add(entry.bounds)
        }
        return !changed
    }

    private fun alignHorizontal(view: RefreshFeedback, entry: Entry): Boolean {
        root.getLocationOnScreen(location)
        val edge = Glass.dp(root.context, 20)
        var left = location[0] + edge.toFloat()
        var right = location[0] + root.width - edge.toFloat()
        val center = location[0] + root.width / 2f
        visibleControls.forEach { other ->
            if (entry.bounds.top < other.bottom + Glass.dp(root.context, 4) && entry.bounds.bottom > other.top - Glass.dp(root.context, 4)) {
                if (other.centerX() > center) right = minOf(right, other.left - gap)
                else left = maxOf(left, other.right + gap)
            }
        }
        val changed = view.limitWidth(((right - left) / entry.scaleX).toInt())
        val offset = entry.bounds.left.coerceIn(left, maxOf(left, right - entry.bounds.width())) - entry.bounds.left
        view.setOverlayX(offset / entry.scaleX)
        entry.bounds.offset(offset, 0f)
        return changed
    }

    private fun stableControl(view: View): Boolean {
        var current: View? = view
        while (current != null) {
            if (current.alpha < .99f || kotlin.math.abs(current.scaleX - 1f) > .001f ||
                kotlin.math.abs(current.scaleY - 1f) > .001f || current.clipBounds != null) return false
            current = current.parent as? View
        }
        return true
    }

    companion object {
        fun of(view: View): FeedbackOverlayLayout {
            val root = view.rootView
            return root.getTag(R.id.feedback_overlay_layout) as? FeedbackOverlayLayout
                ?: FeedbackOverlayLayout(root).also { root.setTag(R.id.feedback_overlay_layout, it) }
        }
    }
}
