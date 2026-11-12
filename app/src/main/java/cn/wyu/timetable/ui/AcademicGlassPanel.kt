package cn.wyu.timetable.ui

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.view.ViewGroup
import android.widget.FrameLayout
import cn.wyu.timetable.R
import com.qmdeve.liquidglass.widget.LiquidGlassView

/** 阅读卡片共用一个纯背景采样源，不把列表内容或玻璃自身再次采入。 */
internal open class AcademicGlassPanel(context: Context, source: ViewGroup, cornerDp: Int = 20) : FrameLayout(context) {
    protected val material = Glass.surface(context, cornerDp)
    private val palette = ThemePalette(context)
    private val reflection = LensReflection(context.resources.displayMetrics.density,
        GlassMaterial.controlNightFraction(context), cornerDp.toFloat())
    private val rim = GradientDrawable().apply { cornerRadius = Glass.dp(context, cornerDp).toFloat() }

    init {
        addView(material, LayoutParams(-1, -1))
        material.foreground = reflection
        (material as? LiquidGlassView)?.apply {
            setDraggableEnabled(false); setElasticEnabled(false); setTouchEffectEnabled(false)
            setRefractionHeight(Glass.dp(context, 8).toFloat())
            setRefractionOffset(Glass.dp(context, 18).toFloat())
            setBlurRadius(if (GlassMaterial.Budget.level(context) == 0) 4f else 3f)
        }
        Glass.bind(material, source)
        foreground = rim
    }

    protected fun rethemePanel(t: Float, from: Boolean, to: Boolean, muted: Boolean = false) {
        val night = (if (from) 1f - t else 0f) + (if (to) t else 0f)
        reflection.setNightFraction(night)
        (material as? LiquidGlassView)?.apply {
            setTintColorRed(.82f - .20f * night); setTintColorGreen(.86f - .19f * night)
            setTintColorBlue(.92f - .16f * night)
            setTintAlpha((.18f - .04f * night) * if (muted) .72f else 1f)
            setSurfaceAlpha(.78f)
            setSampleBackgroundColor(palette.color(R.color.app_bg, t, from, to))
        } ?: (material.background as? GradientDrawable)?.setColor(palette.color(R.color.surface, t, from, to))
        rim.setStroke(Glass.dp(context, 1), palette.color(R.color.grid_line, t, from, to))
    }
}
