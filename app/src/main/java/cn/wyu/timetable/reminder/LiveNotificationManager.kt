package cn.wyu.timetable.reminder

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.widget.RemoteViews
import androidx.core.app.NotificationCompat
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.BuildConfig
import cn.wyu.timetable.R
import cn.wyu.timetable.MainActivity
import cn.wyu.timetable.data.StoredCourse
import cn.wyu.timetable.reminder.vendor.VendorCompatibility
import cn.wyu.timetable.reminder.vendor.VendorDetector
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** 使用标准 Android API 的课程倒计时通知。 */
object LiveNotificationManager {
    const val CHANNEL = "class_live_v2"
    private const val NOTIFICATION_ID = 9001
    private const val TEST_SYSTEM_ID = 9101
    private const val TEST_LIVE_ID = 9102
    private const val TEST_CHANNEL = "notification_test"
    private val appIcon = R.drawable.ic_notification
    private val zone = ZoneId.of("Asia/Shanghai")
    private val timeFormatter = DateTimeFormatter.ofPattern("HH:mm")

    fun compatibility(context: Context): VendorCompatibility = VendorDetector.detect()

/** 所有厂商均以标准 Android 通知作为保底。 */
    fun vendorStatus(context: Context): String = compatibility(context).explanation

    fun canPostPromotedNotifications(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < 36) return false
        val manager = context.getSystemService(NotificationManager::class.java)
        return runCatching {
            manager.javaClass.getMethod("canPostPromotedNotifications")
                .invoke(manager) as Boolean
        }.getOrDefault(false)
    }

    private fun promotedSettingsIntent(context: Context): Intent =
        Intent("android.settings.APP_NOTIFICATION_PROMOTION_SETTINGS")
            .putExtra("android.provider.extra.APP_PACKAGE", context.packageName)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun canOpenPromotedNotificationSettings(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < 36) return false
        return promotedSettingsIntent(context).resolveActivity(context.packageManager) != null
    }

    fun openPromotedNotificationSettings(context: Context): Boolean {
        if (!canOpenPromotedNotificationSettings(context)) return false
        return runCatching {
            context.startActivity(promotedSettingsIntent(context))
            true
        }.getOrDefault(false)
    }

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= 26) {
            val manager = context.getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, "上下课实时通知", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "课前和下课倒计时胶囊通知"
                    setShowBadge(false)
                    setSound(null, null)
                    enableVibration(false)
                }
            )
            // v1 was IMPORTANCE_LOW; v2 gives OEM live surfaces a usable channel.
        }
    }

    fun refresh(context: Context) {
        AppCore.init(context)
        if (!AppCore.prefs.liveNotificationEnabled && !AppCore.prefs.liveEndNotificationEnabled ||
            !context.getSystemService(NotificationManager::class.java).areNotificationsEnabled()) {
            cancel(context)
            return
        }
        ensureChannel(context)
        val prefs = AppCore.prefs
        val courses = AppCore.courses.displayedDatedCourses()
        val now = System.currentTimeMillis()
        val lead = prefs.liveLeadMinutes
        val duration = prefs.liveDurationMinutes

        // 开启下课提醒时优先显示当前课程和下课倒计时。
        val current = if (prefs.liveEndNotificationEnabled) {
            courses.asSequence().mapNotNull { course ->
                val start = startEpochMillis(course) ?: return@mapNotNull null
                val end = endEpochMillis(course) ?: return@mapNotNull null
                if (start <= now && now < end) Triple(course, start, end) else null
            }.minByOrNull { it.second }
        } else null

        val next: StoredCourse
        val countdownTarget: Long
        val window: LiveNotificationWindow.Window
        val title: String
        val detailPrefix: String
        if (current != null) {
            next = current.first
            countdownTarget = current.third
            window = LiveNotificationWindow.Window(current.second, current.third)
            title = "当前课程"
            detailPrefix = "距离下课"
        } else {
            if (!prefs.liveNotificationEnabled) {
                cancel(context)
                return
            }
            val candidate = LiveNotificationWindow.nextCandidate(
                courses, now, lead, duration
            ) { startEpochMillis(it) }
            if (candidate == null) {
                cancel(context)
                return
            }
            next = candidate.course
            countdownTarget = candidate.startMillis
            window = candidate.window
            title = "下节课倒计时"
            detailPrefix = "距离上课"

        // 提前刷新时保留后续闹钟。
            if (!window.isVisible(now)) {
                clearNotification(context)
                LiveTickReceiver.scheduleNext(context, window)
                return
            }
        }

        val openApp = PendingIntent.getActivity(
            context, 0, Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        // 紧凑区域显示系统倒计时，课程详情放在展开内容中。
        val text = buildString {
            append(next.name)
            append(" · ")
            append(next.location.ifBlank { "地点待定" })
            append(" · ")
            append(if (current != null) next.endTime.take(5) else next.startTime.take(5))
            append(if (current != null) " 下课" else " 开始")
        }
        val timeout = (window.closesAt - System.currentTimeMillis()).coerceAtLeast(1L)
        val progressMax = (countdownTarget - window.opensAt).coerceAtLeast(1L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        val progress = (now - window.opensAt).coerceIn(0L, progressMax.toLong()).toInt()
        val expanded = expandedView(
            context, title, next, detailPrefix, countdownTarget, progressMax, progress
        )
        val notification = if (Build.VERSION.SDK_INT >= 36) {
            buildAndroid16Notification(
                context, title, text, progressMax,
                progress, countdownTarget, timeout, openApp, expanded = expanded
            )
        } else {
            NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(appIcon)
                .setLargeIcon(BitmapFactory.decodeResource(context.resources, R.mipmap.ic_launcher))
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(NotificationCompat.DecoratedCustomViewStyle())
                .setCustomBigContentView(expanded)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(true)
                .setWhen(countdownTarget)
                .setUsesChronometer(true)
                .setChronometerCountDown(true)
                .setCategory(NotificationCompat.CATEGORY_EVENT)
                .setSubText("五邑课表 · 实时课程")
                .addExtras(liveUpdateExtras(context))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setProgress(progressMax, progress, false)
                .setTimeoutAfter(timeout)
                .setContentIntent(openApp)
                .build()
        }
        context.getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification)
        LiveTickReceiver.scheduleNext(context, window)
    }

    private fun buildAndroid16Notification(
        context: Context,
        title: String,
        text: String,
        max: Int,
        progress: Int,
        countdownTarget: Long,
        timeout: Long,
        openApp: PendingIntent,
        channel: String = CHANNEL,
        expanded: RemoteViews? = null
    ): Notification {
        val manager = context.getSystemService(NotificationManager::class.java)
        val builder = Notification.Builder(context, channel)
            .setSmallIcon(appIcon)
            .setLargeIcon(BitmapFactory.decodeResource(context.resources, R.mipmap.ic_launcher))
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.DecoratedCustomViewStyle())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(true)
            .setWhen(countdownTarget)
            .setUsesChronometer(true)
            .setChronometerCountDown(true)
            .setCategory(Notification.CATEGORY_EVENT)
            .setSubText("五邑课表 · 实时课程")
            .setExtras(liveUpdateExtras(context))
            .setProgress(max, progress, false)
            .setTimeoutAfter(timeout)
            .setContentIntent(openApp)
        expanded?.let(builder::setCustomBigContentView)
        val canPromote = runCatching {
            manager.javaClass.getMethod("canPostPromotedNotifications")
                .invoke(manager) as Boolean
        }.getOrDefault(false)
        if (canPromote) {
            runCatching {
                builder.javaClass.getMethod(
                    "setRequestPromotedOngoing",
                    Boolean::class.javaPrimitiveType
                ).invoke(builder, true)
            }
        }
        return builder.build()
    }

    /**
     * 给系统和国内 ROM 提供一致的持续通知语义：厂商是否把它提升为胶囊仍由系统策略决定。
     * 不依赖私有 SDK，避免在荣耀、OPPO、小米设备上因缺少签名/准入而崩溃。
     */
    private fun liveUpdateExtras(context: Context): Bundle = Bundle().apply {
        putBoolean("android.requestPromotedOngoing", true)
        putString("android.liveUpdate.appName", context.getString(R.string.app_name))
        putString("android.liveUpdate.kind", "course_countdown")
        putBoolean("android.liveUpdate.ongoing", true)
    }

    private fun expandedView(
        context: Context,
        title: String,
        course: StoredCourse,
        detailPrefix: String,
        countdownTarget: Long,
        progressMax: Int,
        progress: Int
    ): RemoteViews = RemoteViews(context.packageName, R.layout.notification_live_expanded).apply {
        setImageViewResource(R.id.live_icon, R.mipmap.ic_launcher)
        setTextViewText(R.id.live_phase, title)
        setTextViewText(R.id.live_course, course.name)
        setTextViewText(
            R.id.live_detail,
            "${course.startTime.take(5)}-${course.endTime.take(5)} · ${course.location.ifBlank { "地点待定" }}"
        )
        val base = SystemClock.elapsedRealtime() +
            (countdownTarget - System.currentTimeMillis()).coerceAtLeast(0L)
        setChronometer(R.id.live_countdown, base, "$detailPrefix %s", true)
        setChronometerCountDown(R.id.live_countdown, true)
        setProgressBar(R.id.live_progress, progressMax, progress, false)
    }

/** 调试冒烟测试不读取课程和提醒偏好。 */
    fun postDebugTest(context: Context, live: Boolean): Boolean {
        if (!BuildConfig.DEBUG) return false
        val manager = context.getSystemService(NotificationManager::class.java)
        if (!manager.areNotificationsEnabled()) return false
        val channel = if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(NotificationChannel(
                TEST_CHANNEL, "通知测试", NotificationManager.IMPORTANCE_LOW
            ).apply { setShowBadge(false) })
            TEST_CHANNEL
        } else CHANNEL
        val title = if (live) "Live Update 测试信息" else "系统通知测试"
        val text = if (live) "这是胶囊提示测试，不包含课程数据。" else "通知已成功触发。"
        val openApp = PendingIntent.getActivity(
            context, if (live) TEST_LIVE_ID else TEST_SYSTEM_ID,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = if (live && Build.VERSION.SDK_INT >= 36) {
            buildAndroid16Notification(context, title, text, 30_000, 0, 0L, 30_000L, openApp, channel)
        } else {
            NotificationCompat.Builder(context, channel)
                .setSmallIcon(appIcon)
                .setLargeIcon(BitmapFactory.decodeResource(context.resources, R.mipmap.ic_launcher))
                .setContentTitle(title)
                .setContentText(text)
                .setOngoing(live)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setTimeoutAfter(30_000L)
                .setContentIntent(openApp)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .build()
        }
        manager.notify(if (live) TEST_LIVE_ID else TEST_SYSTEM_ID, notification)
        return true
    }

    fun cancel(context: Context) {
        clearNotification(context)
        LiveTickReceiver.cancel(context)
    }

    private fun clearNotification(context: Context) {
        context.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
    }

    fun startEpochMillis(course: StoredCourse): Long? {
        val date = runCatching { LocalDate.parse(course.date) }.getOrNull() ?: return null
        val time = runCatching { LocalDateTime.parse("${course.date} ${course.startTime.take(5)}",
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")) }.getOrNull()
            ?: return null
        return time.atZone(zone).toInstant().toEpochMilli().takeIf { date.toString() == course.date }
    }

    fun endEpochMillis(course: StoredCourse): Long? {
        val date = runCatching { LocalDate.parse(course.date) }.getOrNull() ?: return null
        val time = runCatching { LocalDateTime.parse("${course.date} ${course.endTime.take(5)}",
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")) }.getOrNull()
            ?: return null
        return time.atZone(zone).toInstant().toEpochMilli()
            .takeIf { date.toString() == course.date }
    }

    fun formatTime(millis: Long): String =
        LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(millis), zone).format(timeFormatter)
}
