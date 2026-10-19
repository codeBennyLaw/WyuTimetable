package cn.wyu.timetable.widget

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.content.res.Resources
import android.widget.RemoteViews
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.R
import cn.wyu.timetable.data.PrefsRepository

/** 外框与延后加载的列表共用不可变主题，布局默认值也不依赖桌面的 uiMode。 */
internal class WidgetTheme private constructor(val key: String, private val context: Context) {
    val night get() = when (key) {
        PrefsRepository.THEME_DARK -> true
        PrefsRepository.THEME_LIGHT -> false
        else -> (Resources.getSystem().configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
    }
    // 跟随系统保留日夜资源；应用进程不在时，桌面重新加载也能使用当前系统主题。
    val containerLayout get() = when (key) {
        PrefsRepository.THEME_DARK -> R.layout.widget_list_dark
        PrefsRepository.THEME_LIGHT -> R.layout.widget_list_light
        else -> R.layout.widget_list
    }
    val headerLayout get() = when (key) {
        PrefsRepository.THEME_DARK -> R.layout.widget_item_header_dark
        PrefsRepository.THEME_LIGHT -> R.layout.widget_item_header_light
        else -> R.layout.widget_item_header
    }
    val courseLayout get() = when (key) {
        PrefsRepository.THEME_DARK -> R.layout.widget_item_course_dark
        PrefsRepository.THEME_LIGHT -> R.layout.widget_item_course_light
        else -> R.layout.widget_item_course
    }

    fun attachTo(intent: Intent) { intent.putExtra(EXTRA_THEME, key) }

    private val fixed get() = key == PrefsRepository.THEME_LIGHT || key == PrefsRepository.THEME_DARK
    private fun textColor(light: Int, dark: Int) = context.getColor(if (night) dark else light)

    // 某些桌面会在已有层级上重放操作，不能只依靠换布局时的 XML 默认值。
    fun applyContainer(views: RemoteViews) {
        if (!fixed) return
        views.setInt(R.id.widget_root, "setBackgroundResource", if (night) R.drawable.widget_glass_dark else R.drawable.widget_glass_light)
        views.setInt(R.id.widget_meta, "setBackgroundResource", if (night) R.drawable.widget_meta_pill_dark else R.drawable.widget_meta_pill_light)
        views.setTextColor(R.id.widget_title, textColor(R.color.widget_on_surface_light, R.color.widget_on_surface_dark))
        views.setTextColor(R.id.widget_meta, textColor(R.color.widget_accent_light, R.color.widget_accent_dark))
        views.setTextColor(R.id.widget_empty, textColor(R.color.widget_on_surface_muted_light, R.color.widget_on_surface_muted_dark))
    }

    fun applyHeader(views: RemoteViews) {
        if (fixed) views.setTextColor(R.id.widget_header_text, textColor(R.color.widget_accent_light, R.color.widget_accent_dark))
    }

    fun applyCourse(views: RemoteViews) {
        if (!fixed) return
        views.setInt(R.id.widget_course_card, "setBackgroundResource", if (night) R.drawable.widget_course_card_dark else R.drawable.widget_course_card_light)
        views.setTextColor(R.id.widget_course_when, textColor(R.color.widget_accent_light, R.color.widget_accent_dark))
        views.setTextColor(R.id.widget_course_name, textColor(R.color.widget_on_surface_light, R.color.widget_on_surface_dark))
        views.setTextColor(R.id.widget_course_clock, textColor(R.color.widget_on_surface_muted_light, R.color.widget_on_surface_muted_dark))
        views.setTextColor(R.id.widget_course_place, textColor(R.color.widget_on_surface_muted_light, R.color.widget_on_surface_muted_dark))
    }

    companion object {
        private const val EXTRA_THEME = "cn.wyu.timetable.widget.THEME"

        fun resolve(context: Context): WidgetTheme {
            AppCore.init(context)
            return WidgetTheme(AppCore.prefs.themeMode, context.applicationContext)
        }

        fun fromIntent(context: Context, intent: Intent): WidgetTheme =
            intent.getStringExtra(EXTRA_THEME)?.let { WidgetTheme(it, context.applicationContext) }
                ?: resolve(context) // 升级前已绑定的服务仍可完成一次加载。
    }
}
