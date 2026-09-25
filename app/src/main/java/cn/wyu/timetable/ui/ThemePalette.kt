package cn.wyu.timetable.ui

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.View

/** 根据主题读取颜色。 */
class ThemePalette(context: Context) {
    private val resources = context.resources
    private val day = Configuration(resources.configuration).apply {
        uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or Configuration.UI_MODE_NIGHT_NO
    }
    private val night = Configuration(resources.configuration).apply {
        uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or Configuration.UI_MODE_NIGHT_YES
    }
    private val dayContext = context.createConfigurationContext(day)
    private val nightContext = context.createConfigurationContext(night)
    private val dayColors = mutableMapOf<Int, Int>()
    private val nightColors = mutableMapOf<Int, Int>()

    fun color(resId: Int, fraction: Float, startNight: Boolean, endNight: Boolean): Int {
        val start = resolved(resId, startNight)
        val end = resolved(resId, endNight)
        return blend(start, end, fraction)
    }

    private fun resolved(resId: Int, isNight: Boolean): Int {
        val cache = if (isNight) nightColors else dayColors
        return cache.getOrPut(resId) { (if (isNight) nightContext else dayContext).getColor(resId) }
    }

    companion object {
        fun blend(start: Int, end: Int, fraction: Float): Int {
            val t = fraction.coerceIn(0f, 1f)
            fun channel(a: Int, b: Int) = (a + (b - a) * t + 0.5f).toInt()
            return Color.argb(
                channel(Color.alpha(start), Color.alpha(end)),
                channel(Color.red(start), Color.red(end)),
                channel(Color.green(start), Color.green(end)),
                channel(Color.blue(start), Color.blue(end))
            )
        }

/** 匹配背景的 315 度渐变。 */
        fun backdrop(view: View, fraction: Float, startNight: Boolean, endNight: Boolean) {
            fun gradient(day: Int, night: Int): Int = blend(
                if (startNight) night else day,
                if (endNight) night else day,
                fraction
            )
            val drawable = view.background as? GradientDrawable ?: GradientDrawable().also {
                view.background = it
            }
            drawable.orientation = GradientDrawable.Orientation.TL_BR
            drawable.colors = intArrayOf(
                gradient(0xFFE4EEF8.toInt(), 0xFF090D13.toInt()),
                gradient(0xFFF2F8FC.toInt(), 0xFF111925.toInt()),
                gradient(0xFFFCFEFF.toInt(), 0xFF1A2432.toInt())
            )
        }
    }
}
