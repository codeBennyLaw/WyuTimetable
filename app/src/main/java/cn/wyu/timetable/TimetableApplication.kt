package cn.wyu.timetable

import android.app.Application
import android.content.res.Configuration
import android.content.res.Resources
import android.util.Log
import androidx.appcompat.app.AppCompatDelegate
import cn.wyu.timetable.data.PrefsRepository
import cn.wyu.timetable.ui.timetable.TimetablePage
import cn.wyu.timetable.widget.WidgetUpdater
import java.io.File

class TimetableApplication : Application() {
    private var systemNight = Configuration.UI_MODE_NIGHT_UNDEFINED

    override fun onCreate() {
        super.onCreate()
        systemNight = Resources.getSystem().configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        installCrashLogger()
        runCatching { AppCore.init(this) }
            .onFailure { Log.e("WyuTimetable", "AppCore init failed", it) }
        runCatching { applyTheme(AppCore.prefs.themeMode) }
            .onFailure { Log.e("WyuTimetable", "theme init failed", it) }
        runCatching { TimetablePage.prewarm() }
            .onFailure { Log.e("WyuTimetable", "prewarm failed", it) }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val night = Resources.getSystem().configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        val changed = night != systemNight
        systemNight = night
        // 在桌面切换系统深浅模式时，Activity 不一定在前台。
        if (changed && AppCore.prefs.themeMode == PrefsRepository.THEME_SYSTEM) {
            WidgetUpdater.refreshFromBroadcast(this, null)
        }
    }

/** 保存启动异常，便于下次查看。 */
    private fun installCrashLogger() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                File(filesDir, "last_crash.txt").writeText(
                    buildString {
                        appendLine(error.toString())
                        error.stackTrace.joinToString("\n") { "  at $it" }
                    }
                )
            }
            previous?.uncaughtException(thread, error)
        }
    }

    companion object {
        fun applyTheme(mode: String) {
            AppCompatDelegate.setDefaultNightMode(
                when (mode) {
                    PrefsRepository.THEME_DARK -> AppCompatDelegate.MODE_NIGHT_YES
                    PrefsRepository.THEME_LIGHT -> AppCompatDelegate.MODE_NIGHT_NO
                    else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
                }
            )
        }
    }
}
