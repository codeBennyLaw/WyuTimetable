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

    @Test fun finishedAndFailedDownloadsEndLiveProgressAndRemainDismissible() {
        for (failed in listOf(false, true)) {
            val notification = UpdateDownloadNotification.create(context, channel, "2.10.5", 100,
                finished = !failed, failed = failed)
            assertEquals(if (failed) "更新下载失败" else "更新已下载", notification.extras.getString(Notification.EXTRA_TITLE))
            assertEquals(if (failed) "点击返回应用重试" else "点击返回应用安装", notification.extras.getString(Notification.EXTRA_TEXT))
            assertEquals(0, notification.flags and Notification.FLAG_ONGOING_EVENT)
            assertTrue(notification.flags and Notification.FLAG_AUTO_CANCEL != 0)
            assertEquals(0, notification.extras.getInt(Notification.EXTRA_PROGRESS_MAX))
            assertNull(notification.extras.getString(Notification.EXTRA_TEMPLATE))
            assertNotNull(notification.contentIntent)
            if (LiveUpdatePlatform.isSupported()) {
                assertEquals(false, LiveUpdatePlatform.isEligible(notification))
                assertNull(Notification::class.java.getMethod("getShortCriticalText").invoke(notification))
                val request = runCatching { Notification::class.java.getMethod("isRequestPromotedOngoing") }.getOrNull()
                if (request != null) assertEquals(false, request.invoke(notification))
            }
        }
    }
}
