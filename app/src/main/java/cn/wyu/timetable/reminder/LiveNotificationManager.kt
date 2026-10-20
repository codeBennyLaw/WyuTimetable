package cn.wyu.timetable.reminder

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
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

    fun supportsLiveUpdates(): Boolean = LiveUpdatePlatform.isSupported()

    fun canPostPromotedNotifications(context: Context): Boolean {
        if (!supportsLiveUpdates()) return false
        val manager = context.getSystemService(NotificationManager::class.java)
        return LiveUpdatePlatform.canPost(manager)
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
        val manager = context.getSystemService(NotificationManager::class.java)
        if (!manager.areNotificationsEnabled()) return "通知总开关未开启，无法显示实时通知"
        if (isChannelBlocked(manager, CHANNEL)) {
            return "课程与考试胶囊提示的通知渠道已关闭，请到系统通知设置开启"
        }
        if (!supportsLiveUpdates()) return "本机未提供标准实时通知接口；使用普通倒计时通知，厂商胶囊尚未接入"
        if (!canPostPromotedNotifications(context)) return "Live Updates 未授权；当前只会显示普通通知"
        val active = manager.activeNotifications.filter { it.packageName == context.packageName }
        val notification = (active.firstOrNull { it.id == NOTIFICATION_ID }
            ?: active.firstOrNull { it.id == TEST_LIVE_ID })
            ?.notification ?: return "已授权；目前没有正在显示的胶囊通知"
        val flag = runCatching { Notification::class.java.getField("FLAG_PROMOTED_ONGOING").getInt(null) }
            .getOrDefault(0)
        if (flag != 0 && notification.flags and flag != 0) return "胶囊通知已被系统提升；状态栏展示还取决于设备"
        val eligible = LiveUpdatePlatform.isEligible(notification)
        return if (eligible == false) "胶囊通知不符合系统提升条件；目前只显示普通通知"
        else "胶囊通知已按本机规则提交，但系统尚未提升；厂商岛展示由系统决定"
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

    fun notificationsBlocked(context: Context): Boolean {
        val manager = context.getSystemService(NotificationManager::class.java)
        return !manager.areNotificationsEnabled() || isChannelBlocked(manager, CHANNEL)
    }

    private fun isChannelBlocked(manager: NotificationManager, id: String): Boolean {
        val channel = manager.getNotificationChannel(id) ?: return false
        return channel.importance == NotificationManager.IMPORTANCE_NONE ||
            (Build.VERSION.SDK_INT >= 28 &&
                channel.group?.let { manager.getNotificationChannelGroup(it)?.isBlocked } == true)
    }

    @Synchronized fun refresh(context: Context) {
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
        val session = LiveNotificationSession.prepare(context,
            "$courseStart:$countdownTarget:$phase", window)
        val dismiss = PendingIntent.getBroadcast(
            context, NOTIFICATION_ID + if (current == null || next.exam) 0 else 1,
            Intent(context, LiveDismissReceiver::class.java)
                .setData(android.net.Uri.parse("wyutimetable://live-dismiss/${session.tag}"))
                .putExtra(LiveDismissReceiver.EXTRA_SESSION, session.tag)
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
        val publishNow = System.currentTimeMillis()
        if (!window.isVisible(publishNow)) {
            // 查询过程中刚好越过边界时重新选择，避免发布一个立刻超时的旧通知。
            LiveTickReceiver.scheduleAt(context, publishNow + 1L)
            return
        }
        val timeout = window.closesAt - publishNow
        val progressMax = (countdownTarget - window.opensAt).coerceAtLeast(1L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        val progress = (now - window.opensAt).coerceIn(0L, progressMax.toLong()).toInt()
        val title = next.title
        val notification = if (supportsLiveUpdates()) {
            buildAndroid16Notification(
                context, title, text, progressMax,
                progress, countdownTarget, timeout, openApp, dismiss, exam = next.exam
            )
        } else {
            buildStandardNotification(context, title, "$phase · $text", progressMax, progress,
                countdownTarget, timeout, openApp, dismiss, exam = next.exam)
        }
        var posted = postNotification(context, NOTIFICATION_ID, notification, session.tag)
        if (!posted) {
            // 厂商系统拒绝实时样式时，仍尝试发布普通倒计时，不中断下一次提醒调度。
            posted = postNotification(context, NOTIFICATION_ID, buildStandardNotification(context, title,
                "$phase · $text", progressMax, progress, countdownTarget, timeout, openApp, dismiss,
                exam = next.exam), session.tag)
        }
        if (posted) {
            val oldTag = LiveNotificationSession.currentTag(context)
            LiveNotificationSession.commit(context, session)
            if (oldTag != null && oldTag != session.tag) {
                context.getSystemService(NotificationManager::class.java).cancel(oldTag, NOTIFICATION_ID)
            }
            // 先发布新窗口，再移除旧窗口；旧系统超时只能命中旧的 tag。
            clearOtherNotifications(context, session.tag)
        }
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
        builder.setWhen(countdownTarget)
            .setUsesChronometer(true)
            .setChronometerCountDown(true)
        return LiveUpdatePlatform.buildProgress(builder,
            (progress.toLong() * 100L / max.coerceAtLeast(1)).toInt())
    }

    /** 普通通知也使用系统布局，减少厂商对自定义 RemoteViews 的兼容差异。 */
    internal fun buildStandardNotification(
        context: Context, title: String, text: CharSequence, max: Int, progress: Int,
        target: Long, timeout: Long, openApp: PendingIntent, dismiss: PendingIntent? = null,
        channel: String = CHANNEL, exam: Boolean = false
    ): Notification = NotificationCompat.Builder(context, channel)
        .setSmallIcon(appIcon)
        .setColor(0xFFE04444.toInt())
        .setContentTitle(title)
        .setContentText(text)
        .setStyle(NotificationCompat.BigTextStyle().bigText(text))
        .setProgress(max, progress, false)
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .setShowWhen(true)
        .setWhen(target)
        .setUsesChronometer(true)
        .setChronometerCountDown(true)
        .setCategory(NotificationCompat.CATEGORY_EVENT)
        .setSubText(if (exam) "考试提醒" else "实时课程")
        .setPriority(NotificationCompat.PRIORITY_HIGH)
        .setTimeoutAfter(timeout)
        .setContentIntent(openApp)
        .setDeleteIntent(dismiss)
        .build()

    private fun postNotification(context: Context, id: Int, notification: Notification, tag: String? = null): Boolean =
        runCatching {
            context.getSystemService(NotificationManager::class.java).notify(tag, id, notification)
            true
        }.onFailure { android.util.Log.e("WyuLiveUpdate", "通知发布失败", it) }.getOrDefault(false)

    /** 仅调试版可发送测试通知，不读取课程和提醒偏好。 */
    fun postTest(context: Context, live: Boolean): Boolean {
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
        val text = if (live) "30 秒倒计时，结束后自动关闭。" else "通知已成功触发。"
        val openApp = PendingIntent.getActivity(
            context, if (live) TEST_LIVE_ID else TEST_SYSTEM_ID,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val target = System.currentTimeMillis() + 30_000L
        val notification = if (live && supportsLiveUpdates()) {
            buildAndroid16Notification(context, title, text, 30_000, 0,
                target, 30_000L, openApp, channel = channel)
        } else if (live) {
            buildStandardNotification(context, title, text, 30_000, 0,
                target, 30_000L, openApp, channel = channel)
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
        if (isChannelBlocked(manager, channel)) return false
        val id = if (live) TEST_LIVE_ID else TEST_SYSTEM_ID
        if (postNotification(context, id, notification)) return true
        return live && postNotification(context, id, buildStandardNotification(context, title, text,
            30_000, 0, target, 30_000L, openApp, channel = channel))
    }

    @Synchronized fun cancel(context: Context) {
        clearNotification(context)
        LiveTickReceiver.cancel(context)
    }

    private fun clearNotification(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        LiveNotificationSession.currentTag(context)?.let { manager.cancel(it, NOTIFICATION_ID) }
        manager.cancel(NOTIFICATION_ID)
        clearOtherNotifications(context)
        LiveNotificationSession.clear(context)
    }

    private fun clearOtherNotifications(context: Context, keepTag: String? = null) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.activeNotifications.filter { it.id == NOTIFICATION_ID && (keepTag == null || it.tag != keepTag) }
            .forEach { manager.cancel(it.tag, it.id) }
        // 同时清理升级前保存的无 tag 通知。
        if (keepTag != null) manager.cancel(NOTIFICATION_ID)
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
