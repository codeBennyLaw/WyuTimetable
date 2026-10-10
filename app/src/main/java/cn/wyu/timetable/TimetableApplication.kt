package cn.wyu.timetable

import android.app.Application
import android.util.Log
import androidx.appcompat.app.AppCompatDelegate
import cn.wyu.timetable.data.PrefsRepository
import cn.wyu.timetable.ui.TimetablePage
import cn.wyu.timetable.ui.AgendaPage
import java.io.File

class TimetableApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        installCrashLogger()
        runCatching { AppCore.init(this) }
            .onFailure { Log.e("WyuTimetable", "AppCore init failed", it) }
        runCatching { applyTheme(AppCore.prefs.themeMode) }
            .onFailure { Log.e("WyuTimetable", "theme init failed", it) }
        runCatching { TimetablePage.prewarm() }
            .onFailure { Log.e("WyuTimetable", "prewarm failed", it) }
        runCatching { AgendaPage.prewarm() }
            .onFailure { Log.e("WyuTimetable", "agenda prewarm failed", it) }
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
