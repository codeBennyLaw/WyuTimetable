package cn.wyu.timetable.ui

import android.content.Context
import android.content.res.Configuration
import android.util.TypedValue
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.data.PrefsRepository

/** 只覆盖应用窗口的字号配置，保留系统密度、语言和主题。 */
object AppFontScale {
    val percent: Int get() = AppCore.prefs.appFontPercent

    fun wrap(context: Context, percent: Int = this.percent): Context =
        context.createConfigurationContext(configuration(context.resources.configuration, percent))

    fun configuration(source: Configuration, percent: Int = this.percent): Configuration =
        Configuration(source).apply {
            fontScale = percent.coerceIn(PrefsRepository.MIN_FONT_PERCENT, PrefsRepository.MAX_FONT_PERCENT) / 100f
        }

    fun previewSize(context: Context, sp: Float, percent: Int): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp, wrap(context, percent).resources.displayMetrics)
}
