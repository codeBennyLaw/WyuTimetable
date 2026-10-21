package cn.wyu.timetable.reminder

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.content.pm.PackageManager
import android.content.BroadcastReceiver
import android.content.Intent
import android.os.Build
import android.os.ParcelFileDescriptor
import android.service.notification.StatusBarNotification
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.MainActivity
import cn.wyu.timetable.data.StoredCourse
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** 通过实际课程、系统通知键、deleteIntent 和真实到期检查提前消失的回归。 */
@RunWith(AndroidJUnit4::class)
class LiveNotificationLifetimeTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val manager get() = context.getSystemService(NotificationManager::class.java)
    private val zone = ZoneId.of("Asia/Shanghai")
    private val clock = DateTimeFormatter.ofPattern("HH:mm")
    private val semester = "live-lifetime-${UUID.randomUUID()}"
    private val saved = mutableMapOf<String, String>()
    private var savedDismissals: Map<String, *> = emptyMap<String, Any>()
    private var hadPermission = true

    @Before fun setUp() {
        AppCore.init(context)
        hadPermission = Build.VERSION.SDK_INT < 33 ||
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        if (!hadPermission) shell("pm grant ${context.packageName} android.permission.POST_NOTIFICATIONS")
        assertTrue(manager.areNotificationsEnabled())
        listOf("liveNotifEnabled", "liveEndNotifEnabled", "liveExamNotifEnabled", "liveLeadMinutes",
            "liveDurationMinutes", "liveDismissMinutes", "liveExamLeadMinutes", "liveExamDurationMinutes",
            "examCheckedDate", "scheduleCheckedDate").forEach { saved[it] = AppCore.prefs.getString(it) }
        savedDismissals = context.getSharedPreferences("dismissed_course_live_updates", 0).all.toMap()
        LiveNotificationManager.cancel(context)
        LiveDismissReceiver.restore(context)
        AppCore.prefs.liveNotificationEnabled = true
        AppCore.prefs.liveEndNotificationEnabled = false
        AppCore.prefs.liveExamNotificationEnabled = false
        AppCore.prefs.liveLeadMinutes = 10
        AppCore.prefs.liveDurationMinutes = 10
    }

    @After fun tearDown() {
        LiveNotificationManager.cancel(context)
        AppCore.courses.deleteSemesterCourses(semester)
        LiveDismissReceiver.restore(context)
        context.getSharedPreferences("dismissed_course_live_updates", 0).edit().apply {
            savedDismissals.forEach { (key, value) -> when (value) {
                is Long -> putLong(key, value)
                is Boolean -> putBoolean(key, value)
                is String -> putString(key, value)
            } }
        }.apply()
        saved.forEach { (key, value) -> AppCore.prefs.putString(key, value) }
        LiveNotificationManager.refresh(context)
        if (!hadPermission) shell("pm revoke ${context.packageName} android.permission.POST_NOTIFICATIONS")
    }

    private fun course(name: String, offset: Long = 10): StoredCourse {
        val start = LocalDateTime.now(zone).withSecond(0).withNano(0).plusMinutes(offset)
        val row = StoredCourse(semester = semester, week = 1, dayOfWeek = start.dayOfWeek.value,
            periodStart = 1, periodEnd = 2, periods = setOf(1, 2), name = name, location = "测试教室",
            date = start.toLocalDate().toString(), startTime = start.format(clock), endTime = start.plusMinutes(90).format(clock))
        return AppCore.courses.find(AppCore.courses.insert(row))!!
    }

    private fun active() = manager.activeNotifications.filter { it.id == 9001 }
    private fun posted(name: String): StatusBarNotification {
        var result: StatusBarNotification? = null
        await { result = active().singleOrNull { it.notification.extras.getString(Notification.EXTRA_TITLE) == name }; result != null }
        return result!!
    }

    @Test fun legacySilenceCannotHideClassTwelveMinutesBeforeStartWithFortyFiveMinuteSettings() {
        val row = course("软件工程课程设计", 12)
        val prefs = AppCore.prefs
        prefs.liveLeadMinutes = 45
        prefs.liveDurationMinutes = 45
        prefs.liveEndNotificationEnabled = true
        prefs.liveExamNotificationEnabled = true
        prefs.liveExamLeadMinutes = 60
        prefs.liveExamDurationMinutes = 45
        val start = LiveNotificationManager.startEpochMillis(row)!!
        // 上一版超时/删除回调可能写下这种没有来源标记的课前记录。
        context.getSharedPreferences("dismissed_course_live_updates", 0).edit().putLong(start.toString(), start).apply()
        LiveNotificationManager.refresh(context)
        val notification = posted(row.name).notification
        assertEquals(start, notification.`when`)
        assertNull(LiveDismissReceiver.dismissedUntil(context, start, System.currentTimeMillis()))
    }

    @Test fun foregroundMinuteTickRestoresAMissedNotificationWithoutChangingPages() {
        val row = course("前台补发检查", 12)
        AppCore.prefs.liveLeadMinutes = 45
        AppCore.prefs.liveDurationMinutes = 45
        val today = LocalDateTime.now(zone).toLocalDate().toString()
        listOf("examCheckedDate", "scheduleCheckedDate").forEach { AppCore.prefs.putString(it, today) }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var activity: MainActivity
            scenario.onActivity { activity = it }
            posted(row.name)
            await { !field(activity, "liveQueued").let { it as java.util.concurrent.atomic.AtomicBoolean }.get() }
            LiveNotificationManager.cancel(context)
            Thread.sleep(500)
            assertTrue(active().isEmpty())
            instrumentation.runOnMainSync {
                (field(activity, "calendarReceiver") as BroadcastReceiver).onReceive(activity, Intent(Intent.ACTION_TIME_TICK))
            }
            assertEquals(LiveNotificationManager.startEpochMillis(row), posted(row.name).notification.`when`)
        }
    }

    private fun field(target: Any, name: String): Any = target.javaClass.getDeclaredField(name)
        .apply { isAccessible = true }.get(target)!!

    @Test fun repeatedProgressRefreshKeepsTheOriginalDeadlineAndSystemKey() {
        val row = course("持续时间检查")
        LiveNotificationManager.refresh(context)
        val first = posted(row.name)
        val deadline = LiveNotificationManager.startEpochMillis(row)!!
        assertNotNull(first.tag)
        repeat(3) {
            Thread.sleep(250)
            LiveNotificationManager.refresh(context)
            val updated = posted(row.name)
            assertEquals(first.key, updated.key)
            val expectedExpiry = updated.postTime + updated.notification.timeoutAfter
            assertTrue("刷新不能缩短或延长绝对截止时间", expectedExpiry in deadline - 1_000..deadline + 2_000)
        }
    }

    @Test fun simultaneousRefreshesKeepOneSessionAndOneNotification() {
        val row = course("并发刷新检查")
        val workers = Executors.newFixedThreadPool(4)
        val gate = CountDownLatch(1)
        try {
            val tasks = (1..4).map { workers.submit {
                gate.await()
                repeat(2) { LiveNotificationManager.refresh(context) }
            } }
            gate.countDown()
            tasks.forEach { it.get(10, TimeUnit.SECONDS) }
            val current = posted(row.name)
            await { active().size == 1 && active().single().tag == LiveNotificationSession.currentTag(context) }
            LiveNotificationManager.refresh(context)
            assertEquals(current.key, posted(row.name).key)
        } finally { workers.shutdownNow() }
    }

    @Test fun extendingTheWindowIgnoresItsOldTimeoutKeyAndDeleteCallback() {
        val row = course("延长显示检查")
        AppCore.prefs.liveDurationMinutes = 2
        LiveNotificationManager.refresh(context)
        val old = posted(row.name)
        AppCore.prefs.liveDurationMinutes = 10
        LiveNotificationManager.refresh(context)
        await { active().singleOrNull()?.tag?.let { it != old.tag } == true }
        val current = posted(row.name)
        assertNotEquals(old.key, current.key)
        assertNotEquals(old.notification.deleteIntent, current.notification.deleteIntent)
        // 模拟旧超时消息迟到：系统按旧 tag/id 撤销，不得命中新窗口。
        manager.cancel(old.tag, old.id)
        old.notification.deleteIntent.send()
        Thread.sleep(400)
        assertNull(LiveDismissReceiver.dismissedUntil(context, LiveNotificationManager.startEpochMillis(row)!!, System.currentTimeMillis()))
        LiveNotificationManager.refresh(context)
        assertEquals(current.key, posted(row.name).key)
    }

    @Test fun previousCourseDeleteIntentCannotMuteTheReplacementCourse() {
        val oldCourse = course("上一门课程")
        LiveNotificationManager.refresh(context)
        val old = posted(oldCourse.name)
        AppCore.courses.deleteById(oldCourse.id)
        val replacement = course("当前课程", 9)
        LiveNotificationManager.refresh(context)
        val current = posted(replacement.name)
        old.notification.deleteIntent.send()
        Thread.sleep(400)
        LiveNotificationManager.refresh(context)
        assertEquals(current.key, posted(replacement.name).key)
        assertNull(LiveDismissReceiver.dismissedUntil(context,
            LiveNotificationManager.startEpochMillis(replacement)!!, System.currentTimeMillis()))
    }

    @Test fun deliberateDismissalOfTheCurrentCountdownStillSuppressesIt() {
        val row = course("手动划掉检查")
        LiveNotificationManager.refresh(context)
        val current = posted(row.name)
        manager.cancel(current.tag, current.id)
        current.notification.deleteIntent.send()
        val start = LiveNotificationManager.startEpochMillis(row)!!
        await { LiveDismissReceiver.dismissedUntil(context, start, System.currentTimeMillis()) == start }
        LiveNotificationManager.refresh(context)
        await { active().isEmpty() }
    }

    @Test fun realCountdownStaysUntilConfiguredExpiryAndTimeoutDoesNotCountAsASwipe() {
        // 课程接口按分钟记录；保留至少八秒，真实等待最短的一分钟展示窗口到期。
        val remaining = 60 - LocalDateTime.now(zone).second
        if (remaining < 8) Thread.sleep((remaining + 1) * 1_000L)
        val row = course("真实到期检查")
        AppCore.prefs.liveDurationMinutes = 1
        val start = LiveNotificationManager.startEpochMillis(row)!!
        val deadline = LiveNotificationWindow.forClass(start, 10, 1).closesAt
        LiveNotificationManager.refresh(context)
        val first = posted(row.name)
        while (System.currentTimeMillis() < deadline - 750) {
            assertTrue("配置的显示窗口结束前通知不能消失", active().any { it.key == first.key })
            Thread.sleep(200)
        }
        await(5_000) { active().isEmpty() }
        assertNull("到期关闭不能记录成手动划掉", LiveDismissReceiver.dismissedUntil(context, start, System.currentTimeMillis()))
    }

    private fun await(timeout: Long = 5_000, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + timeout
        while (System.currentTimeMillis() < end) {
            if (condition()) return
            Thread.sleep(50)
        }
        assertTrue("通知状态未按预期更新：${active().map { it.key }}", condition())
    }

    private fun shell(command: String) = ParcelFileDescriptor.AutoCloseInputStream(
        instrumentation.uiAutomation.executeShellCommand(command)).use { it.readBytes() }
}
