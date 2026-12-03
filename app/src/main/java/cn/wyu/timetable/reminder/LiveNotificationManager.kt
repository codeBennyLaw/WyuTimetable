package cn.wyu.timetable.reminder

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import cn.wyu.timetable.MainActivityLaunch
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.BuildConfig
import cn.wyu.timetable.R
import cn.wyu.timetable.data.StoredCourse
import cn.wyu.timetable.data.Exam
import cn.wyu.timetable.reminder.vendor.VendorCompatibility
import cn.wyu.timetable.reminder.vendor.VendorDetector
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** 使用标准 Android API 的课程倒计时通知。 */
object LiveNotificationManager {
    const val CHANNEL = "class_live_v2"
    private const val TEST_SYSTEM_ID = 9101
    private const val TEST_LIVE_ID = 9102
    private const val TEST_CHANNEL = "notification_test"
    private val appIcon = R.drawable.ic_notification
    private val zone = ZoneId.of("Asia/Shanghai")
    private val timeFormatter = DateTimeFormatter.ofPattern("HH:mm")
    private val courseTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
    private val lastPublished = mutableMapOf<Int, Pair<String?, String?>>()

    private enum class Phase(val label: String, val action: String) {
        START("距离上课", "上课"), END("距离下课", "下课"), EXAM("距离考试", "考试")
    }

    private data class LiveEntry(
        val event: String, val title: String, val location: String, val time: String,
        val start: Long, val target: Long, val phase: Phase, val window: LiveNotificationWindow.Window
    ) {
        val exam: Boolean get() = phase == Phase.EXAM
        val identity: String get() = "$event:${phase.name}"
    }

    private data class ReminderTiming(val lead: Int, val duration: Int) {
        fun window(start: Long) = LiveNotificationWindow.forClass(start, lead, duration)
    }

    private data class LiveSettings(
        val classStart: ReminderTiming?, val classEndEnabled: Boolean, val exam: ReminderTiming?
    )

    private data class LivePlan(
        val settings: LiveSettings, val createdAt: Long, val nextDay: Long, val entries: List<LiveEntry>, val owner: String
    )

    private var countdownPlan: LivePlan? = null

    internal fun courseEvent(course: StoredCourse): String = "course:${course.id}:${startEpochMillis(course)}"
    internal fun examEvent(exam: Exam): String = "exam:${exam.id}:${examStart(exam)}"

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
        val active = manager.activeNotifications.filter { it.packageName == context.packageName }
        val notifications = active.filter { LiveNotificationSession.owns(it.tag, it.id, it.notification) || it.id == TEST_LIVE_ID }
            .map { it.notification }
        if (!supportsLiveUpdates()) return "本机未提供标准实时通知接口；当前显示 ${notifications.size} 条普通倒计时通知，厂商胶囊尚未接入"
        if (!canPostPromotedNotifications(context)) return "Live Updates 未授权；当前显示 ${notifications.size} 条普通倒计时通知"
        if (notifications.isEmpty()) return "已授权；目前没有正在显示的胶囊通知"
        val flag = runCatching { Notification::class.java.getField("FLAG_PROMOTED_ONGOING").getInt(null) }
            .getOrDefault(0)
        val promoted = notifications.count { flag != 0 && it.flags and flag != 0 }
        if (promoted > 0) return "正在显示 ${notifications.size} 条胶囊通知，$promoted 条已被系统提升；状态栏展示取决于设备"
        return if (notifications.all { LiveUpdatePlatform.isEligible(it) == false })
            "${notifications.size} 条胶囊通知不符合系统提升条件；目前只显示普通通知"
        else "已提交 ${notifications.size} 条胶囊通知，系统尚未提升；厂商岛展示由系统决定"
    }

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= 26) {
            val manager = context.getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL,
                    if (LiveUpdatePlatform.requiresSharedProgressChannel()) "实时通知" else "课程与考试胶囊提示",
                    NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = if (LiveUpdatePlatform.requiresSharedProgressChannel())
                        "课程、考试倒计时和应用更新下载进度" else "课前、下课和考试倒计时胶囊通知"
                    setShowBadge(false)
                    setSound(null, null)
                    enableVibration(false)
                }
            )
            // v1 was IMPORTANCE_LOW; v2 gives OEM live surfaces a usable channel.
        }
    }

    fun notificationsBlocked(context: Context, channel: String = CHANNEL): Boolean {
        val manager = context.getSystemService(NotificationManager::class.java)
        return !manager.areNotificationsEnabled() || isChannelBlocked(manager, channel)
    }

    private fun isChannelBlocked(manager: NotificationManager, id: String): Boolean {
        val channel = manager.getNotificationChannel(id) ?: return false
        return channel.importance == NotificationManager.IMPORTANCE_NONE ||
            (Build.VERSION.SDK_INT >= 28 &&
                channel.group?.let { manager.getNotificationChannelGroup(it)?.isBlocked } == true)
    }

    /** 数据、设置、时间或恢复闹钟触发重新读取本地提醒计划。 */
    @Synchronized fun refresh(context: Context) = refresh(context, reusePlan = false)

    /** 秒级更新复用已解析的课程和考试时间。 */
    @Synchronized internal fun tick(context: Context) = refresh(context, reusePlan = true)

    private fun refresh(context: Context, reusePlan: Boolean) {
        AppCore.init(context)
        val prefs = AppCore.prefs
        val settings = LiveSettings(
            classStart = if (prefs.liveNotificationEnabled) ReminderTiming(prefs.liveLeadMinutes, prefs.liveDurationMinutes) else null,
            classEndEnabled = prefs.liveEndNotificationEnabled,
            exam = if (prefs.liveExamNotificationEnabled) ReminderTiming(prefs.liveExamLeadMinutes, prefs.liveExamDurationMinutes) else null
        )
        if ((settings.classStart == null && !settings.classEndEnabled && settings.exam == null) ||
            !context.getSystemService(NotificationManager::class.java).areNotificationsEnabled()) {
            cancel(context)
            return
        }
        val now = System.currentTimeMillis()
        val owner = AppCore.session.activeOwner
        val plan = countdownPlan?.takeIf {
            reusePlan && it.owner == owner && it.settings == settings && now >= it.createdAt && now < it.nextDay
        } ?: run {
            ensureChannel(context)
            val latest = loadPlan(settings, now, owner) ?: run { cancel(context); return }
            latest.also { countdownPlan = it }
        }
        if (plan.owner != AppCore.session.activeOwner) { cancel(context); return }
        publishCountdowns(context, plan, System.currentTimeMillis())
    }

    private fun loadPlan(settings: LiveSettings, now: Long, owner: String): LivePlan? {
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val snapshot = AppCore.backgroundEvents.read()
        if (snapshot.owner != owner) return null
        val entries = buildList {
            val courses = if (settings.classStart != null || settings.classEndEnabled)
                snapshot.courses.asSequence().filter { it.date >= today.toString() } else emptySequence()
            courses.forEach { course ->
                val start = startEpochMillis(course) ?: return@forEach
                val event = courseEvent(course)
                settings.classStart?.let { timing ->
                    val window = timing.window(start)
                    if (window.closesAt > now) add(LiveEntry(event, course.name, course.location,
                        course.startTime.take(5), start, start, Phase.START, window))
                }
                if (settings.classEndEnabled) {
                    val end = endEpochMillis(course) ?: return@forEach
                    if (end > start && end > now) add(LiveEntry(event, course.name, course.location,
                        course.endTime.take(5), start, end, Phase.END, LiveNotificationWindow.Window(start, end)))
                }
            }
            settings.exam?.let { timing ->
                snapshot.exams.forEach { exam ->
                    val start = examStart(exam) ?: return@forEach
                    val window = timing.window(start)
                    if (window.closesAt > now) add(LiveEntry(examEvent(exam), exam.name, exam.location,
                        exam.startTime.take(5), start, start, Phase.EXAM, window))
                }
            }
        }
        return LivePlan(settings, now, today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli(), entries, owner)
    }

    private fun publishCountdowns(context: Context, plan: LivePlan, now: Long) {
        val previous = LiveNotificationSession.all(context)
        val sessions = mutableListOf<LiveNotificationSession.Session>()
        val foreground = mutableListOf<Pair<Int, Notification>>()
        val visible = mutableListOf<LiveEntry>()
        val boundaries = mutableListOf<Long>()
        plan.entries.forEach { entry ->
            if (entry.window.closesAt <= now) return@forEach
            if (entry.window.opensAt > now) boundaries += entry.window.opensAt
            // 课前的提前到期交给系统超时，开课时再用边界闹钟切换下课提醒。
            boundaries += if (entry.phase == Phase.START && plan.settings.classEndEnabled)
                entry.start else entry.window.closesAt
            if (!entry.window.isVisible(now)) return@forEach
            val mutedUntil = LiveDismissReceiver.dismissedUntil(context, entry.event, entry.start, now)
            if (mutedUntil != null) {
                boundaries += mutedUntil
                return@forEach
            }
            visible += entry
            val session = LiveNotificationSession.prepare(context, previous, entry.identity, entry.event, entry.window)
            val notification = postEntry(context, entry, session)
            if (notification != null) {
                sessions += session
                foreground += session.notificationId to notification
            } else {
                // 单条发布失败时，保留它仍有效的旧通知，不影响其他倒计时。
                previous.firstOrNull { it.identity == entry.identity && it.window == entry.window }
                    ?.let { old ->
                        sessions += old
                        context.getSystemService(NotificationManager::class.java).activeNotifications
                            .firstOrNull { it.id == old.notificationId && it.tag == old.systemTag }
                            ?.let { foreground += old.notificationId to it.notification }
                    }
                if (!entry.window.isVisible(System.currentTimeMillis())) boundaries += System.currentTimeMillis() + 1L
            }
        }
        // 一批发布完后统一保留所有有效窗口；旧超时只能命中旧通知编号。
        LiveNotificationSession.replace(context, sessions)
        // 先交接/解除前台通知，再撤销已结束项，避免前台服务标志阻止清理。
        LiveCountdownService.reconcile(context, foreground)
        clearOtherNotifications(context, previous, sessions)
        lastPublished.keys.retainAll(sessions.map { it.notificationId }.toSet())
        val transition = boundaries.filter { it > now }.minOrNull()
        val progressUntil = visible.minOfOrNull { it.window.closesAt }
        if (progressUntil != null && transition != null) {
            LiveTickReceiver.scheduleNext(context, LiveNotificationWindow.Window(now, progressUntil), transition)
        } else {
            LiveTickReceiver.cancel(context)
            if (transition != null) LiveTickReceiver.scheduleAt(context,
                transition.coerceAtLeast(System.currentTimeMillis() + 1L))
        }
    }

    private fun postEntry(context: Context, entry: LiveEntry, session: LiveNotificationSession.Session): Notification? {
        val dismiss = PendingIntent.getBroadcast(
            context, session.notificationId,
            Intent(context, LiveDismissReceiver::class.java)
                .setData(android.net.Uri.parse("wyutimetable://live-dismiss/${session.tag}"))
                .putExtra(LiveDismissReceiver.EXTRA_SESSION, session.tag)
                .putExtra(LiveDismissReceiver.EXTRA_EVENT, entry.event)
                .putExtra(LiveDismissReceiver.EXTRA_START, entry.start)
                // 课前被划掉只屏蔽到开课；不要把下课提醒一起屏蔽。
                .putExtra(LiveDismissReceiver.EXTRA_UNTIL,
                    if (entry.phase == Phase.END) entry.target else entry.start),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val openApp = PendingIntent.getActivity(
            context, 0, MainActivityLaunch.intent(context),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        // 紧凑区域显示系统倒计时，课程详情放在展开内容中。
        val text = "${entry.location.ifBlank { "地点待定" }} · ${entry.time} ${entry.phase.action}"
        val window = entry.window
        val countdownTarget = entry.target
        val publishNow = System.currentTimeMillis()
        if (!window.isVisible(publishNow)) {
            // 查询过程中刚好越过边界时重新选择，避免发布一个立刻超时的旧通知。
            return null
        }
        // Android 16 的共享 TTL 队列会在旧到期广播与主动清理竞争时，误撤销下一条。
        // 实际通知由独立边界闹钟和显示期间的任务按绝对窗口清理，避免重复到期来源。
        val timeout = if (Build.VERSION.SDK_INT >= 36) 0L else window.closesAt - publishNow
        val progressMax = (countdownTarget - window.opensAt).coerceAtLeast(1L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        val progress = (publishNow - window.opensAt).coerceIn(0L, progressMax.toLong()).toInt()
        val title = entry.title
        val notification = if (supportsLiveUpdates()) {
            buildAndroid16Notification(
                context, title, text, progressMax,
                progress, countdownTarget, timeout, openApp, dismiss, exam = entry.exam,
                countdownLabel = entry.phase.label
            )
        } else {
            buildStandardNotification(context, title, text, progressMax, progress,
                countdownTarget, timeout, openApp, dismiss, exam = entry.exam, countdownLabel = entry.phase.label)
        }
        fun publish(candidate: Notification): Boolean {
            candidate.extras.putString(LiveNotificationSession.EXTRA_SESSION, session.tag)
            val signature = candidate.extras.getString(Notification.EXTRA_TITLE) to
                candidate.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
            // 多个刷新来源落在同一显示秒时只投递一次，减少系统通知更新限流。
            if (lastPublished[session.notificationId] == signature) return true
            return postNotification(context, session.notificationId, candidate, session.systemTag).also {
                if (it) lastPublished[session.notificationId] = signature
            }
        }
        if (publish(notification)) return notification
        val fallback = buildStandardNotification(context, title, text, progressMax, progress,
            countdownTarget, timeout, openApp, dismiss, exam = entry.exam, countdownLabel = entry.phase.label)
        return fallback.takeIf { publish(it) }
    }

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
        countdownLabel: String? = "倒计时",
    ): Notification {
        val content = countdownContent(text, countdownTarget, countdownLabel)
        val builder = Notification.Builder(context, channel)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setColor(0xFFE04444.toInt())
            .setContentTitle(title)
            .setContentText(content)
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
        channel: String = CHANNEL, exam: Boolean = false, countdownLabel: String? = "倒计时"
    ): Notification {
        val content = countdownContent(text, target, countdownLabel)
        return NotificationCompat.Builder(context, channel)
        .setSmallIcon(appIcon)
        .setColor(0xFFE04444.toInt())
        .setContentTitle(title)
        .setContentText(content)
        .setStyle(NotificationCompat.BigTextStyle().bigText(content))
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
    }

    private fun countdownContent(details: CharSequence, target: Long, label: String?): CharSequence =
        if (label == null) details
        else "$label ${LiveNotificationWindow.remainingTime(target, System.currentTimeMillis())} · $details"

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
            MainActivityLaunch.intent(context),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val target = System.currentTimeMillis() + 30_000L
        val notification = if (live && supportsLiveUpdates()) {
            buildAndroid16Notification(context, title, text, 30_000, 0,
                target, 30_000L, openApp, channel = channel, countdownLabel = null)
        } else if (live) {
            buildStandardNotification(context, title, text, 30_000, 0,
                target, 30_000L, openApp, channel = channel, countdownLabel = null)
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
            30_000, 0, target, 30_000L, openApp, channel = channel, countdownLabel = null))
    }

    @Synchronized fun cancel(context: Context) {
        countdownPlan = null
        clearNotification(context)
        LiveTickReceiver.cancel(context)
    }

    private fun clearNotification(context: Context) {
        LiveCountdownService.reconcile(context, emptyList())
        clearOtherNotifications(context, LiveNotificationSession.all(context), emptyList())
        LiveNotificationSession.clear(context)
        lastPublished.clear()
    }

    private fun clearOtherNotifications(context: Context,
        previous: List<LiveNotificationSession.Session>, keep: List<LiveNotificationSession.Session>) {
        val manager = context.getSystemService(NotificationManager::class.java)
        val keepKeys = keep.map { it.systemTag to it.notificationId }.toSet()
        val obsolete = previous.map { it.systemTag to it.notificationId } + manager.activeNotifications
            .filter { LiveNotificationSession.owns(it.tag, it.id, it.notification) }
            .map { it.tag to it.id }
        // 仅按已退出窗口的完整键清理；不发送共享 ID 或整组的兜底撤销。
        obsolete.distinct().filter { it !in keepKeys }.forEach { (tag, id) -> manager.cancel(tag, id) }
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
