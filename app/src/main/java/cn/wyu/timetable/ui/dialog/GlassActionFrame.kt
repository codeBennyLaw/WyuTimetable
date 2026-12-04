package cn.wyu.timetable.ui.dialog

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import android.widget.TextView
import cn.wyu.timetable.R
import cn.wyu.timetable.ui.AnchoredTouch
import cn.wyu.timetable.ui.Glass
import cn.wyu.timetable.ui.GlassMaterial
import cn.wyu.timetable.ui.ThemePalette
import com.qmdeve.liquidglass.GlassSource
import com.qmdeve.liquidglass.widget.LiquidGlassView

/** 保留真实按钮的点击语义，玻璃从所在页面或弹窗采样。 */
internal class GlassActionFrame(val button: TextView, private val baseColor: Int,
    private val textColor: Int) : FrameLayout(button.context), GlassSource {
    private val palette = ThemePalette(context)
    private val material = Glass.surface(context, 18)
    private var sourceColor = context.getColor(baseColor)
    private var backdrop: java.lang.ref.WeakReference<ViewGroup>? = null
    private var dialogSurface: java.lang.ref.WeakReference<ViewGroup>? = null
    private val sourceMatrix = Matrix()
    private val inverseMatrix = Matrix()
    private val syncState = ViewTreeObserver.OnPreDrawListener {
        val changed = visibility != button.visibility
        if (changed) visibility = button.visibility
        material.alpha = if (button.isEnabled) 1f else .45f
        !changed
    }

    init {
        addView(material, LayoutParams(-1, -1))
        addView(button, LayoutParams(-1, -2))
        button.background = null
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        (material as? LiquidGlassView)?.let {
            GlassMaterial.applyInteractive(it, GlassMaterial.Tier.ACCENT, context, 18)
            it.setBlurRadius(1.6f)
        }
        Glass.clipToRoundedSurface(this, 18)
        // 采样仅绘制当前底色，不回采按钮、文字或玻璃自身，避免递归与残影。
        Glass.bind(material, this)
        AnchoredTouch.rebind(button, 18, GlassMaterial.AnchoredPull(this,
            maxStretch = .01f, pressSwell = .02f, maxDragDp = 2f))
        val night = Glass.isNight(context)
        retheme(1f, night, night)
    }

    fun bindBackground(source: ViewGroup) {
        // 同一窗口的祖先会包含本按钮；只接入独立的下层场景，避免自我采样。
        if (source === this || generateSequence(parent) { it.parent }.any { it === source }) return
        backdrop = java.lang.ref.WeakReference(source)
        invalidate()
    }

    fun bindDialogSurface(surface: ViewGroup) {
        dialogSurface = java.lang.ref.WeakReference(surface)
        backdrop = null
        // 玻璃自己裁切为胶囊，避免外层固定圆角与反光描边叠成两个轮廓。
        clipToOutline = false
        (material as? LiquidGlassView)?.let { GlassMaterial.applyDockButton(it, context) }
        updateDialogCorners()
        val night = Glass.isNight(context)
        retheme(1f, night, night)
    }

    fun setSamplingEnabled(enabled: Boolean) {
        (material as? LiquidGlassView)?.setSamplingEnabled(enabled)
    }

    override fun drawGlassSource(canvas: Canvas) {
        dialogSurface?.get()?.let { surface ->
            if (surface is DialogFrostedColumn) {
                val color = when (val background = surface.background) {
                    is android.graphics.drawable.ColorDrawable -> background.color
                    is android.graphics.drawable.GradientDrawable -> background.color?.getColorForState(surface.drawableState, sourceColor) ?: sourceColor
                    else -> sourceColor
                }
                // 以当前弹窗自身底色托住内容，避免按钮再次折射整块窗口的背景着色器。
                canvas.drawColor(color or android.graphics.Color.BLACK)
            }
            if (surface.isAttachedToWindow && DialogButtonScene.drawBelow(canvas, surface, this, sourceMatrix, inverseMatrix)) return
            canvas.drawColor(sourceColor)
            return
        }
        val source = backdrop?.get()
        if (source == null || !source.isAttachedToWindow) { canvas.drawColor(sourceColor); return }
        val save = canvas.save()
        sourceMatrix.reset(); transformMatrixToGlobal(sourceMatrix)
        if (sourceMatrix.invert(inverseMatrix)) {
            canvas.concat(inverseMatrix)
            sourceMatrix.reset(); source.transformMatrixToGlobal(sourceMatrix); canvas.concat(sourceMatrix)
            if (source is GlassSource) source.drawGlassSource(canvas) else source.draw(canvas)
        }
        canvas.restoreToCount(save)
        // 保留当前弹窗自身底色，折射不会成为穿透面板的透明洞。
        canvas.drawColor(Color.argb(112, Color.red(sourceColor), Color.green(sourceColor), Color.blue(sourceColor)))
    }

    override fun getGlassSourceRevision(): Long {
        val surface = dialogSurface?.get() ?: return -1L
        if (!surface.isAttachedToWindow) return -1L
        if (surface is DialogFrostedColumn) return surface.samplingRevision
        // 页面玻璃仍实时采样；只有内容失效可追踪的当前弹窗允许复用局部画面。
        for (index in 0 until surface.childCount) {
            (surface.getChildAt(index) as? DialogFrostedColumn)?.let { return it.samplingRevision }
        }
        return -1L
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        button.measure(widthMeasureSpec, heightMeasureSpec)
        setMeasuredDimension(resolveSize(button.measuredWidth, widthMeasureSpec), resolveSize(button.measuredHeight, heightMeasureSpec))
        val width = MeasureSpec.makeMeasureSpec(measuredWidth, MeasureSpec.EXACTLY)
        val height = MeasureSpec.makeMeasureSpec(measuredHeight, MeasureSpec.EXACTLY)
        material.measure(width, height); button.measure(width, height)
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        if (changed && dialogSurface != null) updateDialogCorners()
    }

    private fun updateDialogCorners() {
        val radius = minOf(material.width, material.height) / 2f
        if (material is LiquidGlassView) material.setCornerRadius(radius)
        else (material.background as GradientDrawable).cornerRadius = radius
    }

    fun retheme(t: Float, from: Boolean, to: Boolean) {
        sourceColor = palette.color(baseColor, t, from, to)
        button.setTextColor(palette.color(textColor, t, from, to))
        (material as? LiquidGlassView)?.let { GlassMaterial.rethemeDockButton(it, sourceColor, t, from, to) }
            ?: (material.background as? GradientDrawable)?.setColor(sourceColor)
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow(); viewTreeObserver.addOnPreDrawListener(syncState)
    }
    override fun onDetachedFromWindow() {
        viewTreeObserver.removeOnPreDrawListener(syncState); super.onDetachedFromWindow()
    }

    companion object {
        fun wrap(button: TextView, baseColor: Int = R.color.surface, textColor: Int = R.color.accent): GlassActionFrame? {
            val parent = button.parent as? ViewGroup ?: return null
            if (parent is GlassActionFrame) return parent
            val index = parent.indexOfChild(button)
            val params = button.layoutParams
            parent.removeViewAt(index)
            val frame = GlassActionFrame(button, baseColor, textColor).apply { visibility = button.visibility }
            parent.addView(frame, index, params)
            return frame
        }
    }
}
