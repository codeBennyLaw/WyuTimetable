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
class LensReflection(private val density: Float, nightFraction: Float = 1f,
    private val singleRim: Boolean = false, private val cornerRadius: (() -> Float)? = null) : Drawable() {
    private val rect = RectF()
    private val contourRect = RectF()
    private val innerRimRect = RectF()
    private var night = nightFraction.coerceIn(0f, 1f)
    private var drawableAlpha = 255
    private var strain = 0f
    private var pullX = 0f
    private var pullY = 0f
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
    private val innerRim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = .8f * density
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
        compactRim = !singleRim && bounds.height() <= 24f * density
        rect.set(bounds)
        // 操作按钮的高光贴着玻璃本身的折射边，避免与光学轮廓分离。
        val reflectionInset = if (compactRim) density else light.strokeWidth / 2f
        rect.inset(reflectionInset, reflectionInset)
        if (!compactRim) {
            contourRect.set(rect)
        } else {
            contourRect.set(bounds)
            contourRect.inset(1.8f * density, 1.8f * density)
        }
        innerRimRect.set(bounds)
        innerRimRect.inset(3.1f * density, 3.1f * density)
        // 小液滴需要连续的银灰外缘，白色高光放在内侧，避免白底上只剩轨道。
        contour.strokeWidth = (if (compactRim) 1.3f else .85f) * density
        contour.shader = if (compactRim && !contourRect.isEmpty) LinearGradient(
            0f, contourRect.top, 0f, contourRect.bottom,
            intArrayOf(Color.rgb(177, 193, 205), Color.rgb(153, 173, 188), Color.rgb(137, 159, 176)),
            floatArrayOf(0f, .5f, 1f), Shader.TileMode.CLAMP
        ) else null
        if (rect.isEmpty) return
        light.shader = RadialGradient(rect.left + rect.width() * 0.30f, rect.top,
            rect.width() * 0.52f,
            intArrayOf(Color.argb(192, 250, 253, 255), Color.argb(47, 239, 250, 255), Color.TRANSPARENT),
            floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
        reflected.shader = RadialGradient(rect.right - rect.width() * 0.18f, rect.bottom,
            rect.width() * 0.42f,
            intArrayOf(Color.argb(82, 224, 242, 253), Color.TRANSPARENT),
            floatArrayOf(0f, 1f), Shader.TileMode.CLAMP)
        moveReflections()
    }

    override fun draw(canvas: Canvas) {
        if (rect.isEmpty) return
        val radius = minOf(cornerRadius?.invoke() ?: bounds.height() / 2f,
            minOf(bounds.width(), bounds.height()) / 2f)
        fun radiusFor(shape: RectF) = (radius - (bounds.width() - shape.width()) / 2f).coerceAtLeast(0f)
        // 小液滴用外侧银灰轮廓托住内侧白光；大按钮继续使用柔白细边。
        val daylight = (1f - night) * drawableAlpha / 255f
        halo.color = if (compactRim) Color.argb(((48f + strain * 90f) * daylight).toInt(), 105, 130, 149)
            else Color.argb(((28f + strain * 90f) * daylight).toInt(), 255, 255, 255)
        contour.color = if (compactRim) Color.argb(((245f + strain * 160f) * daylight).toInt().coerceAtMost(255), 255, 255, 255)
            else Color.argb(((142f + strain * 160f) * daylight).toInt().coerceAtMost(255), 162, 184, 201)
        if (compactRim) canvas.drawRoundRect(contourRect, radiusFor(contourRect), radiusFor(contourRect), halo)
        canvas.drawRoundRect(contourRect, radiusFor(contourRect), radiusFor(contourRect), contour)
        if (compactRim && !innerRimRect.isEmpty) {
            innerRim.color = Color.argb((220f * daylight).toInt(), 255, 255, 255)
            canvas.drawRoundRect(innerRimRect, radiusFor(innerRimRect), radiusFor(innerRimRect), innerRim)
        }
        canvas.drawRoundRect(rect, radiusFor(rect), radiusFor(rect), light)
        canvas.drawRoundRect(rect, radiusFor(rect), radiusFor(rect), reflected)
    }

    /** 曲面变形时反光随之偏移；只移动反光，不改玻璃采样位置。 */
    fun setInteraction(x: Float, y: Float, deformation: Float) {
        val nextX = x.coerceIn(-1f, 1f)
        val nextY = y.coerceIn(-1f, 1f)
        val nextStrain = deformation.coerceIn(0f, .2f)
        if (nextX == pullX && nextY == pullY && nextStrain == strain) return
        pullX = nextX
        pullY = nextY
        strain = nextStrain
        moveReflections()
        invalidateSelf()
    }

    private fun moveReflections() {
        val dx = (rect.height() * .24f).coerceAtMost(rect.width() * .14f) * pullX
        val dy = rect.height() * .21f * pullY
        val spread = 1f + strain * .95f
        reflectionMatrix.setScale(spread, spread, rect.left + rect.width() * .30f, rect.top)
        reflectionMatrix.postTranslate(dx, dy)
        light.shader?.setLocalMatrix(reflectionMatrix)
        // 对侧反光和主高光沿曲面反向移动，轮廓保持在同一圆角上。
        reflectionMatrix.setTranslate(-dx * .65f, -dy * .65f)
        reflected.shader?.setLocalMatrix(reflectionMatrix)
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
        innerRim.colorFilter = colorFilter
        invalidateSelf()
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
