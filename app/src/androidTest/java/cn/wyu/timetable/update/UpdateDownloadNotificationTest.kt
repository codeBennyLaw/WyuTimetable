package cn.wyu.timetable.update

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.wyu.timetable.reminder.LiveUpdatePlatform
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** 使用系统通知实现检查下载实时进度与结束状态，覆盖普通通知保底。 */
@RunWith(AndroidJUnit4::class)
class UpdateDownloadNotificationTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val manager get() = context.getSystemService(NotificationManager::class.java)
    private val channel = "download_live_instrumentation"

    @Before fun setUp() {
        manager.createNotificationChannel(NotificationChannel(channel, "下载通知检查", NotificationManager.IMPORTANCE_LOW))
    }

    @After fun tearDown() {
        manager.deleteNotificationChannel(channel)
    }

    @Test fun downloadingRetainsNativeProgressAndProvidesLivePercentage() {
        for (progress in listOf(0, 37, 99)) {
            val notification = UpdateDownloadNotification.create(context, channel, "2.10.5", progress)
            assertEquals(progress, notification.extras.getInt(Notification.EXTRA_PROGRESS))
            assertEquals(100, notification.extras.getInt(Notification.EXTRA_PROGRESS_MAX))
            assertFalse(notification.extras.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE))
            assertTrue(notification.flags and Notification.FLAG_ONGOING_EVENT != 0)
            assertFalse(notification.flags and Notification.FLAG_AUTO_CANCEL != 0)
            assertEquals("版本 2.10.5 · $progress%", notification.extras.getString(Notification.EXTRA_TEXT))
            assertNotNull(notification.contentIntent)
            assertTrue(notification.actions.isNullOrEmpty())
            assertNull(notification.contentView)
            assertNull(notification.bigContentView)
            assertFalse(notification.extras.getBoolean(Notification.EXTRA_SHOW_WHEN))
            if (LiveUpdatePlatform.isSupported()) {
                assertEquals(true, LiveUpdatePlatform.isEligible(notification))
                assertEquals("android.app.Notification\$ProgressStyle", notification.extras.getString(Notification.EXTRA_TEMPLATE))
                assertEquals("$progress%", Notification::class.java.getMethod("getShortCriticalText").invoke(notification))
                val request = runCatching { Notification::class.java.getMethod("isRequestPromotedOngoing") }.getOrNull()
                if (request != null) assertEquals(true, request.invoke(notification))
            }
        }
    }

    @Test fun finishedDownloadKeepsLiveInstallEntryWhereSupported() {
        val notification = UpdateDownloadNotification.create(context, channel, "5.0.0", 100,
            finished = true, installable = true)
        assertEquals(channel, notification.channelId)
        assertEquals("更新已下载", notification.extras.getString(Notification.EXTRA_TITLE))
        assertEquals("点击安装更新", notification.extras.getString(Notification.EXTRA_TEXT))
        val install = notification.actions.single()
        assertEquals("安装", install.title.toString())
        assertEquals(notification.contentIntent, install.actionIntent)
        if (LiveUpdatePlatform.isSupported()) {
            assertTrue(notification.flags and Notification.FLAG_ONGOING_EVENT != 0)
            assertEquals(0, notification.flags and Notification.FLAG_AUTO_CANCEL)
            assertEquals(100, notification.extras.getInt(Notification.EXTRA_PROGRESS))
            assertEquals(true, LiveUpdatePlatform.isEligible(notification))
            assertEquals("android.app.Notification\$ProgressStyle", notification.extras.getString(Notification.EXTRA_TEMPLATE))
            assertEquals("待安装", Notification::class.java.getMethod("getShortCriticalText").invoke(notification))
        } else assertOrdinaryResult(notification)
    }

    @Test fun failedDownloadEndsLiveProgressAndRemainsDismissible() {
        val notification = UpdateDownloadNotification.create(context, channel, "4.1.7", 0, failed = true)
        assertEquals("更新下载失败", notification.extras.getString(Notification.EXTRA_TITLE))
        assertEquals("点击返回应用重试", notification.extras.getString(Notification.EXTRA_TEXT))
        assertNotNull(notification.contentIntent)
        assertTrue(notification.actions.isNullOrEmpty())
        assertOrdinaryResult(notification)
        if (LiveUpdatePlatform.isSupported()) assertEquals(false, LiveUpdatePlatform.isEligible(notification))
    }

    private fun assertOrdinaryResult(notification: Notification) {
        assertEquals(0, notification.flags and Notification.FLAG_ONGOING_EVENT)
        assertTrue(notification.flags and Notification.FLAG_AUTO_CANCEL != 0)
        assertEquals(0, notification.extras.getInt(Notification.EXTRA_PROGRESS_MAX))
        assertNull(notification.extras.getString(Notification.EXTRA_TEMPLATE))
    }
}
