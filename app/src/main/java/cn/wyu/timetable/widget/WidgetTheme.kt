package cn.wyu.timetable.widget

import android.content.Context
import android.content.res.Configuration
import android.widget.RemoteViews
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.R
import cn.wyu.timetable.data.PrefsRepository

/** RemoteViews 在桌面进程中加载资源，固定主题必须显式指定，不能借用桌面的夜间配置。 */
internal class WidgetTheme private constructor(val key: String, private val context: Context, private val night: Boolean) {
    companion object {
        fun resolve(context: Context): WidgetTheme {
            AppCore.init(context)
            val mode = AppCore.prefs.themeMode
            val night = mode == PrefsRepository.THEME_DARK
            val config = Configuration(context.resources.configuration).apply {
                uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
                    if (night) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
            }
            return WidgetTheme(mode, context.createConfigurationContext(config), night)
        }
    }

    // 跟随系统时保留 XML 的日夜资源，由桌面重新加载，避免固定颜色反过来覆盖系统变化。
    private val fixed get() = key == PrefsRepository.THEME_LIGHT || key == PrefsRepository.THEME_DARK
    val containerLayout get() = when (key) {
        PrefsRepository.THEME_LIGHT -> R.layout.widget_list_light
        PrefsRepository.THEME_DARK -> R.layout.widget_list_dark
        else -> R.layout.widget_list
    }
    val headerLayout get() = when (key) {
        PrefsRepository.THEME_LIGHT -> R.layout.widget_item_header_light
        PrefsRepository.THEME_DARK -> R.layout.widget_item_header_dark
        else -> R.layout.widget_item_header
    }
    val courseLayout get() = when (key) {
        PrefsRepository.THEME_LIGHT -> R.layout.widget_item_course_light
        PrefsRepository.THEME_DARK -> R.layout.widget_item_course_dark
        else -> R.layout.widget_item_course
    }
    private fun color(id: Int) = context.getColor(id)

    fun applyContainer(views: RemoteViews) {
        if (!fixed) return
        views.setInt(R.id.widget_root, "setBackgroundResource", if (night) R.drawable.widget_glass_dark else R.drawable.widget_glass_light)
        views.setInt(R.id.widget_meta, "setBackgroundResource", if (night) R.drawable.widget_meta_pill_dark else R.drawable.widget_meta_pill_light)
        views.setTextColor(R.id.widget_title, color(R.color.on_surface))
        views.setTextColor(R.id.widget_meta, color(R.color.accent))
        views.setTextColor(R.id.widget_empty, color(R.color.on_surface_muted))
    }

    fun applyHeader(views: RemoteViews) {
        if (fixed) views.setTextColor(R.id.widget_header_text, color(R.color.accent))
    }

    fun applyCourse(views: RemoteViews) {
        if (!fixed) return
        views.setInt(R.id.widget_course_card, "setBackgroundResource", if (night) R.drawable.widget_course_card_dark else R.drawable.widget_course_card_light)
        views.setTextColor(R.id.widget_course_when, color(R.color.accent))
        views.setTextColor(R.id.widget_course_name, color(R.color.on_surface))
        views.setTextColor(R.id.widget_course_clock, color(R.color.on_surface_muted))
        views.setTextColor(R.id.widget_course_place, color(R.color.on_surface_muted))
    }
}
