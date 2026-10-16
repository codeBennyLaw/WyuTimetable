package cn.wyu.timetable.update

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import cn.wyu.timetable.BuildConfig
import cn.wyu.timetable.MainActivity
import org.json.JSONObject
import java.util.concurrent.Executors

/** 用户点击后启动前台下载服务，切页或离开应用均不打断下载。 */
class UpdateDownloadService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    @Volatile private var running = false
    @Volatile private var task = 0L
    private var worker: java.util.concurrent.Future<*>? = null
    private var update: ReleaseUpdates.Update? = null
    private var lastNotificationAt = 0L
    private val notifications get() = getSystemService(NotificationManager::class.java)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val requestedTask = intent?.getLongExtra("task", -1L) ?: -1L
        if (!UpdateDownloads.isCurrentTask(requestedTask)) {
            if (!running) stopSelf()
            return START_NOT_STICKY
        }
        if (running && task == requestedTask) return START_NOT_STICKY
        worker?.cancel(true)
        task = requestedTask
        val selected = runCatching {
            UpdateDownloads.decode(JSONObject(intent?.getStringExtra("update") ?: error("缺少版本")))
        }.getOrNull() ?: run { stopSelf(); return START_NOT_STICKY }
        update = selected
        notifications.createNotificationChannel(NotificationChannel(
            CHANNEL, "应用更新", NotificationManager.IMPORTANCE_LOW
        ).apply { setShowBadge(false) })
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIFICATION_ID, notification(0), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            } else startForeground(NOTIFICATION_ID, notification(0))
        } catch (_: Exception) {
            UpdateDownloads.failed(selected)
            stopSelf()
            return START_NOT_STICKY
        }
        running = true
        worker = io.submit {
            val result = runCatching {
                if (BuildConfig.DEBUG) {
                    // 复用服务和浮窗，调试时不下载文件、不启动安装器。
                    for (percent in 0..100 step 2) {
                        Thread.sleep(120L)
                        report(selected, percent, requestedTask)
                    }
                    null
                } else ReleaseUpdates.download(applicationContext, selected) { report(selected, it, requestedTask) }
            }
            main.post {
                if (!running || task != requestedTask || !UpdateDownloads.isCurrentTask(requestedTask)) return@post
                running = false
                stopForeground(STOP_FOREGROUND_REMOVE)
                result.onSuccess { file ->
                    if (file == null) UpdateDownloads.complete(selected)
                    else {
                        runCatching { notifications.notify(NOTIFICATION_ID, notification(100, finished = true)) }
                        UpdateDownloads.ready(applicationContext, selected, file)
                    }
                }.onFailure {
                    UpdateDownloads.failed(selected)
                    runCatching { notifications.notify(NOTIFICATION_ID, notification(0, failed = true)) }
                }
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private fun report(selected: ReleaseUpdates.Update, percent: Int, requestedTask: Long) {
        if (!running || task != requestedTask || !UpdateDownloads.isCurrentTask(requestedTask) ||
            Thread.currentThread().isInterrupted) throw InterruptedException()
        main.post {
            if (!running || task != requestedTask || !UpdateDownloads.isCurrentTask(requestedTask)) return@post
            UpdateDownloads.progress(selected, percent)
            val now = SystemClock.elapsedRealtime()
            if (now - lastNotificationAt >= 600L) {
                lastNotificationAt = now
                runCatching { notifications.notify(NOTIFICATION_ID, notification(percent.coerceAtMost(99))) }
            }
        }
    }

    private fun notification(percent: Int, finished: Boolean = false, failed: Boolean = false): Notification {
        val open = PendingIntent.getActivity(this, NOTIFICATION_ID,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(if (failed) "更新下载失败" else if (finished) "更新已下载" else "正在下载更新")
            .setContentText(if (failed) "点击返回应用重试" else if (finished) "点击返回应用安装" else "$percent%")
            .setContentIntent(open).setOnlyAlertOnce(true)
            .setOngoing(!finished && !failed).setAutoCancel(finished || failed)
            .apply { if (!finished && !failed) setProgress(100, percent, false) }
            .build()
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        interruptDownload()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun interruptDownload() {
        if (running) {
            running = false
            if (UpdateDownloads.isCurrentTask(task)) update?.let(UpdateDownloads::failed)
        }
        io.shutdownNow()
    }

    override fun onDestroy() {
        interruptDownload()
        super.onDestroy()
    }

    companion object {
        const val NOTIFICATION_ID = 22010
        private const val CHANNEL = "app_updates"
    }
}
