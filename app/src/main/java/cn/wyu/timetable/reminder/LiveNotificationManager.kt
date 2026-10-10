package cn.wyu.timetable.reminder

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.widget.RemoteViews
import androidx.core.app.NotificationCompat
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.BuildConfig
import cn.wyu.timetable.R
import cn.wyu.timetable.MainActivity
import cn.wyu.timetable.data.StoredCourse
import cn.wyu.timetable.data.Exam
import cn.wyu.timetable.reminder.vendor.VendorCompatibility
import cn.wyu.timetable.reminder.vendor.VendorDetector
import java.time.Instant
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
    private val courseTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

    private data class LiveEntry(
        val title: String, val location: String, val time: String,
        val start: Long, val end: Long, val exam: Boolean
    )

    private fun examStart(exam: Exam): Long? = runCatching {
        LocalDateTime.parse("${exam.date} ${exam.startTime.take(5)}", courseTimeFormatter)
            .atZone(zone).toInstant().toEpochMilli()
    }.getOrNull()

    fun compatibility(context: Context): VendorCompatibility = VendorDetector.detect()

/** 所有厂商均以标准 Android 通知作为保底。 */
    fun vendorStatus(context: Context): String = compatibility(context).explanation

    // The public promotion methods were introduced with Android 16.1. Our compile SDK is 35,
    // so check for the actual method rather than assuming every API-36 ROM has it.
    fun supportsLiveUpdates(): Boolean = Build.VERSION.SDK_INT >= 36 && runCatching {
        Notification.Builder::class.java.getMethod("setRequestPromotedOngoing", Boolean::class.javaPrimitiveType)
    }.isSuccess

    fun canPostPromotedNotifications(context: Context): Boolean {
        if (!supportsLiveUpdates()) return false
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
        if (!supportsLiveUpdates()) return false
        return promotedSettingsIntent(context).resolveActivity(context.packageManager) != null
    }

    fun openPromotedNotificationSettings(context: Context): Boolean {
        if (!canOpenPromotedNotificationSettings(context)) return false
        return runCatching {
            context.startActivity(promotedSettingsIntent(context))
            true
        }.getOrDefault(false)
    }

    /** 查询自己发布的胶囊通知，区分已授权、已请求与系统实际提升。 */
    fun liveUpdateStatus(context: Context): String {
        if (!supportsLiveUpdates()) return "本机没有 Android 16.1 Live Updates 接口；只能显示普通通知"
        val manager = context.getSystemService(NotificationManager::class.java)
        if (!manager.areNotificationsEnabled()) return "通知总开关未开启，无法显示实时通知"
        if (!canPostPromotedNotifications(context)) return "Live Updates 未授权；当前只会显示普通通知"
        val notification = manager.activeNotifications
            .firstOrNull { it.id == NOTIFICATION_ID && it.packageName == context.packageName }
            ?.notification ?: return "已授权；目前没有正在显示的胶囊通知"
        val flag = runCatching { Notification::class.java.getField("FLAG_PROMOTED_ONGOING").getInt(null) }
            .getOrDefault(0)
        if (flag != 0 && notification.flags and flag != 0) return "胶囊通知已被系统提升；状态栏展示还取决于设备"
        val requested = runCatching {
            notification.javaClass.getMethod("isRequestPromotedOngoing").invoke(notification) as Boolean
        }.getOrDefault(false)
        if (!requested) return "胶囊通知未成功请求 Live Updates；目前只显示普通通知"
        val eligible = runCatching {
            notification.javaClass.getMethod("hasPromotableCharacteristics").invoke(notification) as Boolean
        }.getOrNull()
        return if (eligible == false) "胶囊通知不符合系统提升条件；目前只显示普通通知"
        else "胶囊通知已请求 Live Updates，但系统尚未提升；请在真机检查"
    }

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= 26) {
            val manager = context.getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, "课程与考试胶囊提示", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "课前、下课和考试倒计时胶囊通知"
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
        if ((!AppCore.prefs.liveNotificationEnabled && !AppCore.prefs.liveEndNotificationEnabled &&
            !AppCore.prefs.liveExamNotificationEnabled) ||
            !context.getSystemService(NotificationManager::class.java).areNotificationsEnabled()) {
            cancel(context)
            return
        }
        ensureChannel(context)
        val prefs = AppCore.prefs
        val courses = AppCore.courses.displayedDatedCourses(LocalDate.now(zone))
        val now = System.currentTimeMillis()
        val lead = prefs.liveLeadMinutes
        val duration = prefs.liveDurationMinutes
        val candidates = buildList {
            if (prefs.liveNotificationEnabled) courses.forEach { course ->
                val start = startEpochMillis(course) ?: return@forEach
                val window = LiveNotificationWindow.forClass(start, lead, duration)
                if (window.closesAt > now) add(LiveNotificationWindow.Candidate(
                    LiveEntry(course.name, course.location, course.startTime.take(5), start,
                        endEpochMillis(course) ?: start, false), start, window))
            }
            if (prefs.liveExamNotificationEnabled) AppCore.exams.all().forEach { exam ->
                val start = examStart(exam) ?: return@forEach
                val window = LiveNotificationWindow.forClass(start,
                    prefs.liveExamLeadMinutes, prefs.liveExamDurationMinutes)
                if (window.closesAt > now) add(LiveNotificationWindow.Candidate(
                    LiveEntry(exam.name, exam.location, exam.startTime.take(5), start, start, true),
                    start, window))
            }
        }
        val upcoming = LiveNotificationWindow.nextOpening(candidates, now)
        val nextClass = if (prefs.liveEndNotificationEnabled) nextClassStart(courses, now) else null
        fun scheduleUpcoming() {
            clearNotification(context)
            val next = listOfNotNull(upcoming, nextClass).minOrNull()
            if (next != null) LiveTickReceiver.scheduleAt(context, next) else LiveTickReceiver.cancel(context)
        }

        // 考试窗口优先；否则保持当前课程的下课倒计时。
        val current = if (prefs.liveEndNotificationEnabled) {
            courses.asSequence().mapNotNull { course ->
                val start = startEpochMillis(course) ?: return@mapNotNull null
                val end = endEpochMillis(course) ?: return@mapNotNull null
                if (start <= now && now < end) Triple(course, start, end) else null
            }.minWithOrNull(compareBy<Triple<StoredCourse, Long, Long>> { it.third }.thenBy { it.second })
        } else null

        val next: LiveEntry
        val countdownTarget: Long
        val window: LiveNotificationWindow.Window
        val phase: String
        val visibleExam = LiveNotificationWindow.visibleCandidate(candidates.filter { it.course.exam }, now)
        if (visibleExam != null) {
            next = visibleExam.course
            countdownTarget = visibleExam.startMillis
            window = visibleExam.window
            phase = "距离考试"
        } else if (current != null) {
            next = LiveEntry(current.first.name, current.first.location, current.first.endTime.take(5),
                current.second, current.third, false)
            countdownTarget = current.third
            window = LiveNotificationWindow.Window(current.second, current.third)
            phase = "距离下课"
        } else {
            val candidate = LiveNotificationWindow.visibleCandidate(candidates, now)
            if (candidate == null) {
                scheduleUpcoming()
                return
            }
            next = candidate.course
            countdownTarget = candidate.startMillis
            window = candidate.window
            phase = if (next.exam) "距离考试" else "距离上课"
        }

        val courseStart = next.start + if (next.exam) 1L else 0L
        val dismissedUntil = LiveDismissReceiver.dismissedUntil(context, courseStart, now)
        if (dismissedUntil != null) {
            clearNotification(context)
            // 静默结束、开课和下课都要重新检查，不能让后一次刷新覆盖补发闹钟。
            val phaseBoundary = if (current != null && !next.exam) current.third
                else if (prefs.liveEndNotificationEnabled && !next.exam) countdownTarget else window.closesAt
            LiveTickReceiver.scheduleAt(context, minOf(dismissedUntil, phaseBoundary,
                upcoming ?: Long.MAX_VALUE))
            return
        }
        val dismiss = PendingIntent.getBroadcast(
            context, NOTIFICATION_ID + if (current == null || next.exam) 0 else 1,
            Intent(context, LiveDismissReceiver::class.java)
                .putExtra(LiveDismissReceiver.EXTRA_START, courseStart)
                // 课前被划掉只屏蔽到开课；不要把下课提醒一起屏蔽。
                .putExtra(LiveDismissReceiver.EXTRA_UNTIL,
                    if (current == null || next.exam) courseStart else next.end),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val openApp = PendingIntent.getActivity(
            context, 0, Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        // 紧凑区域显示系统倒计时，课程详情放在展开内容中。
        val text = buildString {
            // 课程名已在标题显示，内容优先保证教室可见。
            append(next.location.ifBlank { "地点待定" })
            append(" · ")
            append(next.time)
            append(if (next.exam) " 考试" else if (current != null) " 下课" else " 上课")
        }
        val timeout = (window.closesAt - System.currentTimeMillis()).coerceAtLeast(1L)
        val progressMax = (countdownTarget - window.opensAt).coerceAtLeast(1L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        val progress = (now - window.opensAt).coerceIn(0L, progressMax.toLong()).toInt()
        val title = next.title
        val expanded = expandedView(
            context, phase, title, next.location.ifBlank { "地点待定" }, progressMax, progress
        )
        val notification = if (supportsLiveUpdates()) {
            buildAndroid16Notification(
                context, title, text, progressMax,
                progress, countdownTarget, timeout, openApp, dismiss, exam = next.exam
            )
        } else {
            NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(appIcon)
                .setColor(0xFFE04444.toInt())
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
                .setSubText(if (next.exam) "考试提醒" else "实时课程")
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setTimeoutAfter(timeout)
                .setContentIntent(openApp)
                .setDeleteIntent(dismiss)
                .build()
        }
        context.getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification)
        // 课前展示到期由通知自身超时清理；下课提醒直接在开课时切换，
        // 不在两个相距很近的边界连续占用 Doze 精确闹钟限额。
        val transition = listOfNotNull(
            if (current == null && prefs.liveEndNotificationEnabled && !next.exam) countdownTarget else window.closesAt,
            upcoming, nextClass?.takeIf { it > now }
        ).filter { it > now }.minOrNull() ?: window.closesAt
        LiveTickReceiver.scheduleNext(context, window, transition)
    }

    private fun nextClassStart(courses: List<StoredCourse>, now: Long): Long? =
        courses.asSequence().mapNotNull { startEpochMillis(it) }
            .filter { it > now }.minOrNull()

    private fun buildAndroid16Notification(
        context: Context,
        title: String,
        text: CharSequence,
        max: Int,
        progress: Int,
        countdownTarget: Long,
        timeout: Long,
        openApp: PendingIntent,
        dismiss: PendingIntent? = null,
        channel: String = CHANNEL,
        exam: Boolean = false,
    ): Notification {
        val builder = Notification.Builder(context, channel)
            .setSmallIcon(appIcon)
            .setColor(0xFFE04444.toInt())
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(true)
            .setCategory(Notification.CATEGORY_EVENT)
            .setSubText(if (exam) "考试提醒" else "实时课程")
            .setProgress(max, progress, false)
            .setTimeoutAfter(timeout)
            .setContentIntent(openApp)
            .setDeleteIntent(dismiss)
        // Android 16 的 Live Update 使用 ProgressStyle；每次通知刷新都会带上新的进度值。
        // compileSdk 35 不包含该类型，运行时仅在支持此 API 的设备上加载。
        if (supportsLiveUpdates()) runCatching {
            val type = Class.forName("android.app.Notification\$ProgressStyle")
            val style = type.getConstructor().newInstance()
            val percentage = (progress.toLong() * 100L / max.coerceAtLeast(1)).toInt().coerceIn(0, 100)
            type.getMethod("setProgress", Int::class.javaPrimitiveType)
                .invoke(style, percentage)
            // Android 16 的 ProgressStyle 只接受纯色分段，使用细分色阶逼近平滑渐变。
            runCatching {
                val segmentType = Class.forName("android.app.Notification\$ProgressStyle\$Segment")
                val segmentConstructor = segmentType.getConstructor(Int::class.javaPrimitiveType)
                val setColor = segmentType.getMethod("setColor", Int::class.javaPrimitiveType)
                val setSegments = type.getMethod("setProgressSegments", java.util.List::class.java)
                val startColor = if (exam) 0xFFC94C58.toInt() else 0xFF176B87.toInt()
                val endColor = if (exam) 0xFFFFB85C.toInt() else 0xFF75D4E8.toInt()
                val segmentCount = 20
                val segments = java.util.ArrayList<Any>(segmentCount)
                repeat(segmentCount) { index ->
                    val fraction = index / (segmentCount - 1f)
                    val color = Color.rgb(
                        (Color.red(startColor) + (Color.red(endColor) - Color.red(startColor)) * fraction).toInt(),
                        (Color.green(startColor) + (Color.green(endColor) - Color.green(startColor)) * fraction).toInt(),
                        (Color.blue(startColor) + (Color.blue(endColor) - Color.blue(startColor)) * fraction).toInt()
                    )
                    segmentConstructor.newInstance(100 / segmentCount).also { segment ->
                        setColor.invoke(segment, color)
                        segments += segment
                    }
                }
                setSegments.invoke(style, segments)
            }
            builder.setStyle(style as Notification.Style)
        }.onFailure { android.util.Log.w("WyuLiveUpdate", "ProgressStyle 不可用，使用标准进度条", it) }
        builder.setWhen(countdownTarget)
            .setUsesChronometer(true)
            .setChronometerCountDown(true)
        runCatching {
            builder.javaClass.getMethod("setRequestPromotedOngoing", Boolean::class.javaPrimitiveType)
                .invoke(builder, true)
        }.onFailure { android.util.Log.w("WyuLiveUpdate", "无法请求系统提升，保留普通通知", it) }
        return builder.build()
    }

    // 目标 SDK 不因通知功能而升级；compileSdk 35 下以平台公开 API 的方法名兼容 16.1。
    // 厂商不实现系统提升能力时仍只能显示普通通知。

    private fun expandedView(
        context: Context,
        title: String,
        course: StoredCourse,
        progressMax: Int,
        progress: Int
    ): RemoteViews = expandedView(context, title, course.name,
        course.location.ifBlank { "地点待定" }, progressMax, progress)

    private fun expandedView(
        context: Context,
        phase: String,
        title: String,
        detail: String,
        progressMax: Int,
        progress: Int
    ): RemoteViews = RemoteViews(context.packageName, R.layout.notification_live_expanded).apply {
        setTextViewText(R.id.live_phase, phase)
        setTextViewText(R.id.live_course, title)
        setTextViewText(R.id.live_detail, detail)
        setProgressBar(R.id.live_progress, progressMax, progress, false)
    }

/** 调试冒烟测试不读取课程和提醒偏好。 */
    fun postDebugTest(context: Context, live: Boolean): Boolean {
        if (!BuildConfig.DEBUG) return false
        val manager = context.getSystemService(NotificationManager::class.java)
        if (!manager.areNotificationsEnabled()) return false
        val channel = if (live) {
            ensureChannel(context)
            CHANNEL
        } else {
            manager.createNotificationChannel(NotificationChannel(
                TEST_CHANNEL, "通知测试", NotificationManager.IMPORTANCE_LOW
            ).apply { setShowBadge(false) })
            TEST_CHANNEL
        }
        val title = if (live) "实时通知测试" else "系统通知测试"
        val text = if (live) "仅用于测试通知，不能据此判定课程提醒已上岛。" else "通知已成功触发。"
        val openApp = PendingIntent.getActivity(
            context, if (live) TEST_LIVE_ID else TEST_SYSTEM_ID,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = if (live && supportsLiveUpdates()) {
            buildAndroid16Notification(context, title, text, 30_000, 0,
                System.currentTimeMillis() + 30_000L, 30_000L, openApp, channel = channel)
        } else {
            NotificationCompat.Builder(context, channel)
                .setSmallIcon(appIcon)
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

    fun startEpochMillis(course: StoredCourse): Long? = epochMillis(course, course.startTime)

    fun endEpochMillis(course: StoredCourse): Long? = epochMillis(course, course.endTime)

    private fun epochMillis(course: StoredCourse, time: String): Long? = runCatching {
        LocalDateTime.parse("${course.date} ${time.take(5)}", courseTimeFormatter)
            .atZone(zone).toInstant().toEpochMilli()
    }.getOrNull()

    fun formatTime(millis: Long): String =
        LocalDateTime.ofInstant(Instant.ofEpochMilli(millis), zone).format(timeFormatter)
}
