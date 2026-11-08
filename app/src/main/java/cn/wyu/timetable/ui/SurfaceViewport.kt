package cn.wyu.timetable.ui

import android.graphics.Outline
import android.graphics.Rect
import android.graphics.RectF
import android.view.View
import android.view.ViewOutlineProvider
import kotlin.math.ceil
import kotlin.math.floor

/** 裁切真实视图，整块窗口共用等比变换；不隐藏正文或制作入口的替身。 */
internal class SurfaceViewport(private val view: View, private val corner: Float, private val expandedCorner: Float) {
    private val originalOutline = view.outlineProvider
    private val originalClip = view.clipToOutline
    private val originalBounds = view.clipBounds
    private val clip = Rect()
    private val appliedClip = Rect()
    private var appliedRadius = Float.NaN
    private var applied = false
    private var radius = corner
    /** 入口在父容器坐标中的实际圆角，不随窗口的内容缩放而缩小。 */
    var originCornerRadius: Float? = null
    private val outline = object : ViewOutlineProvider() {
        override fun getOutline(view: View, outline: Outline) {
            outline.setRoundRect(clip, minOf(radius, clip.width() / 2f, clip.height() / 2f))
        }
    }

    fun render(centerX: Float, centerY: Float, width: Float, height: Float, progress: Float) {
        val blend = progress.coerceIn(0f, 1f).let { it * it * (3f - 2f * it) }
        val scale = maxOf(width / view.width, height / view.height).coerceAtLeast(.001f)
        val windowRadius = corner + (expandedCorner - corner) * blend
        // 屏幕上的圆角从入口连续过渡到窗口；避免圆角跟随内容缩放后先变尖、再变圆。
        // 同一个姿态在打开、关闭和手势反向时得到同一个轮廓，不在首尾另切一段动画。
        radius = originCornerRadius?.let { (it + (expandedCorner - it) * blend) / scale } ?: windowRadius
        val halfWidth = width / scale / 2f
        val halfHeight = height / scale / 2f
        clip.set(floor(view.width / 2f - halfWidth).toInt(), floor(view.height / 2f - halfHeight).toInt(),
            ceil(view.width / 2f + halfWidth).toInt(), ceil(view.height / 2f + halfHeight).toInt())
        view.pivotX = view.width / 2f
        view.pivotY = view.height / 2f
        view.scaleX = scale
        view.scaleY = scale
        view.translationX = centerX - view.left - view.width / 2f
        view.translationY = centerY - view.top - view.height / 2f
        // 手势停住、重复进度以及相同整数裁切，不再重复更新 RenderNode 的轮廓。
        val clipChanged = !applied || clip != appliedClip
        val outlineChanged = clipChanged || radius != appliedRadius
        if (clipChanged) {
            view.clipBounds = clip
            appliedClip.set(clip)
        }
        if (view.outlineProvider !== outline) view.outlineProvider = outline
        if (!view.clipToOutline) view.clipToOutline = true
        if (outlineChanged) view.invalidateOutline()
        appliedRadius = radius
        applied = true
    }

    fun reset() {
        view.scaleX = 1f; view.scaleY = 1f
        view.translationX = 0f; view.translationY = 0f
        if (applied) view.clipBounds = originalBounds
        if (view.outlineProvider !== originalOutline) view.outlineProvider = originalOutline
        view.clipToOutline = originalClip
        if (applied) view.invalidateOutline()
        applied = false
        appliedRadius = Float.NaN
    }
}

/** 在父容器坐标中读取真正可见的窗口边界，也用于中间帧验证。 */
internal fun View.surfaceBounds(): RectF = RectF(clipBounds ?: Rect(0, 0, width, height)).also {
    matrix.mapRect(it)
    it.offset(left.toFloat(), top.toFloat())
}
