package cn.wyu.timetable.reminder

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.AlarmManager
import android.content.pm.PackageManager
import android.content.BroadcastReceiver
import android.content.Intent
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.service.notification.StatusBarNotification
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.core.app.ActivityScenario
import androidx.lifecycle.Lifecycle
import androidx.test.platform.app.InstrumentationRegistry
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.MainActivity
import cn.wyu.timetable.data.StoredCourse
import cn.wyu.timetable.data.Exam
import cn.wyu.timetable.data.ManualAgenda
import cn.wyu.timetable.update.UpdateDownloadNotification
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.json.JSONArray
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
    private val downloadId = 29210
    private val downloadChannel = "live_multiple_download_test"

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
        // 中断的设备测试可能来不及执行 tearDown，只清理本测试前缀的夹具。
        AppCore.db.writableDatabase.delete("courses", "semester LIKE ?", arrayOf("live-lifetime-%"))
        AppCore.db.writableDatabase.delete("exams", "semester LIKE ?", arrayOf("live-lifetime-%"))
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
        AppCore.exams.replace(semester, emptyList())
        manager.cancel(downloadId)
        manager.deleteNotificationChannel(downloadChannel)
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

    private fun course(name: String, offset: Long = 10, endOffset: Long = offset + 90,
        section: Int = 1): StoredCourse {
        val start = LocalDateTime.now(zone).withSecond(0).withNano(0).plusMinutes(offset)
        val row = StoredCourse(semester = semester, week = 1, dayOfWeek = start.dayOfWeek.value,
            periodStart = section, periodEnd = section + 1, periods = setOf(section, section + 1), name = name, location = "测试教室",
            date = start.toLocalDate().toString(), startTime = start.format(clock),
            endTime = start.plusMinutes(endOffset - offset).format(clock))
        return AppCore.courses.find(AppCore.courses.insert(row))!!
    }

    private fun exam(name: String, offset: Long = 20, at: LocalDateTime? = null): Exam {
        val start = at ?: LocalDateTime.now(zone).withSecond(0).withNano(0).plusMinutes(offset)
        val exam = Exam(UUID.randomUUID().toString(), semester, name, "期末考试",
            start.toLocalDate().toString(), start.format(clock), start.plusMinutes(90).format(clock), "测试考场")
        AppCore.exams.replace(semester, AppCore.exams.forSemester(semester) + exam)
        return exam
    }

    private fun dismissed(row: StoredCourse): Long? = LiveDismissReceiver.dismissedUntil(context,
        LiveNotificationPlan.courseEvent(row, LiveNotificationPlan.startEpochMillis(row)!!), LiveNotificationPlan.startEpochMillis(row)!!, System.currentTimeMillis())

    private fun enableMultiple() {
        AppCore.prefs.liveLeadMinutes = 45
        AppCore.prefs.liveDurationMinutes = 45
        AppCore.prefs.liveEndNotificationEnabled = true
        AppCore.prefs.liveExamNotificationEnabled = true
        AppCore.prefs.liveExamLeadMinutes = 60
        AppCore.prefs.liveExamDurationMinutes = 60
    }

    private fun active() = manager.activeNotifications.filter { LiveNotificationSession.owns(it.tag, it.id, it.notification) }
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
        val start = LiveNotificationPlan.startEpochMillis(row)!!
        // 上一版超时/删除回调可能写下这种没有来源标记的课前记录。
        context.getSharedPreferences("dismissed_course_live_updates", 0).edit().putLong(start.toString(), start).apply()
        LiveNotificationManager.refresh(context)
        val notification = posted(row.name).notification
        assertEquals(start, notification.`when`)
        assertNull(dismissed(row))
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
            val liveRefresh = field(activity, "liveRefresh")
            val running = field(liveRefresh, "running") as java.util.concurrent.atomic.AtomicBoolean
            await { !running.get() }
            LiveNotificationManager.cancel(context)
            Thread.sleep(500)
            assertTrue(active().isEmpty())
            instrumentation.runOnMainSync {
                (field(activity, "calendarReceiver") as BroadcastReceiver).onReceive(activity, Intent(Intent.ACTION_TIME_TICK))
            }
            assertEquals(LiveNotificationPlan.startEpochMillis(row), posted(row.name).notification.`when`)
        }
    }

    private fun field(target: Any, name: String): Any = target.javaClass.getDeclaredField(name)
        .apply { isAccessible = true }.get(target)!!

    @Test fun repeatedProgressRefreshKeepsTheOriginalDeadlineAndSystemKey() {
        val row = course("持续时间检查")
        LiveNotificationManager.refresh(context)
        val first = posted(row.name)
        val deadline = LiveNotificationPlan.startEpochMillis(row)!!
        assertNotNull(first.notification.extras.getString(LiveNotificationSession.EXTRA_SESSION))
        repeat(3) {
            Thread.sleep(250)
            LiveNotificationManager.refresh(context)
            val updated = posted(row.name)
            assertEquals(first.key, updated.key)
            assertEquals(deadline, LiveNotificationSession.all(context).single().window.closesAt)
            if (Build.VERSION.SDK_INT < 36) {
                val expectedExpiry = updated.postTime + updated.notification.timeoutAfter
                assertTrue("刷新不能缩短或延长绝对截止时间", expectedExpiry in deadline - 1_000..deadline + 2_000)
            } else {
                // 系统可能自动补三天 TTL，但不能再安排课程边界的共享队列超时。
                assertTrue(updated.notification.timeoutAfter == 0L || updated.notification.timeoutAfter >= 86_400_000L)
            }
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
            await { active().size == 1 && active().single().id == LiveNotificationSession.all(context).single().notificationId }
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
        await { active().singleOrNull()?.key?.let { it != old.key } == true }
        val current = posted(row.name)
        assertNotEquals(old.key, current.key)
        assertNotEquals(old.notification.deleteIntent, current.notification.deleteIntent)
        // 模拟旧超时消息迟到：系统按旧 tag/id 撤销，不得命中新窗口。
        manager.cancel(old.tag, old.id)
        old.notification.deleteIntent.send()
        Thread.sleep(400)
        assertNull(dismissed(row))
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
        assertNull(dismissed(replacement))
    }

    @Test fun deliberateDismissalOfTheCurrentCountdownStillSuppressesIt() {
        val row = course("手动划掉检查")
        LiveNotificationManager.refresh(context)
        val current = posted(row.name)
        manager.cancel(current.tag, current.id)
        current.notification.deleteIntent.send()
        val start = LiveNotificationPlan.startEpochMillis(row)!!
        await { dismissed(row) == start }
        LiveNotificationManager.refresh(context)
        await { active().isEmpty() }
    }

    @Test fun realCountdownExpiryKeepsTheOtherLiveUpdateAndDoesNotCountAsASwipe() {
        // 课程接口按分钟记录；保留至少八秒，真实等待最短的一分钟展示窗口到期。
        val remaining = 60 - LocalDateTime.now(zone).second
        if (remaining < 8) Thread.sleep((remaining + 1) * 1_000L)
        val row = course("真实到期检查")
        AppCore.prefs.liveDurationMinutes = 1
        AppCore.prefs.liveExamNotificationEnabled = true
        AppCore.prefs.liveExamLeadMinutes = 60
        AppCore.prefs.liveExamDurationMinutes = 60
        val other = exam("到期后继续显示的考试")
        val start = LiveNotificationPlan.startEpochMillis(row)!!
        val deadline = LiveNotificationWindow.forClass(start, 10, 1).closesAt
        LiveNotificationManager.refresh(context)
        val first = posted(row.name)
        val otherKey = posted(other.name).key
        while (System.currentTimeMillis() < deadline - 750) {
            assertTrue("配置的显示窗口结束前通知不能消失", active().any { it.key == first.key })
            Thread.sleep(200)
        }
        await(5_000) { active().none { it.key == first.key } }
        assertEquals(otherKey, posted(other.name).key)
        assertNull("到期关闭不能记录成手动划掉", dismissed(row))
    }

    @Test fun classEndNextStartExamAndDownloadCoexistAndSwitchesOnlyRemoveTheirOwnNotifications() {
        enableMultiple()
        val current = course("本节课下课", -30, 5)
        val next = course("下一节课上课", 20, 110, section = 3)
        val exam = exam("同时提醒的考试", 30)
        manager.createNotificationChannel(NotificationChannel(downloadChannel, "下载共存检查", NotificationManager.IMPORTANCE_LOW))
        manager.notify(downloadId, UpdateDownloadNotification.create(context, downloadChannel, "3.0.0", 37))
        LiveNotificationManager.refresh(context)
        val rows = listOf(posted(current.name), posted(next.name), posted(exam.name))
        assertEquals(LiveNotificationPlan.endEpochMillis(current), rows[0].notification.`when`)
        assertEquals(LiveNotificationPlan.startEpochMillis(next), rows[1].notification.`when`)
        assertTrue(rows[0].notification.extras.getString(Notification.EXTRA_TEXT)!!.contains("下课"))
        assertTrue(rows[1].notification.extras.getString(Notification.EXTRA_TEXT)!!.contains("上课"))
        assertEquals(3, rows.map { it.key }.toSet().size)
        assertEquals("各倒计时的数字通知 ID 也必须独立，不能只依赖 tag", 3, rows.map { it.id }.toSet().size)
        assertEquals(3, rows.map { it.notification.deleteIntent }.toSet().size)
        repeat(2) {
            Thread.sleep(300)
            LiveNotificationManager.refresh(context)
            rows.forEach { old -> assertEquals(old.key, posted(old.notification.extras.getString(Notification.EXTRA_TITLE)!!).key) }
        }
        rows.forEach { row ->
            assertEquals(0, row.notification.flags and Notification.FLAG_GROUP_SUMMARY)
            if (LiveUpdatePlatform.isSupported()) assertEquals(true, LiveUpdatePlatform.isEligible(row.notification))
        }
        assertTrue(LiveNotificationManager.liveUpdateStatus(context).contains("3 条"))
        AppCore.prefs.liveNotificationEnabled = false
        LiveNotificationManager.refresh(context)
        await { active().size == 2 }
        assertEquals(rows[0].key, posted(current.name).key)
        assertEquals(rows[2].key, posted(exam.name).key)
        AppCore.prefs.liveEndNotificationEnabled = false
        LiveNotificationManager.refresh(context)
        await { active().size == 1 }
        assertEquals(rows[2].key, posted(exam.name).key)
        AppCore.prefs.liveExamNotificationEnabled = false
        LiveNotificationManager.refresh(context)
        await { active().isEmpty() }
        assertEquals(37, manager.activeNotifications.single { it.id == downloadId }.notification.extras.getInt(Notification.EXTRA_PROGRESS))
    }

    @Test fun dismissingOneSimultaneousExamDoesNotHideTheOtherExamOrCourse() {
        enableMultiple()
        val course = course("同一时刻的课程", 12)
        val start = LocalDateTime.parse("${course.date}T${course.startTime}")
        val first = exam("同一时刻考试一", at = start)
        val second = exam("同一时刻考试二", at = start)
        LiveNotificationManager.refresh(context)
        val courseKey = posted(course.name).key
        val examKey = posted(second.name).key
        val hidden = posted(first.name)
        manager.cancel(hidden.tag, hidden.id)
        hidden.notification.deleteIntent.send()
        await { active().size == 2 }
        LiveNotificationManager.refresh(context)
        assertEquals(courseKey, posted(course.name).key)
        assertEquals(examKey, posted(second.name).key)
        assertNull(dismissed(course))
        assertNotNull(LiveDismissReceiver.dismissedUntil(context, LiveNotificationPlan.examEvent(first, cn.wyu.timetable.data.AgendaEvent.millis(first.date, first.startTime)!!),
            LiveNotificationPlan.startEpochMillis(course)!!, System.currentTimeMillis()))
    }

    @Test fun manualExamUsesExamWindowAndReconcilesEditsAndDeletion() {
        enableMultiple()
        val soon = LocalDateTime.now(zone).plusMinutes(15).withSecond(0).withNano(0)
        val start = if (soon.hour == 23 && soon.minute >= 50) soon.toLocalDate().plusDays(1).atStartOfDay() else soon
        val task = ManualAgenda(title = "$semester 自建考试", date = start.toLocalDate().toString(),
            startTime = start.format(clock), endTime = start.plusMinutes(10).format(clock), location = "自建考场")
        val id = AppCore.agendaTasks.save(task)
        fun shown() = active().filter { it.notification.extras.getString(Notification.EXTRA_TITLE) == task.title }
        fun save(value: ManualAgenda) {
            AppCore.agendaTasks.save(value.copy(id = id))
            LiveNotificationManager.refresh(context)
        }
        try {
            LiveNotificationManager.refresh(context)
            assertTrue("普通日程不会触发考试胶囊", shown().isEmpty())
            val marked = task.copy(tags = listOf("考试"))
            save(marked)
            val first = posted(task.title)
            assertEquals(start.atZone(zone).toInstant().toEpochMilli(), first.notification.`when`)
            val text = first.notification.extras.getCharSequence(Notification.EXTRA_TEXT).toString()
            assertTrue("胶囊显示考试时间与用户填写的考场", "考试" in text && "自建考场" in text)
            if (LiveUpdatePlatform.isSupported()) assertEquals(true, LiveUpdatePlatform.isEligible(first.notification))

            val moved = start.plusMinutes(3)
            val updated = marked.copy(startTime = moved.format(clock), location = "改期考场")
            save(updated)
            await {
                shown().singleOrNull()?.notification?.`when` == moved.atZone(zone).toInstant().toEpochMilli()
            }
            assertTrue(posted(task.title).notification.extras.getCharSequence(Notification.EXTRA_TEXT).toString().contains("改期考场"))

            AppCore.prefs.liveExamNotificationEnabled = false
            LiveNotificationManager.refresh(context)
            await { shown().isEmpty() }
            AppCore.prefs.liveExamNotificationEnabled = true
            AppCore.prefs.liveExamLeadMinutes = 1
            LiveNotificationManager.refresh(context)
            assertTrue("未到自建考试的提醒窗口时保持隐藏", shown().isEmpty())
            AppCore.prefs.liveExamLeadMinutes = 60
            AppCore.prefs.liveExamDurationMinutes = 60

            LiveNotificationManager.refresh(context)
            posted(task.title)
            save(task)
            await { shown().isEmpty() }
            save(updated)
            posted(task.title)
            AppCore.agendaTasks.delete(id)
            LiveNotificationManager.refresh(context)
            await { shown().isEmpty() }
        } finally { AppCore.agendaTasks.delete(id) }
    }

    @Test fun dismissingEndCountdownLeavesTheNextClassAndExamActive() {
        enableMultiple()
        val current = course("暂时隐藏下课倒计时", -30, 5)
        val next = course("下课静默期间的上课提醒", 20, 110, section = 3)
        val other = exam("下课静默期间的考试")
        LiveNotificationManager.refresh(context)
        val hidden = posted(current.name)
        val nextKey = posted(next.name).key
        val examKey = posted(other.name).key
        val before = System.currentTimeMillis()
        manager.cancel(hidden.tag, hidden.id)
        hidden.notification.deleteIntent.send()
        await { dismissed(current) != null && active().none { it.key == hidden.key } }
        val until = dismissed(current)!!
        assertTrue("首次隐藏下课倒计时仍应只静默两分钟", until in before + 120_000L..System.currentTimeMillis() + 120_000L)
        LiveNotificationManager.refresh(context)
        assertEquals(nextKey, posted(next.name).key)
        assertEquals(examKey, posted(other.name).key)
        assertEquals(2, active().size)
    }

    @Test fun changingOneWindowPreservesOtherSessionsAndIgnoresTheOldDeleteCallback() {
        enableMultiple()
        val row = course("调整窗口的课程")
        val other = exam("窗口不变的考试")
        AppCore.prefs.liveDurationMinutes = 2
        // 提前 45 分钟、显示两分钟的窗口尚不可见；先使用 10 分钟提前量打开它。
        AppCore.prefs.liveLeadMinutes = 10
        LiveNotificationManager.refresh(context)
        val old = posted(row.name)
        val otherKey = posted(other.name).key
        AppCore.prefs.liveDurationMinutes = 10
        LiveNotificationManager.refresh(context)
        await { active().none { it.key == old.key } }
        val updated = posted(row.name)
        assertNotEquals(old.key, updated.key)
        manager.cancel(old.tag, old.id)
        old.notification.deleteIntent.send()
        Thread.sleep(300)
        LiveNotificationManager.refresh(context)
        assertEquals(updated.key, posted(row.name).key)
        assertEquals(otherKey, posted(other.name).key)
        assertNull(dismissed(row))
        assertEquals(2, LiveNotificationSession.all(context).size)
    }

    @Test fun deletingOneCoursePreservesTheOtherCountdownKey() {
        enableMultiple()
        val first = course("稍后上课一", 12, 15)
        val second = course("稍后上课二", 20, 110, section = 3)
        LiveNotificationManager.refresh(context)
        posted(first.name)
        val remaining = posted(second.name)
        AppCore.courses.deleteById(first.id)
        LiveNotificationManager.refresh(context)
        await { active().size == 1 }
        assertEquals(remaining.key, posted(second.name).key)
        assertEquals(setOf(remaining.tag to remaining.id), LiveNotificationSession.all(context)
            .map { it.systemTag to it.notificationId }.toSet())
    }

    @Test fun dismissedUpcomingClassBecomesEndCountdownWithoutReplacingOtherUpdates() {
        val remaining = 60 - LocalDateTime.now(zone).second
        if (remaining < 8) Thread.sleep((remaining + 1) * 1_000L)
        enableMultiple()
        val row = course("开课切换检查", 1, 30)
        val other = exam("开课时继续显示的考试")
        LiveNotificationManager.refresh(context)
        val preClass = posted(row.name)
        val examKey = posted(other.name).key
        val start = LiveNotificationPlan.startEpochMillis(row)!!
        manager.cancel(preClass.tag, preClass.id)
        preClass.notification.deleteIntent.send()
        await { dismissed(row) == start && active().none { it.key == preClass.key } }
        assertEquals(examKey, posted(other.name).key)
        // 真实等待开课边界闹钟，不能依赖页面刷新来恢复下课倒计时。
        await(start - System.currentTimeMillis() + 5_000L) {
            active().any { it.notification.extras.getString(Notification.EXTRA_TITLE) == row.name }
        }
        val inClass = posted(row.name)
        assertNotEquals(preClass.key, inClass.key)
        assertEquals(LiveNotificationPlan.endEpochMillis(row), inClass.notification.`when`)
        preClass.notification.deleteIntent.send()
        Thread.sleep(300)
        assertNull(dismissed(row))
        assertEquals(inClass.key, posted(row.name).key)
        assertEquals(examKey, posted(other.name).key)
    }

    @Test fun realClassEndRemovesOnlyItselfWhileNextClassExamAndDownloadRemainVisible() {
        val remaining = 60 - LocalDateTime.now(zone).second
        if (remaining < 8) Thread.sleep((remaining + 1) * 1_000L)
        enableMultiple()
        val ending = course("真实下课边界", -30, 1)
        val next = course("下课后继续显示的下一节", 20, 110, section = 3)
        val other = exam("下课后继续显示的考试", 30)
        manager.createNotificationChannel(NotificationChannel(downloadChannel, "下课共存检查", NotificationManager.IMPORTANCE_LOW))
        manager.notify(downloadId, UpdateDownloadNotification.create(context, downloadChannel, "3.0.0", 37))
        LiveNotificationManager.refresh(context)
        val endNotification = posted(ending.name)
        val nextNotification = posted(next.name)
        val examNotification = posted(other.name)
        val deadline = LiveNotificationPlan.endEpochMillis(ending)!!
        // 穿过真实下课时间连续观察；其余通知不能先被撤销再重建。
        while (System.currentTimeMillis() < deadline + 2_000L) {
            val keys = manager.activeNotifications.map { it.key }.toSet()
            assertTrue("下课不能清掉下一节的上课倒计时", nextNotification.key in keys)
            assertTrue("下课不能清掉考试倒计时", examNotification.key in keys)
            assertTrue(manager.activeNotifications.any { it.id == downloadId })
            Thread.sleep(100)
        }
        await { active().none { it.key == endNotification.key } }
        // 补一次常规刷新并发送迟到的到期回调，也不能撤销幸存的通知。
        LiveNotificationManager.refresh(context)
        endNotification.notification.deleteIntent.send()
        Thread.sleep(300)
        assertEquals(nextNotification.key, posted(next.name).key)
        assertEquals(examNotification.key, posted(other.name).key)
        assertNull(dismissed(ending))
        assertNull(dismissed(next))
        assertEquals(37, manager.activeNotifications.single { it.id == downloadId }.notification.extras.getInt(Notification.EXTRA_PROGRESS))
    }

    @Test fun numericIdCleanupAndOldEndCallbackCannotClearOtherCountdownsOrRecreatedSessions() {
        enableMultiple()
        val ending = course("独立编号的下课倒计时", -30, 5)
        val next = course("独立编号的下一节课", 20, 110, section = 3)
        val other = exam("独立编号的考试", 30)
        LiveNotificationManager.refresh(context)
        val old = posted(ending.name)
        val nextNotification = posted(next.name)
        val examNotification = posted(other.name)
        assertEquals("不能共用数字通知 ID", 3, setOf(old.id, nextNotification.id, examNotification.id).size)
        AppCore.courses.deleteById(ending.id)
        LiveNotificationManager.refresh(context)
        // 覆盖只以数字 ID 定位的清理路径，不依赖 tag 区分不同倒计时。
        manager.activeNotifications.filter { it.id == old.id }.forEach { manager.cancel(it.tag, it.id) }
        old.notification.deleteIntent.send()
        Thread.sleep(300)
        assertEquals(nextNotification.key, posted(next.name).key)
        assertEquals(examNotification.key, posted(other.name).key)
        val oldIds = setOf(old.id, nextNotification.id, examNotification.id)
        LiveNotificationManager.cancel(context)
        LiveNotificationManager.refresh(context)
        val recreated = listOf(posted(next.name), posted(other.name))
        assertTrue("清空后重建也不能复用仍可能收到旧超时的 ID", recreated.none { it.id in oldIds })
        manager.activeNotifications.filter { it.id in oldIds }.forEach { manager.cancel(it.tag, it.id) }
        old.notification.deleteIntent.send()
        Thread.sleep(300)
        recreated.forEach { notification ->
            assertEquals(notification.key, posted(notification.notification.extras.getString(Notification.EXTRA_TITLE)!!).key)
        }
    }

    @Test fun upgradingSharedIdSessionKeepsOtherNotificationsAndRejectsLegacyTimeouts() {
        enableMultiple()
        val row = course("从共享编号升级的课程")
        val other = exam("升级期间保留的考试")
        LiveNotificationManager.refresh(context)
        val current = posted(row.name)
        val examNotification = posted(other.name)
        val legacyTag = "course-live:legacy-${UUID.randomUUID()}"
        synchronized(LiveNotificationManager) {
            val prefs = context.getSharedPreferences("active_course_live_session", 0)
            val rows = JSONArray(prefs.getString("sessions", "[]"))
            for (index in 0 until rows.length()) {
                val session = rows.getJSONObject(index)
                if (session.getString("event") == LiveNotificationPlan.courseEvent(row, LiveNotificationPlan.startEpochMillis(row)!!)) {
                    session.remove("id") // 上一版 JSON 没有数字编号，默认共用 9001。
                    session.remove("untagged")
                    session.put("tag", legacyTag)
                }
            }
            prefs.edit().putString("sessions", rows.toString()).commit()
            manager.cancel(current.tag, current.id)
            manager.notify(legacyTag, 9001, current.notification.clone().apply {
                deleteIntent = null
                flags = flags and Notification.FLAG_FOREGROUND_SERVICE.inv()
            })
            LiveNotificationManager.refresh(context)
        }
        val upgraded = posted(row.name)
        assertNotEquals(9001, upgraded.id)
        assertNotEquals(legacyTag, upgraded.tag)
        await { active().none { it.tag == legacyTag } }
        manager.cancel(legacyTag, 9001)
        Thread.sleep(300)
        assertEquals(upgraded.key, posted(row.name).key)
        assertEquals(examNotification.key, posted(other.name).key)
    }

    @Test fun secondTicksReuseThePlanAndDataRefreshPicksUpStoredEdits() {
        enableMultiple()
        val course = course("提醒计划课程", 5)
        val exam = exam("提醒计划考试", 10)
        LiveNotificationManager.refresh(context)
        val courseKey = posted(course.name).key
        val examKey = posted(exam.name).key

        synchronized(LiveNotificationManager) {
            // 直接改数据库，模拟数据变更回调到达前的一次秒级更新。
            AppCore.courses.update(course.copy(name = "已编辑的提醒课程"))
            AppCore.exams.replace(semester, listOf(exam.copy(name = "已编辑的提醒考试")))
            LiveNotificationManager.tick(context)
            assertEquals(courseKey, posted(course.name).key)
            assertEquals(examKey, posted(exam.name).key)
            LiveNotificationManager.refresh(context)
        }

        assertEquals(courseKey, posted("已编辑的提醒课程").key)
        assertEquals(examKey, posted("已编辑的提醒考试").key)
    }

    @Test fun visibleDigitsTickIndependentlyForClassStartEndAndExamWithoutChangingKeys() {
        enableMultiple()
        val current = course("操作系统数字倒计时", -30, 5)
        val next = course("上课数字倒计时", 20, 110, section = 3)
        val exam = exam("考试数字倒计时", 30)
        LiveNotificationManager.refresh(context)
        val entries = listOf(Triple(current.name, "距离下课", "class-end"),
            Triple(next.name, "距离上课", "class-start"), Triple(exam.name, "距离考试", "exam"))
        val before = entries.associate { (name, label, artifact) ->
            val notification = posted(name)
            assertNativeCountdownVisible(notification.notification, label, "live-countdown-$artifact")
            assertNativeCountdownVisible(notification.notification, label, "live-countdown-$artifact-expanded", expanded = true)
            assertTrue(notification.notification.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER))
            assertTrue(notification.notification.extras.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN))
            if (LiveUpdatePlatform.isSupported()) {
                assertEquals(true, LiveUpdatePlatform.isEligible(notification.notification))
                assertNull("保留系统计时器，不用静态短文本覆盖它", Notification::class.java
                    .getMethod("getShortCriticalText").invoke(notification.notification))
            }
            name to notification
        }
        fun seconds(notification: StatusBarNotification): Long {
            val text = notification.notification.extras.getCharSequence(Notification.EXTRA_TEXT).toString()
            val clock = Regex("\\d{2,}:\\d{2}:\\d{2}").find(text)!!.value.split(':').map { it.toLong() }
            return clock[0] * 3_600L + clock[1] * 60L + clock[2]
        }
        // 依赖真实后台任务更新，不在测试中主动刷新来掩盖数字不递减的问题。
        await(8_000) { before.all { (name, previous) ->
            val updated = active().singleOrNull { it.notification.extras.getString(Notification.EXTRA_TITLE) == name }
            updated != null && updated.key == previous.key && seconds(updated) < seconds(previous)
        } }
        before.forEach { (name, previous) ->
            val updated = posted(name)
            assertEquals(previous.notification.`when`, updated.notification.`when`)
            assertTrue(seconds(updated) >= 0)
        }
    }

    @Test fun countdownCadenceRemainsOneSecondInBackgroundWithoutExtraNotifications() {
        enableMultiple()
        val current = course("后台秒级下课", -30, 5)
        val next = course("后台秒级上课", 20, 110, section = 3)
        val exam = exam("后台秒级考试", 30)
        val today = LocalDateTime.now(zone).toLocalDate().toString()
        listOf("examCheckedDate", "scheduleCheckedDate").forEach { AppCore.prefs.putString(it, today) }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            val names = listOf(current.name, next.name, exam.name)
            val original = names.associateWith { posted(it) }
            scenario.moveToState(Lifecycle.State.CREATED)
            Thread.sleep(2_000)
            val observed = names.associateWith { mutableListOf<Long>() }
            val last = names.associateWith { posted(it).notification.extras.getCharSequence(Notification.EXTRA_TEXT).toString() }.toMutableMap()
            val start = SystemClock.elapsedRealtime()
            while (SystemClock.elapsedRealtime() - start < 12_000L) {
                val rows = active()
                assertEquals("保持三条倒计时，不添加额外的服务通知", 3, rows.size)
                names.forEach { name ->
                    val row = rows.single { it.notification.extras.getString(Notification.EXTRA_TITLE) == name }
                    assertEquals(original.getValue(name).key, row.key)
                    val text = row.notification.extras.getCharSequence(Notification.EXTRA_TEXT).toString()
                    if (text != last[name]) {
                        observed.getValue(name) += SystemClock.elapsedRealtime()
                        last[name] = text
                    }
                }
                Thread.sleep(50)
            }
            observed.forEach { (name, times) ->
                val gaps = times.zipWithNext { a, b -> b - a }
                android.util.Log.i("WyuLiveCadence", "$name: changes=${times.size}, gapsMs=$gaps")
                assertTrue("$name 在 12 秒内应至少有 9 次真实数字更新，实际 ${times.size} 次，间隔 $gaps", times.size >= 9)
                assertTrue("$name 的平均间隔应接近一秒：$gaps", gaps.average() in 750.0..1_400.0)
                assertTrue("$name 不应再有数秒停顿：$gaps", gaps.all { it <= 2_200L })
            }
            assertEquals("复用一条已有倒计时承载前台任务", 1,
                active().count { it.notification.flags and Notification.FLAG_FOREGROUND_SERVICE != 0 })
        }
    }

    @Test fun recoveryAlarmRestartsStoppedTicksWithoutReplacingVisibleNotifications() {
        enableMultiple()
        val current = course("恢复检查下课", -30, 5)
        val next = course("恢复检查上课", 20, 110, section = 3)
        val exam = exam("恢复检查考试", 30)
        LiveNotificationManager.refresh(context)
        val original = listOf(current.name, next.name, exam.name).associateWith { posted(it).key }
        await { active().any { it.notification.flags and Notification.FLAG_FOREGROUND_SERVICE != 0 } }
        synchronized(LiveNotificationManager) { LiveCountdownTicker.stop() }
        Thread.sleep(300) // 等最后一批已交给系统的通知完成入队。
        val frozen = posted(current.name).notification.extras.getCharSequence(Notification.EXTRA_TEXT).toString()
        val stoppedAt = SystemClock.elapsedRealtime()
        Thread.sleep(1_500)
        assertEquals(frozen, posted(current.name).notification.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
        // 不主动调用 refresh；无精确闹钟授权时，恢复检查允许系统批处理延迟。
        val exact = Build.VERSION.SDK_INT < 31 || context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()
        val recoveryLimit = if (exact) 35_000L else 80_000L
        await(recoveryLimit) { posted(current.name).notification.extras.getCharSequence(Notification.EXTRA_TEXT).toString() != frozen }
        val elapsed = SystemClock.elapsedRealtime() - stoppedAt
        android.util.Log.i("WyuLiveCadence", "recoveryAfterMs=$elapsed, exactAlarmAllowed=$exact")
        assertTrue("恢复应来自低频检查，而非旧的一秒闹钟：$elapsed", elapsed in 20_000L..recoveryLimit)
        val resumed = posted(current.name).notification.extras.getCharSequence(Notification.EXTRA_TEXT).toString()
        await(3_000) { posted(current.name).notification.extras.getCharSequence(Notification.EXTRA_TEXT).toString() != resumed }
        original.forEach { (name, key) -> assertEquals(key, posted(name).key) }
        assertEquals(3, active().size)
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
