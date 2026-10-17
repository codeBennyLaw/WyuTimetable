package cn.wyu.timetable.ui

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable

/** 只绘制边缘反光，中间保持采样内容。 */
class LensReflection(private val density: Float, nightFraction: Float = 1f) : Drawable() {
    private val rect = RectF()
    private val contourRect = RectF()
    private var night = nightFraction.coerceIn(0f, 1f)
    private val contour = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 0.85f * density
    }
    private val light = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.1f * density
    }
    private val reflected = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 0.7f * density
    }

    override fun onBoundsChange(bounds: Rect) {
        rect.set(bounds)
        rect.inset(density, density)
        contourRect.set(bounds)
        contourRect.inset(1.8f * density, 1.8f * density)
        if (rect.isEmpty) return
        light.shader = RadialGradient(rect.left + rect.width() * 0.30f, rect.top,
            rect.width() * 0.52f,
            intArrayOf(Color.argb(178, 244, 251, 255), Color.argb(42, 231, 248, 255), Color.TRANSPARENT),
            floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
        reflected.shader = RadialGradient(rect.right - rect.width() * 0.18f, rect.bottom,
            rect.width() * 0.42f,
            intArrayOf(Color.argb(70, 207, 233, 250), Color.TRANSPARENT),
            floatArrayOf(0f, 1f), Shader.TileMode.CLAMP)
    }

    override fun draw(canvas: Canvas) {
        if (rect.isEmpty) return
        val radius = rect.height() / 2f
        // 浅色背景用内侧暗轮廓分离边界，不给玻璃中心加底色或改变光学参数。
        contour.color = Color.argb((152 * (1f - night)).toInt(), 25, 57, 76)
        contour.alpha = (contour.alpha * light.alpha / 255f).toInt()
        canvas.drawRoundRect(contourRect, contourRect.height() / 2f, contourRect.height() / 2f, contour)
        canvas.drawRoundRect(rect, radius, radius, light)
        canvas.drawRoundRect(rect, radius, radius, reflected)
    }

    fun setNightFraction(fraction: Float) {
        val next = fraction.coerceIn(0f, 1f)
        if (night == next) return
        night = next
        invalidateSelf()
    }

    override fun setAlpha(alpha: Int) {
        light.alpha = alpha
        reflected.alpha = alpha
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        light.colorFilter = colorFilter
        reflected.colorFilter = colorFilter
        contour.colorFilter = colorFilter
        invalidateSelf()
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
