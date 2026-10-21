package cn.wyu.timetable.reminder

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.wyu.timetable.MainActivity
import cn.wyu.timetable.R
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.runner.RunWith

/** 在真实 Android 通知实现上检查旧、新提升规则及普通通知保底。 */
@RunWith(AndroidJUnit4::class)
class LiveNotificationCompatibilityTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val manager get() = context.getSystemService(NotificationManager::class.java)
    private val channel = "live_compat_instrumentation"
    private val id = 9198

    @Before fun setUp() {
        manager.createNotificationChannel(NotificationChannel(channel, "兼容性检查", NotificationManager.IMPORTANCE_DEFAULT))
    }

    @After fun tearDown() {
        manager.cancel(id)
        manager.cancel(9102)
        manager.deleteNotificationChannel(channel)
    }

    private fun builder() = Notification.Builder(context, channel)
        .setSmallIcon(R.drawable.ic_notification)
        .setContentTitle("即将上课")
        .setContentText("教学楼 · 08:30 上课")
        .setOngoing(true)
        .setWhen(System.currentTimeMillis() + 30_000L)
        .setUsesChronometer(true)
        .setChronometerCountDown(true)

    @Test fun testActualPlatformAcceptsPromotionWithoutRequiringNewRequestMethod() {
        assumeTrue("系统未提供实时通知接口", LiveUpdatePlatform.isSupported())
        val notification = LiveUpdatePlatform.build(builder())
        assertEquals(true, LiveUpdatePlatform.isEligible(notification))
        assertNull(notification.contentView)
        assertNull(notification.bigContentView)
        val hasNewRequest = runCatching {
            Notification.Builder::class.java.getMethod("setRequestPromotedOngoing", Boolean::class.javaPrimitiveType)
        }.isSuccess
        android.util.Log.i("WyuLiveCompatibility", "sdk=${android.os.Build.VERSION.SDK_INT}, newRequest=$hasNewRequest, " +
            "eligible=${LiveUpdatePlatform.isEligible(notification)}, colorized=${notification.extras.getBoolean(Notification.EXTRA_COLORIZED)}")
        if (!hasNewRequest) {
            // Android 16 初版只有旧资格规则，不能因缺少 16.1 方法而退回自定义布局。
            assertTrue(notification.extras.getBoolean(Notification.EXTRA_COLORIZED))
        }
    }

    @Test fun testNewRequestAndLegacyColorizationFollowActualEligibilityRules() {
        assumeTrue("系统未提供实时通知接口", LiveUpdatePlatform.isSupported())
        val request = runCatching {
            Notification.Builder::class.java.getMethod("setRequestPromotedOngoing", Boolean::class.javaPrimitiveType)
        }.getOrNull()
        val candidate = builder().setColorized(false)
        request?.invoke(candidate, true)
        val expectedColorized = LiveUpdatePlatform.isEligible(candidate.build()) == false
        val actual = LiveUpdatePlatform.build(builder())
        assertEquals(expectedColorized, actual.extras.getBoolean(Notification.EXTRA_COLORIZED))
        assertEquals(true, LiveUpdatePlatform.isEligible(actual))
    }

    @Test fun testUnpromotableNotificationDoesNotKeepLegacyColorization() {
        assumeTrue("系统未提供实时通知接口", LiveUpdatePlatform.isSupported())
        val notification = LiveUpdatePlatform.build(builder().setOngoing(false))
        assertEquals(false, LiveUpdatePlatform.isEligible(notification))
        assertFalse(notification.extras.getBoolean(Notification.EXTRA_COLORIZED))
    }

    @Test fun testOrdinaryCountdownUsesSystemTemplateAndSurvivesPosting() {
        val open = PendingIntent.getActivity(context, id, Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val target = System.currentTimeMillis() + 30_000L
        val notification = LiveNotificationManager.buildStandardNotification(context,
            "测试课程", "距离上课 · 教学楼", 100, 25, target, 30_000L, open, channel = channel)
        assertNull(notification.contentView)
        assertNull(notification.bigContentView)
        assertEquals("android.app.Notification\$BigTextStyle", notification.extras.getString(Notification.EXTRA_TEMPLATE))
        assertEquals(25, notification.extras.getInt(Notification.EXTRA_PROGRESS))
        assertTrue(notification.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER))
        assertTrue(notification.extras.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN))
        manager.notify(id, notification)
        val expires = System.currentTimeMillis() + 3_000L
        var posted: Notification? = null
        while (posted == null && System.currentTimeMillis() < expires) {
            posted = manager.activeNotifications.firstOrNull { it.id == id }?.notification
            if (posted == null) Thread.sleep(50L)
        }
        assertNotNull("普通倒计时应进入系统通知列表", posted)
        assertEquals(target, posted!!.`when`)
    }

    @Test fun testCourseLiveCountdownKeepsItsTimerWhenSharingProgressRendering() {
        assumeTrue("系统未提供实时通知接口", LiveUpdatePlatform.isSupported())
        assertTrue(LiveNotificationManager.postTest(context, live = true))
        val expires = System.currentTimeMillis() + 3_000L
        var posted: Notification? = null
        while (posted == null && System.currentTimeMillis() < expires) {
            posted = manager.activeNotifications.firstOrNull { it.id == 9102 }?.notification
            if (posted == null) Thread.sleep(50L)
        }
        assertNotNull(posted)
        assertEquals(true, LiveUpdatePlatform.isEligible(posted!!))
        assertEquals("android.app.Notification\$ProgressStyle", posted!!.extras.getString(Notification.EXTRA_TEMPLATE))
        assertTrue(posted!!.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER))
        assertTrue(posted!!.extras.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN))
    }

    @Test fun testOrdinaryCountdownShowsVisibleDigitsInTheActualSystemTemplate() {
        val open = PendingIntent.getActivity(context, id, Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val target = System.currentTimeMillis() + 95 * 60_000L
        val notification = LiveNotificationManager.buildStandardNotification(context,
            "操作系统", "北主楼802 · 11:45 下课", 100, 40, target, 60_000, open, channel = channel)
        // BigTextStyle 的正文位于展开模板，折叠模板以系统 Chronometer 呈现时间。
        assertNativeCountdownVisible(notification, "倒计时", "live-countdown-standard", expanded = true)
        assertEquals(target, notification.`when`)
        assertTrue(notification.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER))
        assertTrue(notification.extras.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN))
    }
}
