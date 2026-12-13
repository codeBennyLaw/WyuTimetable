package cn.wyu.timetable.ui

import android.graphics.Canvas
import android.graphics.drawable.GradientDrawable
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import cn.wyu.timetable.R
import com.qmdeve.liquidglass.GlassSource
import com.qmdeve.liquidglass.widget.LiquidGlassView

/** The glass moves under the native editor, whose touch and text coordinates stay fixed. */
internal class GlassFieldFrame(private val field: EditText, private val dockScene: ViewGroup? = null) :
    FrameLayout(field.context), GlassSource {
    internal val material = if (dockScene != null) Glass.dockButton(context, 24) else Glass.surface(context, 24)
    private val glass = material as? LiquidGlassView
    private var surfaceColor = 0

    init {
        clipChildren = false
        clipToPadding = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        material.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        material.isFocusable = false
        if (dockScene == null) glass?.let { GlassMaterial.applyInteractive(it, GlassMaterial.Tier.ACCENT, context, 24) }
        if (glass == null) material.background = GradientDrawable()
        Glass.bind(material, dockScene ?: this)
        field.background = null
        addView(material, LayoutParams(-1, -1))
        addView(field, LayoutParams(-1, -1))
        FieldTouchFeedback.install(field, material, dockAction = dockScene != null)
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

    override fun drawGlassSource(canvas: Canvas) = canvas.drawColor(surfaceColor)

    fun retheme(palette: ThemePalette, fraction: Float, from: Boolean, to: Boolean) {
        fun color(id: Int) = palette.color(id, fraction, from, to)
        val night = (if (from) 1f - fraction else 0f) + (if (to) fraction else 0f)
        val background = color(R.color.app_bg)
        surfaceColor = ThemePalette.blend(background, color(R.color.on_surface), .065f + .02f * night)
        glass?.let {
            if (dockScene != null) {
                GlassMaterial.rethemeDockButton(it, background, fraction, from, to)
            } else {
                GlassMaterial.rethemeBorderlessControl(it, surfaceColor, night, tintAlpha = .27f - .10f * night)
            }
        } ?: (material.background as GradientDrawable).setColor(surfaceColor)
        Widgets.rethemeField(field, color(R.color.on_surface), color(R.color.on_surface_muted), color(R.color.accent))
    }

    fun setSamplingEnabled(enabled: Boolean) { glass?.setSamplingEnabled(enabled) }

    companion object {
        fun wrap(field: EditText) {
            val parent = field.parent as ViewGroup
            if (parent is GlassFieldFrame) return
            val index = parent.indexOfChild(field)
            val params = field.layoutParams
            parent.removeViewAt(index)
            parent.addView(GlassFieldFrame(field), index, params)
        }
    }
}
