package cn.wyu.timetable.ui

import android.graphics.Matrix
import android.graphics.RectF
import android.view.View
import android.view.ViewTreeObserver
import cn.wyu.timetable.R

/** 同一窗口中的提示各自管理任务，只协调显示位置；下载在下，刷新按实际高度向上排列。 */
internal class FeedbackOverlayLayout private constructor(private val root: View) : ViewTreeObserver.OnPreDrawListener {
    private class Entry(val view: View, val bounds: RectF = RectF(), var scaleY: Float = 1f)
    private val downloads = linkedMapOf<View, Entry>()
    private val feedbacks = linkedMapOf<RefreshFeedback, Entry>()
    private val occupied = ArrayList<RectF>()
    private val matrix = Matrix()
    private val values = FloatArray(9)
    private val location = IntArray(2)
    private val point = FloatArray(2)
    private var observer: ViewTreeObserver? = null
    private val gap = Glass.dp(root.context, 12).toFloat()

    fun addDownload(view: View) { downloads.getOrPut(view) { Entry(view) }; watch() }
    fun removeDownload(view: View) { downloads.remove(view); watch() }
    fun addFeedback(view: RefreshFeedback) { feedbacks.getOrPut(view) { Entry(view) }; watch() }
    fun removeFeedback(view: RefreshFeedback) { feedbacks.remove(view); view.setOverlayOffset(0f); watch() }

    private fun watch() {
        val needed = feedbacks.size > 1 || (feedbacks.isNotEmpty() && downloads.isNotEmpty())
        if (needed && observer == null) {
            observer = root.viewTreeObserver.also { it.addOnPreDrawListener(this) }
            root.invalidate()
        } else if (!needed) {
            observer?.takeIf { it.isAlive }?.removeOnPreDrawListener(this); observer = null
            feedbacks.keys.forEach { it.setOverlayOffset(0f) }
        }
    }

    private fun measure(entry: Entry, extra: Float = 0f): Boolean {
        val view = entry.view
        if (!view.isShown || view.width == 0 || view.height == 0) return false
        screenMatrix(view); matrix.getValues(values)
        entry.scaleY = values[Matrix.MSCALE_Y]
        if (entry.scaleY <= .001f) return false
        entry.bounds.set(0f, 0f, view.width.toFloat(), view.height.toFloat())
        matrix.mapRect(entry.bounds)
        // 扣除本协调器的偏移，始终从页面自己的目标位置计算，避免逐帧越抬越高。
        entry.bounds.offset(0f, -extra * entry.scaleY)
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
        occupied.clear()
        downloads.values.forEach { if (measure(it)) occupied.add(it.bounds) }
        feedbacks.forEach { (view, entry) ->
            if (!measure(entry, view.overlayOffset)) { view.setOverlayOffset(0f); return@forEach }
            var offset = 0f
            occupied.forEach { other ->
                if (entry.bounds.left < other.right && entry.bounds.right > other.left)
                    offset = minOf(offset, other.top - gap - entry.bounds.bottom)
            }
            view.setOverlayOffset(offset / entry.scaleY)
            entry.bounds.offset(0f, offset); occupied.add(entry.bounds)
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
