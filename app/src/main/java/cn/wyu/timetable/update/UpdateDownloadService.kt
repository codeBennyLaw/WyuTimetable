package cn.wyu.timetable.update

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import cn.wyu.timetable.BuildConfig
import cn.wyu.timetable.reminder.LiveNotificationManager
import cn.wyu.timetable.reminder.LiveUpdatePlatform
import cn.wyu.timetable.concurrent.AppExecutors

/** 用户点击后启动前台下载服务，切页或离开应用均不打断下载。 */
class UpdateDownloadService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private val io = AppExecutors.single("update-download")
    @Volatile private var running = false
    @Volatile private var task = 0L
    private var worker: java.util.concurrent.Future<*>? = null
    private var update: ReleaseUpdates.Update? = null
    private var latestStartId = 0
    private var lastNotificationAt = 0L
    private var progressChannel = CHANNEL
    private val notifications get() = getSystemService(NotificationManager::class.java)
    private val onDownloadState: (UpdateDownloads.State) -> Unit = { state ->
        if (state.stage == UpdateDownloads.Stage.IDLE && running) stopDownload()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        UpdateDownloads.observe(this, onDownloadState)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        latestStartId = startId
        val requestedTask = intent?.getLongExtra("task", -1L) ?: -1L
        val selected = UpdateDownloads.state.update.takeIf {
            UpdateDownloads.isCurrentTask(requestedTask) && UpdateDownloads.state.stage == UpdateDownloads.Stage.DOWNLOADING
        }
        if (running && (selected == null || task == requestedTask)) return START_NOT_STICKY

        update = selected
        if (!running) {
            // MagicOS 11 / Android 17 的第二个实时渠道会显示没有点击回调的授权按钮。
            // 复用课程胶囊渠道；通知 ID 和下载任务仍然独立。
            progressChannel = if (LiveUpdatePlatform.requiresSharedProgressChannel()) {
                LiveNotificationManager.ensureChannel(this)
                LiveNotificationManager.CHANNEL
            } else CHANNEL
            notifications.createNotificationChannel(NotificationChannel(
                CHANNEL, "应用更新", NotificationManager.IMPORTANCE_LOW
            ).apply { setShowBadge(false) })
            try {
                if (Build.VERSION.SDK_INT >= 29) {
                    startForeground(NOTIFICATION_ID, notification(0), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
                } else startForeground(NOTIFICATION_ID, notification(0))
            } catch (_: IllegalStateException) {
                selected?.let { UpdateDownloads.failed(it, ReleaseUpdates.DownloadFailure.START) }
                stopSelf(startId)
                return START_NOT_STICKY
            }
        } else {
            worker?.cancel(true)
            notifications.notify(NOTIFICATION_ID, notification(0))
        }
        // 取消可能先于 onStartCommand 到达。先兑现前台启动，再结束已取消的任务。
        if (selected == null) {
            stopDownload()
            return START_NOT_STICKY
        }
        task = requestedTask
        lastNotificationAt = 0L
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
                } else {
                    var reported = -1
                    ReleaseUpdates.download(applicationContext, selected) { percent ->
                        if (!UpdateDownloads.isCurrentTask(requestedTask) || Thread.currentThread().isInterrupted)
                            throw InterruptedException()
                        if (percent > reported) {
                            reported = percent
                            report(selected, percent, requestedTask)
                        }
                    }
                }
            }
            main.post {
                if (!running || task != requestedTask || !UpdateDownloads.isCurrentTask(requestedTask)) return@post
                running = false
                result.onSuccess { file ->
                    if (file == null) UpdateDownloads.complete(applicationContext, selected)
                    else UpdateDownloads.ready(applicationContext, selected, file)
                    val posted = runCatching {
                        notifications.notify(NOTIFICATION_ID, notification(100, finished = true, installable = file != null))
                    }.isSuccess
                    stopForeground(if (posted) STOP_FOREGROUND_DETACH else STOP_FOREGROUND_REMOVE)
                }.onFailure {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    val failure = ReleaseUpdates.downloadFailure(it)
                    UpdateDownloads.failed(selected, failure)
                    runCatching { notifications.notify(NOTIFICATION_ID, notification(0, failure = failure)) }
                }
                stopSelf(latestStartId)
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

    private fun notification(percent: Int, finished: Boolean = false, failure: ReleaseUpdates.DownloadFailure? = null,
        installable: Boolean = false): Notification =
        UpdateDownloadNotification.create(this, if (failure != null) CHANNEL else progressChannel,
            update?.version.orEmpty(), percent, finished, failure != null, installable, failure)

    override fun onTimeout(startId: Int, fgsType: Int) {
        val timedOut = activeUpdate()
        stopDownload()
        timedOut?.let { UpdateDownloads.failed(it, ReleaseUpdates.DownloadFailure.TIMEOUT) }
    }

    private fun stopDownload() {
        running = false
        worker?.cancel(true)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf(latestStartId)
    }

    private fun activeUpdate() = update.takeIf { running && UpdateDownloads.isCurrentTask(task) }

    override fun onDestroy() {
        UpdateDownloads.removeObserver(onDownloadState)
        val interrupted = activeUpdate()
        running = false
        io.shutdownNow()
        interrupted?.let { UpdateDownloads.failed(it, ReleaseUpdates.DownloadFailure.INTERRUPTED) }
        super.onDestroy()
    }

    companion object {
        const val NOTIFICATION_ID = 22010
        private const val CHANNEL = "app_updates"
    }
}
