package cn.wyu.timetable.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.view.ViewGroup
import android.widget.FrameLayout
import com.qmdeve.liquidglass.widget.LiquidGlassView
import kotlin.math.abs

/** The glass, tint and live content share the same curved silhouette. */
internal class DialogLiquidContour(private val panel: ViewGroup, private val tint: DialogSurfaceTint) {
    private val path = Path()
    private var active = false

    fun apply(bounds: Rect, radius: Float, progress: Float): Boolean {
        val wave = OriginAppearance.dialogWave(progress)
        if (wave == 0f) {
            clear()
            return false
        }
        val left = bounds.left.toFloat()
        val top = bounds.top.toFloat()
        val right = bounds.right.toFloat()
        val bottom = bounds.bottom.toFloat()
        val shortSide = minOf(right - left, bottom - top)
        val depth = shortSide * abs(wave)
        val corner = (radius + shortSide * wave * .65f).coerceIn(0f, shortSide * .5f)
        val control = corner * (1f - .55228475f)
        val vertical = if (wave > 0f) depth else depth * .22f
        val horizontal = if (wave < 0f) depth else depth * .22f

        path.rewind()
        path.moveTo(left + corner, top)
        side(left + corner, top, right - corner, top, 0f, vertical)
        path.cubicTo(right - control, top, right, top + control, right, top + corner)
        side(right, top + corner, right, bottom - corner, -horizontal, 0f)
        path.cubicTo(right, bottom - control, right - control, bottom, right - corner, bottom)
        side(right - corner, bottom, left + corner, bottom, 0f, -vertical * .72f)
        path.cubicTo(left + control, bottom, left, bottom - control, left, bottom - corner)
        side(left, bottom - corner, left, top + corner, horizontal * .72f, 0f)
        path.cubicTo(left, top + control, left + control, top, left + corner, top)
        path.close()

        show(path, (abs(wave) * 9f).coerceAtMost(1f))
        return true
    }

    private fun side(x: Float, y: Float, endX: Float, endY: Float, bendX: Float, bendY: Float) {
        val dx = (endX - x) / 6f
        val dy = (endY - y) / 6f
        val px = bendX.coerceIn(-abs(dy), abs(dy))
        val py = bendY.coerceIn(-abs(dx), abs(dx))
        path.cubicTo(x + dx, y + dy, x + 2f * dx + px, y + 2f * dy + py,
            x + 3f * dx + px, y + 3f * dy + py)
        path.cubicTo(x + 4f * dx + px, y + 4f * dy + py, x + 5f * dx, y + 5f * dy, endX, endY)
    }

    private fun show(contour: Path?, highlight: Float) {
        active = contour != null
        when (panel) {
            is LiquidGlassView -> panel.setSurfaceContour(contour)
            is DialogFlatSurface -> panel.setSurfaceContour(contour)
        }
        tint.useContour(contour, highlight)
    }

    fun clear() {
        if (active) show(null, 0f)
    }
}

internal class DialogSurfaceTint(color: Int, radius: Float, density: Float) : GradientDrawable() {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 1.45f * density
        strokeJoin = Paint.Join.ROUND
    }
    private var path: Path? = null

    init { setColor(color); cornerRadius = radius }

    fun useContour(contour: Path?, highlight: Float) {
        path = contour
        rim.alpha = (116f * highlight).toInt()
        invalidateSelf()
    }

    override fun draw(canvas: Canvas) {
        val contour = path ?: return super.draw(canvas)
        canvas.drawPath(contour, fill)
        if (rim.alpha > 0) canvas.drawPath(contour, rim)
    }
}

internal class DialogFlatSurface(context: Context) : FrameLayout(context) {
    private var contour: Path? = null

    fun setSurfaceContour(path: Path?) {
        contour = path
        invalidate()
    }

    override fun draw(canvas: Canvas) {
        val path = contour ?: return super.draw(canvas)
        val save = canvas.save()
        canvas.clipPath(path)
        super.draw(canvas)
        canvas.restoreToCount(save)
    }
}
