package cn.wyu.timetable.update

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import cn.wyu.timetable.MainActivity
import cn.wyu.timetable.reminder.LiveUpdatePlatform

/** 下载期间自动请求实时进度，结束后使用普通结果通知。 */
internal object UpdateDownloadNotification {
    fun create(context: Context, channel: String, version: String, percent: Int,
        finished: Boolean = false, failed: Boolean = false): Notification {
        val downloading = !finished && !failed
        val progress = percent.coerceIn(0, 100)
        val open = PendingIntent.getActivity(context, UpdateDownloadService.NOTIFICATION_ID,
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val builder = Notification.Builder(context, channel)
            .setSmallIcon(if (downloading) android.R.drawable.stat_sys_download else android.R.drawable.stat_sys_download_done)
            .setContentTitle(if (failed) "更新下载失败" else if (finished) "更新已下载" else "正在下载更新")
            .setContentText(if (failed) "点击返回应用重试" else if (finished) "点击返回应用安装"
                else "版本 $version · $progress%")
            .setContentIntent(open)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setOngoing(downloading)
            .setAutoCancel(!downloading)
        if (!downloading) return builder.build()

        builder.setCategory(Notification.CATEGORY_PROGRESS).setProgress(100, progress, false)
        if (Build.VERSION.SDK_INT >= 31) {
            builder.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        }
        return LiveUpdatePlatform.buildProgress(builder, progress, "$progress%")
    }
}
