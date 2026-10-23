package cn.wyu.timetable

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import cn.wyu.timetable.ui.BottomPillBar
import java.util.UUID

/** 静态快捷方式的独立入口，隔离桌面附带的 CLEAR_TASK，再复用主界面的任务。 */
class LauncherShortcutActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            if (tabFor(intent?.action) != null) {
                startActivity(Intent(this, MainActivity::class.java).apply {
                    action = intent.action
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    putExtra(EXTRA_REQUEST, UUID.randomUUID().toString())
                })
            }
        } finally { finish() }
    }

    companion object {
        const val ACTION_TIMETABLE = "cn.wyu.timetable.action.OPEN_TIMETABLE"
        const val ACTION_AGENDA = "cn.wyu.timetable.action.OPEN_AGENDA"
        internal const val EXTRA_REQUEST = "cn.wyu.timetable.extra.SHORTCUT_REQUEST"

        internal fun tabFor(action: String?): BottomPillBar.Tab? = when (action) {
            ACTION_TIMETABLE -> BottomPillBar.Tab.TIMETABLE
            ACTION_AGENDA -> BottomPillBar.Tab.AGENDA
            else -> null
        }
    }
}
