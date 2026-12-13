package cn.wyu.timetable.ui

import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.view.View
import android.view.ViewOutlineProvider

/** 绘制玻璃表面的柔和高光和阴影。 */
class GlassEdge(
    private val radiusPx: Float,
    private val density: Float,
    night: Boolean,
    /** 是否绘制边缘高光。 */
    private val withSpecular: Boolean = true
) : Drawable() {

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val shadePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

/** 顶部偏亮的模糊反光，不绘制外框。 */
    private val gloss = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.2f * density
        maskFilter = BlurMaskFilter(1.8f * density, BlurMaskFilter.Blur.NORMAL)
    }

    private val rect = RectF()
    private val clip = Path()

    private val faceTop = if (night) 0x33 else 0x4A
    private val shadeBottom = if (night) 0x3D else 0x1F
    private val specular = if (night) 0xC4 else 0xE0
    private val specularMid = if (night) 0x3D else 0x52

    override fun onBoundsChange(bounds: Rect) {
        rect.set(bounds)
        if (rect.isEmpty) return
    // 半径不能超过短边的一半，避免圆角重叠。
        val radius = minOf(radiusPx, minOf(rect.width(), rect.height()) * 0.5f)
        clip.reset()
        clip.addRoundRect(rect, radius, radius, Path.Direction.CW)

    // 顶部宽幅高光。
        fill.shader = LinearGradient(
            0f, rect.top, 0f, rect.top + rect.height() * 0.46f,
            intArrayOf(Color.argb(faceTop, 255, 255, 255), Color.TRANSPARENT),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP
        )
    // 底部增加厚度感，不画直线。
        shadePaint.shader = LinearGradient(
            0f, rect.bottom - rect.height() * 0.36f, 0f, rect.bottom,
            intArrayOf(Color.TRANSPARENT, Color.argb(shadeBottom, 0, 0, 0)),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP
        )
    // 高光沿边缘渐隐，避免产生生硬外框。
        gloss.shader = android.graphics.RadialGradient(
            rect.centerX(), rect.top, rect.width() * 0.58f,
            intArrayOf(
                Color.argb(specular, 255, 255, 255),
                Color.argb(specularMid, 255, 255, 255),
                Color.TRANSPARENT
            ),
            floatArrayOf(0f, 0.45f, 1f),
            Shader.TileMode.CLAMP
        )
    }

    override fun draw(canvas: Canvas) {
        if (rect.isEmpty) return
        canvas.save()
        canvas.clipPath(clip)
        canvas.drawRect(rect, fill)
        canvas.drawRect(rect, shadePaint)
        canvas.restore()
        if (withSpecular) {
            val radius = minOf(radiusPx, minOf(rect.width(), rect.height()) * 0.5f)
            canvas.drawRoundRect(rect, radius, radius, gloss)
        }
    }

    override fun setAlpha(alpha: Int) = Unit
    override fun setColorFilter(colorFilter: ColorFilter?) = Unit

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

/** 为玻璃表面添加柔和阴影。 */
fun View.liftAsGlass(radiusDp: Float, elevationDp: Int, density: Float) {
    val radius = radiusDp * density
    outlineProvider = object : ViewOutlineProvider() {
        override fun getOutline(view: View, outline: Outline) {
            outline.setRoundRect(0, 0, view.width, view.height, radius)
        }
    }
    elevation = elevationDp * density
}

internal fun View.tintGlassShadow(color: Int) {
    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
        outlineAmbientShadowColor = color
        outlineSpotShadowColor = color
    }
}
