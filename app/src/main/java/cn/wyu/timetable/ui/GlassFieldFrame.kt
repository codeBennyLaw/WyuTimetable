package cn.wyu.timetable.ui

import android.graphics.Canvas
import android.graphics.Matrix
import android.view.View
import android.graphics.drawable.GradientDrawable
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import cn.wyu.timetable.R
import cn.wyu.timetable.ui.dialog.DialogFrostedColumn
import com.qmdeve.liquidglass.GlassSource
import com.qmdeve.liquidglass.widget.LiquidGlassView

/** 液态玻璃与原生编辑器共享位移和形变。 */
internal class GlassFieldFrame(private val field: EditText, private val dockScene: ViewGroup? = null) :
    FrameLayout(field.context), GlassSource {
    internal val material = Glass.dockButton(context, 24)
    private val glass = material as? LiquidGlassView
    private var surfaceColor = 0
    private var floatingColumn: DialogFrostedColumn? = null
    private var dialogSurface: ViewGroup? = null
    private val sampleTransform = Matrix()
    private val sampleStep = Matrix()
    private var holdingGesture = false

    internal fun holdGesture(held: Boolean) {
        holdingGesture = held
        parent?.requestDisallowInterceptTouchEvent(held)
    }

    override fun requestDisallowInterceptTouchEvent(disallowIntercept: Boolean) {
        super.requestDisallowInterceptTouchEvent(disallowIntercept || holdingGesture)
    }

    internal fun bindDialogSurface(surface: ViewGroup) {
        dialogSurface = surface
        invalidate()
    }

    internal fun moveWithGlass(frame: GlassMaterial.PullFrame) {
        translationX = frame.offsetX; translationY = frame.offsetY
        scaleX = frame.scaleX; scaleY = frame.scaleY
        val moving = frame.offsetX != 0f || frame.offsetY != 0f || frame.scaleX != 1f || frame.scaleY != 1f
        if (moving && floatingColumn == null) {
            floatingColumn = generateSequence(parent as? View) { it.parent as? View }
                .filterIsInstance<DialogFrostedColumn>().firstOrNull()
            floatingColumn?.floatField(this)
            invalidate()
        }
        if (!moving) finishFloating()
        floatingColumn?.invalidate()
    }

    private fun finishFloating() {
        floatingColumn?.let { column -> floatingColumn = null; column.releaseField(this); invalidate() }
    }

    override fun draw(canvas: Canvas) {
        if (floatingColumn == null) super.draw(canvas)
    }

    internal fun drawInFront(canvas: Canvas) {
        super.draw(canvas)
    }

    override fun onDetachedFromWindow() {
        finishFloating()
        super.onDetachedFromWindow()
    }

    init {
        setWillNotDraw(false)
        clipChildren = false
        clipToPadding = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        material.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        material.isFocusable = false
        if (glass == null) material.background = GradientDrawable()
        else glass.foreground = LensReflection(resources.displayMetrics.density, singleRim = true)
        Glass.bind(material, dockScene ?: this)
        field.background = null
        addView(material, LayoutParams(-1, -1))
        addView(field, LayoutParams(-1, -1))
        FieldTouchFeedback.install(field, this, material)
        val night = Glass.isNight(context)
        retheme(ThemePalette(context), 1f, night, night)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val radius = minOf(w, h) / 2f
        glass?.setCornerRadius(radius) ?: run {
            (material.background as GradientDrawable).cornerRadius = radius
        }
    }

    override fun drawGlassSource(canvas: Canvas) {
        canvas.drawColor(surfaceColor)
        dialogSurface?.let { surface ->
            cn.wyu.timetable.ui.dialog.DialogButtonScene.drawBelow(canvas, surface, this, sampleTransform, sampleStep)
        }
    }

    override fun getGlassSourceRevision(): Long {
        val surface = dialogSurface ?: return -1L
        if (surface is DialogFrostedColumn) return surface.samplingRevision
        for (index in 0 until surface.childCount) {
            (surface.getChildAt(index) as? DialogFrostedColumn)?.let { return it.samplingRevision }
        }
        return -1L
    }

    fun retheme(palette: ThemePalette, fraction: Float, from: Boolean, to: Boolean) {
        fun color(id: Int) = palette.color(id, fraction, from, to)
        val night = (if (from) 1f - fraction else 0f) + (if (to) fraction else 0f)
        val background = color(R.color.app_bg)
        surfaceColor = ThemePalette.blend(background, color(R.color.on_surface), .065f + .02f * night)
        glass?.let { GlassMaterial.rethemeDockButton(it, if (dockScene != null) background else surfaceColor, night) }
            ?: (material.background as GradientDrawable).setColor(surfaceColor)
        Widgets.rethemeField(field, color(R.color.on_surface), color(R.color.on_surface_muted), color(R.color.accent))
    }

    fun setSamplingEnabled(enabled: Boolean) { glass?.setSamplingEnabled(enabled) }

    companion object {
        fun wrap(field: EditText): GlassFieldFrame {
            val parent = field.parent as ViewGroup
            if (parent is GlassFieldFrame) return parent
            val index = parent.indexOfChild(field)
            val params = field.layoutParams
            parent.removeViewAt(index)
            return GlassFieldFrame(field).also { parent.addView(it, index, params) }
        }
    }
}
