package cn.wyu.timetable.widget

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.content.res.Resources
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.R
import cn.wyu.timetable.data.PrefsRepository

/** 外框与延后加载的列表共用不可变主题，布局默认值也不依赖桌面的 uiMode。 */
internal class WidgetTheme private constructor(val key: String) {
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

    companion object {
        private const val EXTRA_THEME = "cn.wyu.timetable.widget.THEME"

        fun resolve(context: Context): WidgetTheme {
            AppCore.init(context)
            return WidgetTheme(AppCore.prefs.themeMode)
        }

        fun fromIntent(context: Context, intent: Intent): WidgetTheme =
            intent.getStringExtra(EXTRA_THEME)?.let(::WidgetTheme)
                ?: resolve(context) // 升级前已绑定的服务仍可完成一次加载。
    }
}
