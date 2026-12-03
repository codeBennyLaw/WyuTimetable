package cn.wyu.timetable.ui

import android.content.Context
import android.content.res.Configuration
import android.util.TypedValue
import android.widget.TextView
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.R
import cn.wyu.timetable.data.PrefsRepository
import kotlin.math.roundToInt

/** 只覆盖应用窗口的字号配置，保留系统密度、语言和主题。 */
object AppFontScale {
    val percent: Int get() = AppCore.prefs.appFontPercent
    internal val factor: Float get() = factor(percent)

    fun wrap(context: Context, percent: Int = this.percent): Context =
        context.createConfigurationContext(configuration(context.resources.configuration, percent))

    fun configuration(source: Configuration, percent: Int = this.percent): Configuration =
        Configuration(source).apply {
            fontScale = factor(percent)
        }

    /** 应用的 100% 对应未缩放的逻辑字号。只用显示密度换算像素。 */
    fun textSizePx(context: Context, size: Float, percent: Int = this.percent): Float =
        size * context.resources.displayMetrics.density * factor(percent)

    private fun factor(percent: Int): Float =
        percent.coerceIn(PrefsRepository.MIN_FONT_PERCENT, PrefsRepository.MAX_FONT_PERCENT) / 100f
}

internal data class AppTextSize(val size: Float, val autoSizes: IntRange? = null) {
    fun applyAutoSize(view: TextView, pixelsPerUnit: Float) {
        val presets = autoSizes ?: return
        view.setAutoSizeTextTypeUniformWithPresetSizes(
            presets.map { (it * pixelsPerUnit).roundToInt().coerceAtLeast(1) }.distinct().toIntArray(),
            TypedValue.COMPLEX_UNIT_PX
        )
    }
}

internal var TextView.appTextSize: AppTextSize?
    get() = getTag(R.id.app_text_size) as? AppTextSize
    private set(value) = setTag(R.id.app_text_size, value)

internal fun TextView.setAppTextSize(size: Float) {
    appTextSize = AppTextSize(size)
    setTextSize(TypedValue.COMPLEX_UNIT_PX, AppFontScale.textSizePx(context, size))
}

internal fun TextView.setAppAutoSize(sizes: IntRange) {
    val spec = AppTextSize(sizes.last.toFloat(), sizes)
    appTextSize = spec
    setTextSize(TypedValue.COMPLEX_UNIT_PX, AppFontScale.textSizePx(context, spec.size))
    spec.applyAutoSize(this, AppFontScale.textSizePx(context, 1f))
}
