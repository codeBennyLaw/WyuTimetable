package cn.wyu.timetable.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import com.qmdeve.liquidglass.widget.LiquidGlassView
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot

/** The glass, tint and live content share the same curved silhouette. */
internal class DialogLiquidContour(private val panel: ViewGroup, private val tint: DialogSurfaceTint) {
    private val path = Path()
    private val neck = Path()
    private val neckMatrix = Matrix()
    private val extents = RectF()
    private val baseSampleMargin = Glass.dp(panel.context, 56)
    private val sampleStep = Glass.dp(panel.context, 32)
    private val sampleMargin = Glass.dp(panel.context, 144).toFloat()
    private val maxInnerBend = Glass.dp(panel.context, 11).toFloat()
    val clip = Rect()
    private var active = false

    fun apply(bounds: Rect, radius: Float, progress: Float, droplet: RectF?, centerX: Float, centerY: Float,
        scale: Float): Boolean {
        val wave = OriginAppearance.dialogWave(progress)
        val joined = droplet != null && buildNeck(bounds, radius, progress, droplet, centerX, centerY, scale)
        if (wave == 0f && !joined) {
            clear()
            return false
        }
        val left = bounds.left.toFloat()
        val top = bounds.top.toFloat()
        val right = bounds.right.toFloat()
        val bottom = bounds.bottom.toFloat()
        val shortSide = minOf(right - left, bottom - top)
        val depth = shortSide * abs(wave)
        val cornerOffset = (shortSide * wave * .65f).coerceIn(-maxInnerBend, maxInnerBend)
        val corner = (radius + cornerOffset).coerceIn(0f, shortSide * .5f)
        val control = corner * (1f - .55228475f)
        val vertical = if (wave > 0f) depth else depth * .18f
        val horizontal = if (wave < 0f) depth else depth * .18f
        val crest = .28f + .44f * progress
        val parent = panel.parent as? View
        val leftRoom = (centerX / scale - (panel.width * .5f - left)).coerceAtLeast(0f)
        val bottomRoom = parent?.let { ((it.height - centerY) / scale - (bottom - panel.height * .5f)).coerceAtLeast(0f) }
            ?: vertical

        path.rewind()
        path.moveTo(left + corner, top)
        side(left + corner, top, right - corner, top, 0f, minOf(vertical, maxInnerBend), crest)
        path.cubicTo(right - control, top, right, top + control, right, top + corner)
        side(right, top + corner, right, bottom - corner, -minOf(horizontal, maxInnerBend), 0f, 1f - crest)
        path.cubicTo(right, bottom - control, right - control, bottom, right - corner, bottom)
        side(right - corner, bottom, left + corner, bottom, 0f, minOf(vertical, bottomRoom), 1f - crest)
        path.cubicTo(left + control, bottom, left, bottom - control, left, bottom - corner)
        side(left, bottom - corner, left, top + corner, -minOf(horizontal, leftRoom), 0f, crest)
        path.cubicTo(left, top + control, left + control, top, left + corner, top)
        path.close()

        if (joined) path.op(neck, Path.Op.UNION)
        path.computeBounds(extents, true)
        clip.set(floor(extents.left).toInt(), floor(extents.top).toInt(), ceil(extents.right).toInt(), ceil(extents.bottom).toInt())
        clip.union(bounds)
        val overflow = maxOf(-clip.left, -clip.top, clip.right - panel.width, clip.bottom - panel.height)
        val extraSample = if (overflow > baseSampleMargin) (overflow / sampleStep + 1) * sampleStep else 0
        show(path, (abs(wave) * 7f + if (joined) .72f else 0f).coerceAtMost(1f), extraSample)
        return true
    }

    /** Join the button's near rim to the body with a waist that pinches away as the gap grows. */
    private fun buildNeck(body: Rect, corner: Float, progress: Float, source: RectF, centerX: Float,
        centerY: Float, scale: Float): Boolean {
        if (progress <= .012f || progress >= .76f) return false
        val sx = panel.width * .5f + (source.centerX() - centerX) / scale
        val sy = panel.height * .5f + (source.centerY() - centerY) / scale
        val radius = minOf(source.width(), source.height()) * .5f / scale
        val dx = body.exactCenterX() - sx
        val dy = body.exactCenterY() - sy
        val distance = hypot(dx, dy)
        if (distance <= 1f || radius <= 1f) return false
        val ux = dx / distance
        val uy = dy / distance
        val edge = minOf(body.width() * .5f / abs(ux), body.height() * .5f / abs(uy))
        val buttonContact = radius * .69f
        val length = distance - edge - buttonContact
        val room = minOf(sx + sampleMargin, sy + sampleMargin,
            panel.width + sampleMargin - sx, panel.height + sampleMargin - sy)
        val reach = smooth((room + radius * .45f) / radius) * (1f - smooth((length / radius - .52f) / 2.8f))
        val phase = smooth((progress - .012f) / .14f) * (1f - smooth((progress - .48f) / .28f))
        val amount = reach * phase
        val shoulder = minOf(edge * .72f, corner * .64f + radius * .51f)
        val span = length + shoulder
        if (amount < .012f || span < radius * .24f) return false

        val tipX = sx + ux * buttonContact
        val tipY = sy + uy * buttonContact
        val mouth = radius * .63f * amount
        val waist = radius * (.10f + .30f * amount) * amount
        val root = minOf(radius * 1.15f, minOf(body.width(), body.height()) * .33f) * amount
        // Narrow in the middle, with shoulders curved into the button and the live dialog.
        neck.rewind()
        val pinch = span * .46f
        neck.moveTo(0f, mouth)
        neck.cubicTo(span * .17f, mouth, span * .29f, waist, pinch, waist)
        neck.cubicTo(span * .64f, waist, span * .83f, root, span, root)
        neck.lineTo(span, -root)
        neck.cubicTo(span * .83f, -root, span * .64f, -waist, pinch, -waist)
        neck.cubicTo(span * .29f, -waist, span * .17f, -mouth, 0f, -mouth)
        neck.quadTo(-mouth * .64f, 0f, 0f, mouth)
        neck.close()
        neckMatrix.setSinCos(uy, ux)
        neckMatrix.postTranslate(tipX, tipY)
        neck.transform(neckMatrix)
        return true
    }

    private fun smooth(value: Float): Float {
        val fraction = value.coerceIn(0f, 1f)
        return fraction * fraction * (3f - 2f * fraction)
    }

    private fun side(x: Float, y: Float, endX: Float, endY: Float, bendX: Float, bendY: Float, crest: Float) {
        val dx = endX - x
        val dy = endY - y
        val px = bendX.coerceIn(-abs(dy) * .24f, abs(dy) * .24f)
        val py = bendY.coerceIn(-abs(dx) * .24f, abs(dx) * .24f)
        val cx = x + dx * crest
        val cy = y + dy * crest
        path.cubicTo(x + dx * crest / 3f, y + dy * crest / 3f,
            cx - dx * crest / 3f + px, cy - dy * crest / 3f + py, cx + px, cy + py)
        val tail = (1f - crest) / 3f
        path.cubicTo(cx + dx * tail + px, cy + dy * tail + py,
            endX - dx * tail, endY - dy * tail, endX, endY)
    }

    private fun show(contour: Path?, highlight: Float, sampleMargin: Int = 0) {
        active = contour != null
        when (panel) {
            is LiquidGlassView -> panel.setSurfaceContour(contour, sampleMargin)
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
        strokeWidth = 2.3f * density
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

    init { clipChildren = false }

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
