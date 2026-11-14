package cn.wyu.timetable.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.RenderNode
import android.os.Build
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.annotation.RequiresApi
import com.qmdeve.liquidglass.GlassSource

/** 只在源视图自己的绘制周期更新；小尺寸玻璃和跨窗口采样只引用这份动态画面。 */
private class GlassSceneFrame(clipToBounds: Boolean = true) {
    private val hardware = if (Build.VERSION.SDK_INT >= 31) HardwareFrame(clipToBounds) else null
    var revision = 0L
        private set
    fun changed() { revision++ }

    fun draw(canvas: Canvas, width: Int, height: Int, drawSource: (Canvas) -> Unit) {
        val frame = hardware
        if (Build.VERSION.SDK_INT < 31 || !canvas.isHardwareAccelerated || frame == null || width <= 0 || height <= 0) {
            drawSource(canvas)
            return
        }
        frame.record(width, height, drawSource)
        revision++
        frame.sample(canvas)
    }

    fun sample(canvas: Canvas) {
        if (Build.VERSION.SDK_INT >= 31 && canvas.isHardwareAccelerated) hardware?.sample(canvas)
    }

    fun release() { revision++; if (Build.VERSION.SDK_INT >= 31) hardware?.release() }

    @RequiresApi(31)
    private class HardwareFrame(clipToBounds: Boolean) {
        private val node = RenderNode("LiveGlassScene").apply { setClipToBounds(clipToBounds) }
        fun record(width: Int, height: Int, drawSource: (Canvas) -> Unit) {
            node.setPosition(0, 0, width, height)
            val recording = node.beginRecording(width, height)
            try { drawSource(recording) } finally { node.endRecording() }
        }
        fun sample(canvas: Canvas) { canvas.drawRenderNode(node) }
        fun release() { node.discardDisplayList() }
    }
}

/** 页面、底栏或分页器的实时采样边界，不让外部采样重入原生滚动和绘制状态。 */
internal open class GlassSceneLayout(context: Context, clipFrameToBounds: Boolean = true) : FrameLayout(context), GlassSource {
    private val frame = GlassSceneFrame(clipFrameToBounds)
    init { setWillNotDraw(false) }
    override fun draw(canvas: Canvas) = frame.draw(canvas, width, height) { super.draw(it) }
    override fun drawGlassSource(canvas: Canvas) = frame.sample(canvas)
    override fun getGlassSourceRevision(): Long = frame.revision
    override fun onDescendantInvalidated(child: android.view.View, target: android.view.View) {
        frame.changed()
        super.onDescendantInvalidated(child, target)
    }
    override fun onDetachedFromWindow() {
        frame.release()
        super.onDetachedFromWindow()
    }
}

/** 保留线性布局的测量语义，仅隔离玻璃采样与真实内容绘制。 */
internal open class GlassSceneColumn(context: Context) : LinearLayout(context), GlassSource {
    private val frame = GlassSceneFrame()
    init { setWillNotDraw(false) }
    override fun draw(canvas: Canvas) = frame.draw(canvas, width, height) { super.draw(it) }
    override fun drawGlassSource(canvas: Canvas) = frame.sample(canvas)
    override fun getGlassSourceRevision(): Long = frame.revision
    override fun onDescendantInvalidated(child: android.view.View, target: android.view.View) {
        frame.changed()
        super.onDescendantInvalidated(child, target)
    }
    override fun onDetachedFromWindow() {
        frame.release()
        super.onDetachedFromWindow()
    }
}
