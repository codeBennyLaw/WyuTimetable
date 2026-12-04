package cn.wyu.timetable

import android.content.Context
import android.content.Intent

/** 通知复用独立的主任务，避免叠出多个主界面或覆盖当前标签页。 */
internal object MainActivityLaunch {
    const val ACTION_INSTALL_UPDATE = "cn.wyu.timetable.action.INSTALL_UPDATE"

    fun intent(context: Context): Intent = Intent(context, MainActivity::class.java)
        .setAction(Intent.ACTION_MAIN)
        .addCategory(Intent.CATEGORY_LAUNCHER)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
}
