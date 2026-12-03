package cn.wyu.timetable.ui

import android.graphics.Outline
import android.graphics.Rect
import android.graphics.RectF
import android.view.View
import android.view.ViewOutlineProvider
import cn.wyu.timetable.R
import kotlin.math.ceil
import kotlin.math.floor

/** 在真实视图上裁切轮廓，再对内容和表面应用同一变换。 */
internal class SurfaceViewport(private val view: View, private val corner: Float, private val expandedCorner: Float,
    private val dialogContour: DialogLiquidContour? = null) {
    private val originalOutline = view.outlineProvider
    private val originalClip = view.clipToOutline
    private val originalBounds = view.clipBounds
    private val clip = Rect()
    private val appliedClip = Rect()
    private var appliedRadius = Float.NaN
    private var applied = false
    private var contourApplied = false
    private var radius = corner
    /** 入口圆角占短边一半的比例；在展开前段保持入口本身的饱满程度。 */
    var originRoundness: Float? = null
    var dropletBounds: RectF? = null
    private val outline = object : ViewOutlineProvider() {
        override fun getOutline(view: View, outline: Outline) {
            outline.setRoundRect(clip, minOf(radius, clip.width() / 2f, clip.height() / 2f))
        }
    }

    fun render(centerX: Float, centerY: Float, width: Float, height: Float, progress: Float) {
        val blend = OriginAppearance.shapeBlend(progress)
        // 同一个等比变换用于窗口与裁切：真实内容覆盖当前轮廓，再裁掉超出的部分。
        // 分别使用 fit/cover 会二次缩窄可见范围，宽胶囊甚至退化成入口内部的一小块。
        val scale = maxOf(width / view.width, height / view.height).coerceAtLeast(.001f)
        val halfWidth = width / scale / 2f
        val halfHeight = height / scale / 2f
        val windowRadius = corner + (expandedCorner - corner) * blend
        // 圆按钮和液滴先沿自身轮廓舒展，再过渡到窗口；避免只维持一个固定半径而过早变方。
        radius = originRoundness?.let {
            val sourceShapeRadius = minOf(halfWidth, halfHeight) * scale * it
            (sourceShapeRadius + (expandedCorner - sourceShapeRadius) * blend) / scale
        } ?: windowRadius
        clip.set(floor(view.width / 2f - halfWidth).toInt(), floor(view.height / 2f - halfHeight).toInt(),
            ceil(view.width / 2f + halfWidth).toInt(), ceil(view.height / 2f + halfHeight).toInt())
        view.pivotX = view.width / 2f
        view.pivotY = view.height / 2f
        view.scaleX = scale
        view.scaleY = scale
        view.translationX = centerX - view.left - view.width / 2f
        view.translationY = centerY - view.top - view.height / 2f
        val contour = dialogContour?.takeIf { it.apply(clip, radius, progress, dropletBounds, centerX, centerY, scale) }
        val hasContour = contour != null
        val drawClip = contour?.clip ?: clip
        if (contourApplied != hasContour) view.setTag(R.id.dialog_moving_body, if (hasContour) clip else null)
        // 手势停住、重复进度以及相同整数裁切，不再重复更新 RenderNode 的轮廓。
        val clipChanged = !applied || drawClip != appliedClip
        val outlineChanged = clipChanged || radius != appliedRadius || contourApplied != hasContour
        if (clipChanged) {
            view.clipBounds = drawClip
            appliedClip.set(drawClip)
        }
        if (view.outlineProvider !== outline) view.outlineProvider = outline
        if (view.clipToOutline == hasContour) view.clipToOutline = !hasContour
        if (!hasContour && outlineChanged) view.invalidateOutline()
        contourApplied = hasContour
        appliedRadius = radius
        applied = true
    }

    fun reset() {
        dialogContour?.clear()
        if (contourApplied) view.setTag(R.id.dialog_moving_body, null)
        contourApplied = false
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
internal fun View.surfaceBounds(): RectF = RectF((getTag(R.id.dialog_moving_body) as? Rect) ?: clipBounds
    ?: Rect(0, 0, width, height)).also {
    matrix.mapRect(it)
    it.offset(left.toFloat(), top.toFloat())
}
