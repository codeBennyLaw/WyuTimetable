package cn.wyu.timetable.update

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.os.Build
import cn.wyu.timetable.MainActivityLaunch
import cn.wyu.timetable.reminder.LiveUpdatePlatform

/** 下载和等待安装共用一个实时通知，失败时结束实时状态。 */
internal object UpdateDownloadNotification {
    fun create(context: Context, channel: String, version: String, percent: Int,
        finished: Boolean = false, failed: Boolean = false, installable: Boolean = false,
        failure: ReleaseUpdates.DownloadFailure? = null): Notification {
        val downloading = !finished && !failed
        val ready = finished && !failed && installable
        val keepLive = downloading || (finished && !failed && LiveUpdatePlatform.isSupported())
        val progress = if (finished) 100 else percent.coerceIn(0, 100)
        val intent = MainActivityLaunch.intent(context)
        if (ready) intent.action = MainActivityLaunch.ACTION_INSTALL_UPDATE
        val open = PendingIntent.getActivity(context, UpdateDownloadService.NOTIFICATION_ID,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val builder = Notification.Builder(context, channel)
            .setSmallIcon(if (downloading) android.R.drawable.stat_sys_download else android.R.drawable.stat_sys_download_done)
            .setContentTitle(if (failed) failure?.label ?: "更新下载失败" else if (finished) "更新已下载" else "正在下载更新")
            .setContentText(when {
                failed -> "点击返回应用重试"
                ready -> "点击安装更新"
                finished -> "点击返回应用"
                version.isEmpty() -> "$progress%"
                else -> "版本 $version · $progress%"
            })
            .setContentIntent(open)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setOngoing(keepLive)
            .setAutoCancel(!keepLive)
        if (ready) builder.addAction(Notification.Action.Builder(null, "安装", open).build())
        if (!keepLive) return builder.build()

        builder.setCategory(Notification.CATEGORY_PROGRESS).setProgress(100, progress, false)
        if (downloading && Build.VERSION.SDK_INT >= 31) {
            builder.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        }
        return LiveUpdatePlatform.buildProgress(builder, progress, when {
            ready -> "待安装"
            finished -> "已完成"
            else -> "$progress%"
        })
    }
}
