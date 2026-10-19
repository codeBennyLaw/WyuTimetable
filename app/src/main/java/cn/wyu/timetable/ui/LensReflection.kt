package cn.wyu.timetable.ui

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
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
    private var drawableAlpha = 255
    private var strain = 0f
    private var compactRim = false
    private val reflectionMatrix = Matrix()
    private val halo = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3.2f * density
    }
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
        // 小液滴的白边容易融进浅色轨道，用珍珠白到银蓝的细微明暗分出曲面。
        compactRim = bounds.height() <= 24f * density
        contour.strokeWidth = (if (compactRim) 1.05f else .85f) * density
        contour.shader = if (compactRim && !contourRect.isEmpty) LinearGradient(
            0f, contourRect.top, 0f, contourRect.bottom,
            intArrayOf(Color.rgb(230, 240, 246), Color.rgb(213, 228, 237), Color.rgb(182, 204, 218)),
            floatArrayOf(0f, .5f, 1f), Shader.TileMode.CLAMP
        ) else null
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
        // 大按钮保持柔白细边；小液滴用冷白轮廓和浅银蓝光晕在白底上分层。
        val daylight = (1f - night) * drawableAlpha / 255f
        halo.color = if (compactRim) Color.argb(((52f + strain * 90f) * daylight).toInt(), 203, 221, 231)
            else Color.argb(((28f + strain * 90f) * daylight).toInt(), 255, 255, 255)
        contour.color = Color.argb((((if (compactRim) 230f else 184f) + strain * 160f) * daylight)
            .toInt().coerceAtMost(255), 255, 255, 255)
        canvas.drawRoundRect(contourRect, contourRect.height() / 2f, contourRect.height() / 2f, halo)
        canvas.drawRoundRect(contourRect, contourRect.height() / 2f, contourRect.height() / 2f, contour)
        canvas.drawRoundRect(rect, radius, radius, light)
        canvas.drawRoundRect(rect, radius, radius, reflected)
    }

    /** 曲面变形时反光随之偏移；只移动反光，不改玻璃采样位置。 */
    fun setInteraction(x: Float, y: Float, deformation: Float) {
        strain = deformation.coerceIn(0f, .2f)
        reflectionMatrix.setTranslate(rect.width() * .08f * x.coerceIn(-1f, 1f),
            rect.height() * .14f * y.coerceIn(-1f, 1f))
        light.shader?.setLocalMatrix(reflectionMatrix)
        reflected.shader?.setLocalMatrix(reflectionMatrix)
        invalidateSelf()
    }

    fun setNightFraction(fraction: Float) {
        val next = fraction.coerceIn(0f, 1f)
        if (night == next) return
        night = next
        invalidateSelf()
    }

    override fun setAlpha(alpha: Int) {
        drawableAlpha = alpha.coerceIn(0, 255)
        light.alpha = alpha
        reflected.alpha = alpha
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        light.colorFilter = colorFilter
        reflected.colorFilter = colorFilter
        contour.colorFilter = colorFilter
        halo.colorFilter = colorFilter
        invalidateSelf()
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
