package cn.wyu.timetable.ui

import android.graphics.Canvas
import android.view.View

/** 把真实视图先完整合成，再统一淡入淡出，避免节点透明度复用弹窗留下的效果层。 */
internal class SurfaceOpacity {
    private var alpha = 255

    fun set(value: Int): Boolean {
        alpha = value.coerceIn(0, 255)
        // 交由 View.onSetAlpha 接管；不再同时设置原生 RenderNode 的透明度。
        return true
    }

    fun draw(view: View, canvas: Canvas, drawContent: (Canvas) -> Unit) {
        val opacity = alpha
        if (opacity == 0) return
        if (opacity == 255) { drawContent(canvas); return }
        // ScrollView 的绘制坐标含 scrollX/Y；合成范围必须仍覆盖当前可见视口。
        val left = view.scrollX.toFloat()
        val top = view.scrollY.toFloat()
        val save = canvas.saveLayerAlpha(left, top, left + view.width, top + view.height, opacity)
        try { drawContent(canvas) } finally { canvas.restoreToCount(save) }
    }
}
