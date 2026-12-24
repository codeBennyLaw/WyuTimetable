package cn.wyu.timetable.update

import android.app.Dialog
import android.content.Intent
import android.view.View
import android.view.ViewGroup
import android.view.MotionEvent
import android.view.InputDevice
import android.widget.TextView
import android.widget.FrameLayout
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.MainActivity
import cn.wyu.timetable.ui.BottomPillBar
import cn.wyu.timetable.ui.dialog.GlassDialog
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.lang.ref.WeakReference

/** 覆盖实际按钮、窗口关闭、服务生命周期和跨页进度恢复。 */
@RunWith(AndroidJUnit4::class)
class UpdateFlowTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private lateinit var activity: MainActivity
    private val saved = mutableMapOf<String, String>()

    @Before fun setUp() {
        main {
            listOf("examCheckedDate", "scheduleCheckedDate").forEach {
                saved[it] = AppCore.prefs.getString(it)
                AppCore.prefs.putString(it, java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).toString())
            }
            UpdateDownloads.cancel()
            UpdateDownloads.dismiss(context)
        }
        activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
        main { show(BottomPillBar.Tab.SETTINGS) }
    }

    @After fun tearDown() {
        main {
            dialog()?.dismiss()
            UpdateDownloads.cancel()
            UpdateDownloads.dismiss(context)
            saved.forEach { (key, value) -> AppCore.prefs.putString(key, value) }
            activity.finish()
        }
    }

    @Test fun noUpdateChoiceShowsCurrentVersionWithoutStartingDownload() {
        clickCheck()
        main { assertNotNull(text(dialog()!!.window!!.decorView, "模拟有更新")) }
        clickDialog("模拟无更新")
        await { text(activity.window.decorView, "已是最新版")?.isShown == true }
        main {
            assertNull("最新版本只显示短提示，不增加模态弹窗", dialog())
            assertEquals(UpdateDownloads.Stage.IDLE, UpdateDownloads.state.stage)
        }
    }

    @Test fun checkingDuringDownloadShowsProgressAndKeepsTheOriginalTask() {
        available()
        clickDialog("下载更新")
        await { UpdateDownloads.state.progress > 0 }
        val selected = UpdateDownloads.state.update!!
        val task = field(UpdateDownloads, "generation")
        val before = UpdateDownloads.state.progress
        assertDownloadingFeedback(selected) { clickCheck() }
        await { UpdateDownloads.state.progress > before }
        main {
            assertEquals(task, field(UpdateDownloads, "generation"))
            assertEquals(selected, UpdateDownloads.state.update)
            assertEquals(UpdateDownloads.Stage.DOWNLOADING, UpdateDownloads.state.stage)
            UpdateDownloads.cancel()
        }
        available() // 取消后不能被旧的“正在下载”状态拦住。
        main { assertNotNull(text(dialog()!!.window!!.decorView, "下载更新")) }
    }

    @Test fun checkResultArrivingAfterDownloadStartsShowsTheActualRunningVersion() {
        clickCheck()
        val selected = ReleaseUpdates.Update("9.9.8", "已有下载", 0L, 0L, "", null)
        main { UpdateDownloads.start(context, selected) }
        // 检查结果先于首个进度回调返回时，也必须识别已经建立的下载任务。
        val task = field(UpdateDownloads, "generation")
        assertDownloadingFeedback(selected) { clickDialog("模拟有更新") }
        main {
            assertEquals(task, field(UpdateDownloads, "generation"))
            assertEquals(selected, UpdateDownloads.state.update)
        }
    }

    @Test fun cancellingBeforeServiceStartsAllowsAnImmediateRetry() {
        val cancelled = ReleaseUpdates.Update("9.9.8", "已取消", 0L, 0L, "", null)
        val retry = cancelled.copy(version = "9.9.9")
        main {
            UpdateDownloads.start(context, cancelled)
            UpdateDownloads.cancel()
            assertEquals(UpdateDownloads.Stage.IDLE, UpdateDownloads.state.stage)
            UpdateDownloads.start(context, retry)
        }
        val manager = context.getSystemService(android.app.NotificationManager::class.java)
        await { UpdateDownloads.state.progress > 0 }
        val notification = manager.activeNotifications.single { it.id == UpdateDownloadService.NOTIFICATION_ID }.notification
        assertTrue(notification.extras.getCharSequence(android.app.Notification.EXTRA_TEXT).toString().contains(retry.version))
        main { assertEquals(retry, UpdateDownloads.state.update) }
    }

    @Test fun confirmingAnOldPromptAfterDownloadStartsDoesNotInvokeDownloadAgain() {
        val selected = ReleaseUpdates.Update("9.9.8", "正在下载的版本", 0L, 0L, "", null)
        val detected = selected.copy(version = "9.9.9", notes = "后来发现的版本")
        var starts = 0
        main {
            cn.wyu.timetable.ui.updates.UpdatePrompt.show(activity, detected) { starts++ }
            UpdateDownloads.start(context, selected)
        }
        // 在服务首个进度回调前就确认旧弹窗，也应按已经建立的下载任务处理。
        val task = field(UpdateDownloads, "generation")
        assertDownloadingFeedback(selected) { clickDialog("下载更新") }
        main {
            assertEquals(0, starts)
            assertEquals(task, field(UpdateDownloads, "generation"))
            assertEquals(selected, UpdateDownloads.state.update)
        }
    }

    private fun assertDownloadingFeedback(update: ReleaseUpdates.Update, trigger: () -> Unit) {
        trigger()
        await(5_000L) { text(activity.window.decorView, "下载中")?.isShown == true }
        main {
            assertNull("下载中只显示短提示，不增加模态弹窗", dialog())
            assertEquals(UpdateDownloads.Stage.DOWNLOADING, UpdateDownloads.state.stage)
            assertEquals(update, UpdateDownloads.state.update)
        }
        val notice = (field(activity, "downloadingFeedback\$delegate") as Lazy<*>).value as cn.wyu.timetable.ui.feedback.RefreshFeedback
        main { assertEquals("正在下载", notice.contentDescription) }
        captureOverlay("411-downloading-short-feedback")
        await(4_000L) { !notice.isShown }
        main { assertEquals("短提示消失后下载继续", UpdateDownloads.Stage.DOWNLOADING, UpdateDownloads.state.stage) }
    }

    @Test fun downloadingClosesPromptSurvivesPageAndBackgroundAndCanBeCancelled() {
        main {
            listOf("liveNotifEnabled", "liveEndNotifEnabled", "liveExamNotifEnabled").forEach {
                saved[it] = AppCore.prefs.getString(it)
                AppCore.prefs.putBool(it, false)
            }
        }
        available()
        clickDialog("下载更新")
        await { UpdateDownloads.state.progress > 0 }
        val manager = context.getSystemService(android.app.NotificationManager::class.java)
        fun posted() = manager.activeNotifications.firstOrNull { it.id == UpdateDownloadService.NOTIFICATION_ID }?.notification
        await { (posted()?.extras?.getInt(android.app.Notification.EXTRA_PROGRESS) ?: 0) > 0 }
        val initialProgress = posted()!!.extras.getInt(android.app.Notification.EXTRA_PROGRESS)
        if (cn.wyu.timetable.reminder.LiveUpdatePlatform.isSupported()) {
            assertEquals(true, cn.wyu.timetable.reminder.LiveUpdatePlatform.isEligible(posted()!!))
            assertEquals("android.app.Notification\$ProgressStyle", posted()!!.extras.getString(android.app.Notification.EXTRA_TEMPLATE))
        }
        main {
            assertNull("进度不再使用模态窗口", dialog())
            assertEquals(UpdateDownloads.Stage.DOWNLOADING, UpdateDownloads.state.stage)
            val overlay = field(activity, "updateProgress") as FrameLayout
            val surface = field(overlay, "surface") as com.qmdeve.liquidglass.widget.LiquidGlassView
            assertEquals(overlay.width, surface.width)
            assertEquals(overlay.height, surface.height)
            assertTrue(overlay.height in cn.wyu.timetable.ui.Glass.dp(context, 48)..cn.wyu.timetable.ui.Glass.dp(context, 80))
            assertSame(field(activity, "scene"), field(surface, "customSource"))
            assertNull(surface.background)
            val renderer = field(surface, "glass")!!
            assertNotNull(field(renderer, "impl"))
            val config = field(renderer, "config") as com.qmdeve.liquidglass.Config
            assertEquals(-cn.wyu.timetable.ui.Glass.dp(context, 60).toFloat(), config.REFRACTION_OFFSET, 0f)
            assertEquals(cn.wyu.timetable.ui.Glass.dp(context, 14).toFloat(), config.REFRACTION_HEIGHT, 0f)
            assertEquals(1.6f, config.BLUR_RADIUS, 0f)
            assertEquals(0.44f, config.DISPERSION, 0f)
            assertTrue(config.SURFACE_ALPHA >= 0.78f)
            show(BottomPillBar.Tab.TIMETABLE)
            assertNotNull(text(activity.window.decorView, "下载 ${UpdateDownloads.state.progress}%"))
            activity.moveTaskToBack(true)
        }
        val previous = UpdateDownloads.state.progress
        Thread.sleep(600L)
        main { assertTrue(UpdateDownloads.state.progress > previous) }
        await { (posted()?.extras?.getInt(android.app.Notification.EXTRA_PROGRESS) ?: 0) > initialProgress }
        context.startActivity(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
        main { UpdateDownloads.cancel() }
        Thread.sleep(350L)
        main { assertEquals(UpdateDownloads.Stage.IDLE, UpdateDownloads.state.stage) }
        await { posted() == null }
    }

    @Test fun repeatedStartReusesDownloadAndFinishesWithoutSavingApk() {
        val directory = java.io.File(context.cacheDir, "updates")
        val before = directory.list()?.toSet().orEmpty()
        available()
        clickDialog("下载更新")
        await { UpdateDownloads.state.progress > 0 }
        val selected = UpdateDownloads.state.update!!
        main {
            val previous = UpdateDownloads.state.progress
            UpdateDownloads.start(context, selected)
            assertEquals(previous, UpdateDownloads.state.progress)
        }
        await(9_000L) { UpdateDownloads.state.stage == UpdateDownloads.Stage.COMPLETE }
        main {
            assertEquals(100, UpdateDownloads.state.progress)
            assertNull(UpdateDownloads.state.file)
            assertNotNull(text(activity.window.decorView, "下载完成"))
        }
        assertEquals(before, directory.list()?.toSet().orEmpty())
    }

    @Test fun completedBackgroundDownloadRetainsTheSameNotificationAfterServiceStops() {
        available()
        clickDialog("下载更新")
        val notifications = context.getSystemService(android.app.NotificationManager::class.java)
        val services = context.getSystemService(android.app.ActivityManager::class.java)
        fun posted() = notifications.activeNotifications.firstOrNull { it.id == UpdateDownloadService.NOTIFICATION_ID }
        await { posted()?.notification?.extras?.getString(android.app.Notification.EXTRA_TITLE) == "正在下载更新" }
        val before = requireNotNull(posted())
        main { activity.moveTaskToBack(true) }
        @Suppress("DEPRECATION")
        fun serviceStopped() = services.getRunningServices(100).none {
            it.service.className == UpdateDownloadService::class.java.name
        }
        await(9_000L) {
            posted()?.notification?.extras?.getString(android.app.Notification.EXTRA_TITLE) == "更新已下载" &&
                serviceStopped()
        }
        val ready = requireNotNull(posted())
        assertEquals(before.key, ready.key)
        assertEquals(before.notification.channelId, ready.notification.channelId)
        assertEquals("点击返回应用", ready.notification.extras.getString(android.app.Notification.EXTRA_TEXT))
        assertTrue(ready.notification.actions.isNullOrEmpty())
        assertNotNull(ready.notification.contentIntent)
        if (cn.wyu.timetable.reminder.LiveUpdatePlatform.isSupported()) {
            assertEquals(true, cn.wyu.timetable.reminder.LiveUpdatePlatform.isEligible(ready.notification))
            assertEquals("已完成", android.app.Notification::class.java.getMethod("getShortCriticalText").invoke(ready.notification))
        }
        main { UpdateDownloads.dismiss(context) }
        await { posted() == null }
    }

    @Test fun notificationInstallActionRetriesThePendingApkFromTheBackground() {
        val update = ReleaseUpdates.Update("9.9.9", "测试更新", 0L, 0L, "", null)
        val directory = java.io.File(context.cacheDir, "updates").apply { mkdirs() }
        val apk = java.io.File.createTempFile("install-action-", ".apk", directory)
        java.io.File(context.applicationInfo.sourceDir).copyTo(apk, overwrite = true)
        val allowed = context.packageManager.canRequestPackageInstalls()
        val target = if (allowed) Intent.ACTION_INSTALL_PACKAGE else android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES
        val filter = android.content.IntentFilter(target).apply {
            addDataScheme(if (allowed) "content" else "package")
            if (allowed) addDataType("application/vnd.android.package-archive")
        }
        val monitor = instrumentation.addMonitor(filter,
            android.app.Instrumentation.ActivityResult(android.app.Activity.RESULT_CANCELED, null), true)
        try {
            main {
                publish(UpdateDownloads.State(UpdateDownloads.Stage.READY, update, 100, apk))
                assertTrue(activity.moveTaskToBack(true))
            }
            val result = UpdateDownloadNotification.create(context, "app_updates", update.version, 100,
                finished = true, installable = true)
            result.actions.single().actionIntent.send()
            await { monitor.hits == 1 }
        } finally {
            instrumentation.removeMonitor(monitor)
            apk.delete()
        }
    }

    @Test fun overlayDragMovesGlassAndControlsTogetherWithoutCancellingTheDownload() {
        available()
        clickDialog("下载更新")
        await { UpdateDownloads.state.progress > 0 }
        lateinit var overlay: FrameLayout
        lateinit var surface: View
        lateinit var body: View
        lateinit var row: View
        lateinit var close: View
        lateinit var config: com.qmdeve.liquidglass.Config
        val density = context.resources.displayMetrics.density
        var initialProgress = 0
        main {
            overlay = field(activity, "updateProgress") as FrameLayout
            surface = field(overlay, "surface") as View
            body = field(overlay, "body") as View
            row = field(overlay, "row") as View
            close = field(overlay, "close") as View
            config = field(field(surface, "glass")!!, "config") as com.qmdeve.liquidglass.Config
            initialProgress = UpdateDownloads.state.progress
            assertFalse(overlay.clipChildren)
            assertFalse(overlay.clipToOutline)
        }
        val at = IntArray(2)
        var x = 0f
        var y = 0f
        main {
            overlay.getLocationOnScreen(at)
            x = at[0] + overlay.width * 0.25f
            y = at[1] + overlay.height * 0.5f
        }
        var down = android.os.SystemClock.uptimeMillis()
        pointer(down, MotionEvent.ACTION_DOWN, x, y)
        pointer(down, MotionEvent.ACTION_MOVE, x - 45f * density, y - 70f * density)
        Thread.sleep(320L)
        main {
            assertTrue(body.translationX < 0f)
            assertTrue("长拖时浮窗整体随手移出原位", body.translationY < -8f * density)
            assertTrue(kotlin.math.hypot(body.translationX, body.translationY) <= 12f * density)
            assertSame("文字与玻璃作为同一整体运动", body, row.parent)
            assertSame(body, surface.parent)
            assertEquals(0f, surface.translationX, 0f); assertEquals(0f, row.translationX, 0f)
            assertEquals(1f, surface.scaleX, 0f); assertEquals(1f, row.scaleX, 0f)
            assertEquals(0f, overlay.translationY, 0.1f)
            assertEquals(0f, surface.rotationX, 0f)
            assertEquals(0f, surface.rotationY, 0f)
            val values = FloatArray(9)
            body.matrix.getValues(values)
            listOf(android.graphics.Matrix.MSKEW_X, android.graphics.Matrix.MSKEW_Y,
                android.graphics.Matrix.MPERSP_0, android.graphics.Matrix.MPERSP_1).forEach {
                assertEquals(0f, values[it], 0.0001f)
            }
            assertTrue(config.REFRACTION_OFFSET < -60f * density)
            assertEquals(1.6f, config.BLUR_RADIUS, 0f)
            assertEquals(UpdateDownloads.Stage.DOWNLOADING, UpdateDownloads.state.stage)
            assertTrue(UpdateDownloads.state.progress > initialProgress)
        }
        pointer(down, MotionEvent.ACTION_UP, x - 45f * density, y - 70f * density)
        Thread.sleep(1_000L)
        main {
            assertEquals(0f, body.translationX, 0.25f)
            assertEquals(0f, body.translationY, 0.25f)
            assertEquals(1f, body.scaleX, 0.002f)
            assertEquals(-cn.wyu.timetable.ui.Glass.dp(context, 60).toFloat(), config.REFRACTION_OFFSET, 0f)
            assertEquals(0.44f, config.DISPERSION, 0f)
            close.getLocationOnScreen(at)
            x = at[0] + close.width / 2f
            y = at[1] + close.height / 2f
        }
        down = android.os.SystemClock.uptimeMillis()
        pointer(down, MotionEvent.ACTION_DOWN, x, y)
        pointer(down, MotionEvent.ACTION_MOVE, x - 35f * density, y - 45f * density)
        Thread.sleep(200L)
        pointer(down, MotionEvent.ACTION_UP, x - 35f * density, y - 45f * density)
        main { assertEquals("从关闭按钮开始拖动也不能触发取消", UpdateDownloads.Stage.DOWNLOADING, UpdateDownloads.state.stage) }
        Thread.sleep(900L)
        down = android.os.SystemClock.uptimeMillis()
        pointer(down, MotionEvent.ACTION_DOWN, x, y)
        pointer(down, MotionEvent.ACTION_UP, x, y)
        await { UpdateDownloads.state.stage == UpdateDownloads.Stage.IDLE }
        await { overlay.visibility == View.GONE }
        main {
            assertEquals(View.GONE, overlay.visibility)
            assertEquals(0f, surface.translationY, 0f)
        }
    }

    @Test fun overlayEdgesRemainVisibleWhenHeldAndDraggedInEveryDirection() {
        lateinit var overlay: FrameLayout
        lateinit var row: View
        main {
            overlay = field(activity, "updateProgress") as FrameLayout
            row = field(overlay, "row") as View
            publish(UpdateDownloads.State(UpdateDownloads.Stage.FAILED))
            row.setBackgroundColor(android.graphics.Color.MAGENTA)
        }
        Thread.sleep(400L)
        val density = context.resources.displayMetrics.density
        listOf(-120f to 0f, 120f to 0f, 0f to -120f, 0f to 120f).forEach { (dx, dy) ->
            val at = IntArray(2)
            var x = 0f
            var y = 0f
            main {
                overlay.getLocationOnScreen(at)
                x = at[0] + overlay.width / 2f
                y = at[1] + overlay.height / 2f
            }
            val down = android.os.SystemClock.uptimeMillis()
            pointer(down, MotionEvent.ACTION_DOWN, x, y)
            Thread.sleep(android.view.ViewConfiguration.getLongPressTimeout() + 80L)
            pointer(down, MotionEvent.ACTION_MOVE, x + dx * density, y + dy * density)
            Thread.sleep(300L)
            val sample = FloatArray(2)
            main {
                // 在浮窗原来的布局范围外取样，原先外层裁切会使这里只剩页面背景。
                val outside = 6f * density
                sample[0] = if (dx < 0f) -outside else if (dx > 0f) row.width + outside else row.width / 2f
                sample[1] = if (dy < 0f) -outside else if (dy > 0f) row.height + outside else row.height / 2f
            }
            val screenshot = instrumentation.uiAutomation.takeScreenshot()!!
            val color = screenshot.getPixel((at[0] + row.left + sample[0]).toInt(),
                (at[1] + row.top + sample[1]).toInt())
            screenshot.recycle()
            assertTrue("浮窗向 ($dx, $dy) 拖动后边缘被裁切：${Integer.toHexString(color)}，位置 ${sample.toList()} + ${at.toList()}，位移 ${row.translationX},${row.translationY}",
                android.graphics.Color.red(color) > 190 && android.graphics.Color.blue(color) > 190 &&
                    android.graphics.Color.green(color) < 150)
            pointer(down, MotionEvent.ACTION_UP, x + dx * density, y + dy * density)
            Thread.sleep(900L)
        }
    }

    @Test fun overlayPressEdgesStayVisibleWhileTheNoticeIsFading() {
        lateinit var overlay: FrameLayout
        lateinit var row: View
        main {
            overlay = field(activity, "updateProgress") as FrameLayout
            row = field(overlay, "row") as View
            publish(UpdateDownloads.State(UpdateDownloads.Stage.FAILED))
            row.setBackgroundColor(android.graphics.Color.MAGENTA)
        }
        Thread.sleep(450L)
        val at = IntArray(2)
        var x = 0f; var y = 0f
        main { overlay.getLocationOnScreen(at); x = at[0] + overlay.width / 2f; y = at[1] + overlay.height / 2f }
        val down = android.os.SystemClock.uptimeMillis()
        pointer(down, MotionEvent.ACTION_DOWN, x, y)
        Thread.sleep(450L)
        try {
            for (opacity in listOf(1f, .55f)) {
                main { overlay.alpha = opacity }
                instrumentation.waitForIdleSync(); Thread.sleep(100L)
                val screenshot = instrumentation.uiAutomation.takeScreenshot()!!
                try {
                    java.io.File(activity.getExternalFilesDir(null), "download-pressed-edge-$opacity.png").outputStream().use {
                        screenshot.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
                    }
                    for (edge in listOf(at[0] - cn.wyu.timetable.ui.Glass.dp(context, 1),
                        at[0] + overlay.width + cn.wyu.timetable.ui.Glass.dp(context, 1))) {
                        val color = screenshot.getPixel(edge, y.toInt())
                        val red = android.graphics.Color.red(color)
                        val green = android.graphics.Color.green(color)
                        val blue = android.graphics.Color.blue(color)
                        assertTrue("透明度 $opacity 时按压放大的左右边缘应超出静止边界，实际 ${Integer.toHexString(color)}",
                            red > green + 100 && blue > green + 100)
                    }
                } finally { screenshot.recycle() }
            }
            main { row.background = null }
            captureOverlay("download-glass-fading-held")
        } finally { pointer(down, MotionEvent.ACTION_CANCEL, x, y); main { overlay.alpha = 1f; row.background = null } }
    }

    @Test fun overlayRetryAndInstallClicksRemainAvailableAfterDraggedAndInterruptedExit() {
        available()
        clickDialog("下载更新")
        await { UpdateDownloads.state.progress > 0 }
        lateinit var overlay: FrameLayout
        lateinit var action: View
        val selected = UpdateDownloads.state.update!!
        main {
            overlay = field(activity, "updateProgress") as FrameLayout
            action = field(overlay, "action") as View
            // 使用实际状态分发驱动浮窗，避免依赖网络错误或启动系统安装器。
            publish(UpdateDownloads.State(UpdateDownloads.Stage.FAILED, selected))
        }
        Thread.sleep(250L)
        val at = IntArray(2)
        var x = 0f
        var y = 0f
        main {
            action.getLocationOnScreen(at)
            x = at[0] + action.width / 2f
            y = at[1] + action.height / 2f
        }
        val down = android.os.SystemClock.uptimeMillis()
        pointer(down, MotionEvent.ACTION_DOWN, x, y)
        pointer(down, MotionEvent.ACTION_MOVE, x - 90f, y - 120f)
        pointer(down, MotionEvent.ACTION_UP, x - 90f, y - 120f)
        main { assertEquals(UpdateDownloads.Stage.FAILED, UpdateDownloads.state.stage) }
        Thread.sleep(1_000L)
        val tap = android.os.SystemClock.uptimeMillis()
        pointer(tap, MotionEvent.ACTION_DOWN, x, y)
        pointer(tap, MotionEvent.ACTION_UP, x, y)
        main {
            assertEquals(UpdateDownloads.Stage.DOWNLOADING, UpdateDownloads.state.stage)
            // 关闭动画尚未结束时开始新任务，旧动画不能再把新浮窗隐藏。
            UpdateDownloads.cancel()
            UpdateDownloads.start(context, selected)
        }
        Thread.sleep(400L)
        main {
            assertTrue(overlay.isShown)
            assertEquals(1f, overlay.alpha, 0.01f)
            publish(UpdateDownloads.State(UpdateDownloads.Stage.READY, selected, 100,
                java.io.File(context.cacheDir, "missing-test-update.apk")))
        }
        Thread.sleep(200L)
        main {
            action.getLocationOnScreen(at)
            x = at[0] + action.width / 2f
            y = at[1] + action.height / 2f
        }
        val install = android.os.SystemClock.uptimeMillis()
        pointer(install, MotionEvent.ACTION_DOWN, x, y)
        pointer(install, MotionEvent.ACTION_UP, x, y)
        main {
            assertEquals("安装按钮仍执行文件检查", UpdateDownloads.Stage.IDLE, UpdateDownloads.state.stage)
            context.stopService(Intent(context, UpdateDownloadService::class.java))
        }
    }

    @Test fun immediateRetryAndActivityRecreationKeepTheNewDownload() {
        available()
        clickDialog("下载更新")
        await { UpdateDownloads.state.progress > 0 }
        val selected = UpdateDownloads.state.update!!
        main {
            UpdateDownloads.cancel()
            UpdateDownloads.start(context, selected)
        }
        await { UpdateDownloads.state.progress > 0 }
        val old = activity
        main { activity.recreate() }
        await {
            val resumed = androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry.getInstance()
                .getActivitiesInStage(androidx.test.runner.lifecycle.Stage.RESUMED)
                .filterIsInstance<MainActivity>().firstOrNull { it !== old }
            if (resumed != null) activity = resumed
            resumed != null
        }
        main {
            assertEquals(UpdateDownloads.Stage.DOWNLOADING, UpdateDownloads.state.stage)
            assertNotNull(text(activity.window.decorView, "下载 ${UpdateDownloads.state.progress}%"))
        }
    }

    @Test fun tabSwitchKeepsPagesAndGlassAttachedAndPausesHiddenAgenda() {
        main { show(BottomPillBar.Tab.AGENDA) }
        Thread.sleep(350L)
        main {
            val agenda = field(activity, "agendaPage") as cn.wyu.timetable.ui.agenda.AgendaPage
            val host = agenda.parent
            val button = field(agenda, "addButton") as com.qmdeve.liquidglass.widget.LiquidGlassView
            val renderer = field(button, "glass")
            assertNotNull(renderer)
            assertTrue(button.isHardwareAccelerated)
            val effect = field(renderer!!, "impl")!!
            val config = field(renderer, "config") as com.qmdeve.liquidglass.Config
            val refraction = config.REFRACTION_OFFSET
            val dispersion = config.DISPERSION
            val blur = config.BLUR_RADIUS
            assertTrue(config.REFRACTION_HEIGHT > 0f)
            assertTrue(dispersion > 0f)
            assertNotNull(field(effect, "liquidShader"))
            show(BottomPillBar.Tab.SETTINGS)
            assertTrue(agenda.isAttachedToWindow)
            assertFalse(agenda.isShown)
            assertEquals(false, field(agenda, "running"))
            show(BottomPillBar.Tab.TIMETABLE)
            show(BottomPillBar.Tab.AGENDA)
            assertSame(host, agenda.parent)
            assertSame(renderer, field(button, "glass"))
            assertEquals(refraction, config.REFRACTION_OFFSET, 0f)
            assertEquals(dispersion, config.DISPERSION, 0f)
            assertEquals(blur, config.BLUR_RADIUS, 0f)
            assertTrue(agenda.isShown)
            assertEquals(true, field(agenda, "running"))
        }
    }

    @Test fun dockDropletKeepsStrongRefractionAfterDragAndThemeChange() {
        Thread.sleep(350L)
        main {
            val dock = field(activity, "pill") as BottomPillBar
            val config = field(field(dock.capsule, "glass")!!, "config") as com.qmdeve.liquidglass.Config
            val staticOffset = -cn.wyu.timetable.ui.Glass.dp(context, 60).toFloat()
            val rim = cn.wyu.timetable.ui.Glass.dp(context, 14).toFloat()
            assertEquals(staticOffset, config.REFRACTION_OFFSET, 0f)
            assertEquals(rim, config.REFRACTION_HEIGHT, 0f)
            assertEquals(0f, config.BLUR_RADIUS, 0f)
            val down = android.os.SystemClock.uptimeMillis()
            val restX = field(dock, "capsuleX") as Float
            val x = restX + dock.capsule.width / 2f
            val y = dock.height / 2f
            val screen = IntArray(2).also(dock::getLocationOnScreen)
            fun gesture(action: Int, delay: Long, atX: Float) {
                val event = android.view.MotionEvent.obtain(down, down + delay, action, atX + screen[0], y + screen[1], 0)
                event.offsetLocation(-screen[0].toFloat(), -screen[1].toFloat())
                dock.dispatchTouchEvent(event)
                event.recycle()
            }
            gesture(android.view.MotionEvent.ACTION_DOWN, 0, x)
            gesture(android.view.MotionEvent.ACTION_MOVE, 160, x - cn.wyu.timetable.ui.Glass.dp(context, 48))
            assertEquals("当前输入帧内液滴已跟到手指位置",
                restX - cn.wyu.timetable.ui.Glass.dp(context, 48), field(dock, "capsuleX") as Float, 1f)
            assertTrue(config.REFRACTION_OFFSET <= staticOffset)
            gesture(android.view.MotionEvent.ACTION_UP, 260, x - cn.wyu.timetable.ui.Glass.dp(context, 48))
            assertEquals(staticOffset, config.REFRACTION_OFFSET, 0f)
            assertEquals(rim, config.REFRACTION_HEIGHT, 0f)
            dock.refreshMaterials()
            dock.retheme(1f, false, true)
            assertEquals(staticOffset, config.REFRACTION_OFFSET, 0f)
            assertEquals(0.84f, config.SURFACE_ALPHA, 0.0001f)
            assertEquals(0f, config.BLUR_RADIUS, 0f)
            dock.retheme(1f, true, cn.wyu.timetable.ui.Glass.isNight(context))
        }
    }

    @Test fun dockDropletCompressesAsItOvershootsTheNewTab() {
        val compressed = java.util.concurrent.CountDownLatch(1)
        lateinit var dock: BottomPillBar
        lateinit var observer: android.view.ViewTreeObserver.OnPreDrawListener
        var target = 0f
        var overshoot = 0f
        main {
            dock = field(activity, "pill") as BottomPillBar
            dock.selectIndex(1, animate = false)
            target = field(dock, "capsuleX") as Float
            dock.selectIndex(0, animate = false)
            observer = android.view.ViewTreeObserver.OnPreDrawListener {
                val pastTarget = (field(dock, "capsuleX") as Float) - target
                overshoot = maxOf(overshoot, pastTarget)
                if (pastTarget > 0f && dock.capsule.scaleX / dock.capsule.scaleY < .99f) {
                    compressed.countDown()
                }
                true
            }
            dock.viewTreeObserver.addOnPreDrawListener(observer)
            dock.selectIndex(1)
        }
        assertTrue("液滴越过标签落点后短暂压缩", compressed.await(2, java.util.concurrent.TimeUnit.SECONDS))
        await { (field(dock, "springX") as? androidx.dynamicanimation.animation.SpringAnimation)?.isRunning != true }
        main {
            dock.viewTreeObserver.removeOnPreDrawListener(observer)
            assertTrue("切换相邻标签时只轻微越过落点", overshoot <= cn.wyu.timetable.ui.Glass.dp(context, 6))
            assertEquals(target, field(dock, "capsuleX") as Float, 1f)
            assertEquals(1f, dock.capsule.scaleX / dock.capsule.scaleY, .002f)
        }
    }

    @Test fun dockFastHorizontalReleaseKeepsOvershootNearTheSelectedTab() {
        assertFastHorizontalRelease(field(activity, "pill") as BottomPillBar)
    }

    @Test fun moreDockFastHorizontalReleaseKeepsOvershootNearTheSelectedTab() {
        main { show(BottomPillBar.Tab.AGENDA) }
        val more = field(activity, "morePage")!!
        val dock = field(field(more, "dock")!!, "surface") as BottomPillBar
        await { dock.isShown && dock.width > 0 }
        assertFastHorizontalRelease(dock)
    }

    private fun assertFastHorizontalRelease(dock: BottomPillBar) {
        lateinit var observer: android.view.ViewTreeObserver.OnPreDrawListener
        var target = 0f
        var overshoot = 0f
        main {
            dock.selectIndex(1, animate = false)
            target = field(dock, "capsuleX") as Float
            dock.selectIndex(0, animate = false)
            val start = field(dock, "capsuleX") as Float
            val screen = IntArray(2).also(dock::getLocationOnScreen)
            val x = start + dock.capsule.width / 2f + screen[0]
            val y = dock.height / 2f + screen[1]
            val down = android.os.SystemClock.uptimeMillis()
            fun gesture(action: Int, time: Long, dx: Float) {
                val event = MotionEvent.obtain(down, down + time, action, x + dx, y, 0)
                event.offsetLocation(-screen[0].toFloat(), -screen[1].toFloat())
                dock.dispatchTouchEvent(event)
                event.recycle()
            }
            val dragDistance = target - start - cn.wyu.timetable.ui.Glass.dp(context, 4)
            gesture(MotionEvent.ACTION_DOWN, 0, 0f)
            gesture(MotionEvent.ACTION_MOVE, 16, dragDistance)
            assertEquals(start + dragDistance, field(dock, "capsuleX") as Float, 1f)
            observer = android.view.ViewTreeObserver.OnPreDrawListener {
                overshoot = maxOf(overshoot, (field(dock, "capsuleX") as Float) - target)
                true
            }
            dock.viewTreeObserver.addOnPreDrawListener(observer)
            gesture(MotionEvent.ACTION_UP, 17, dragDistance)
        }
        await { (field(dock, "springX") as? androidx.dynamicanimation.animation.SpringAnimation)?.isRunning != true }
        main {
            dock.viewTreeObserver.removeOnPreDrawListener(observer)
            assertEquals(target, field(dock, "capsuleX") as Float, 1f)
            assertTrue("快甩后的横向回摆超出 5dp", overshoot <= cn.wyu.timetable.ui.Glass.dp(context, 5))
        }
    }

    @Test fun repeatedGlassParameterChangesSampleOnceAndHiddenSurfaceDoesNotSample() {
        main {
            val scene = FrameLayout(activity)
            val source = FrameLayout(activity)
            val holder = FrameLayout(activity)
            val decor = activity.window.decorView as ViewGroup
            val size = cn.wyu.timetable.ui.Glass.dp(context, 72)
            decor.addView(scene, FrameLayout.LayoutParams(size, size))
            scene.addView(source, FrameLayout.LayoutParams(-1, -1))
            scene.addView(holder, FrameLayout.LayoutParams(-1, -1))
            val renderer = com.qmdeve.liquidglass.LiquidGlass(activity, com.qmdeve.liquidglass.Config())
            holder.addView(renderer, FrameLayout.LayoutParams(-1, -1))
            val spec = View.MeasureSpec.makeMeasureSpec(size, View.MeasureSpec.EXACTLY)
            scene.measure(spec, spec)
            scene.layout(0, 0, size, size)
            renderer.init(source)
            var captures = 0
            val impl = renderer.javaClass.getDeclaredField("impl").apply { isAccessible = true }
            (impl.get(renderer) as? com.qmdeve.liquidglass.impl.Impl)?.dispose()
            impl.set(renderer, object : com.qmdeve.liquidglass.impl.Impl {
                override fun onSizeChanged(w: Int, h: Int) = Unit
                override fun draw(canvas: android.graphics.Canvas) = Unit
                override fun onPreDraw() { captures++ }
            })
            try {
                repeat(30) { renderer.updateParameters() }
                assertEquals(0, captures)
                source.viewTreeObserver.dispatchOnPreDraw()
                assertEquals(1, captures)
                holder.visibility = View.GONE
                source.viewTreeObserver.dispatchOnPreDraw()
                assertEquals(1, captures)
            } finally {
                decor.removeView(scene)
            }
        }
    }

    @Test fun cachedCourseTextSurvivesRedrawAndUpdatesWithDataAndWidth() {
        main {
            val grid = cn.wyu.timetable.ui.timetable.TimetableGridView(activity)
            val courses = (1..7).flatMap { day -> (1..9 step 2).map { period ->
                cn.wyu.timetable.Course(day, period, period + 1, "课程$day-$period SoftwareEngineering",
                    "教师 Teacher", "北主楼101", sourceId = (day * 10 + period).toLong(),
                    conflictGroup = "conflict:$day:$period", conflictCount = 2, isRetake = day == 1)
            } }
            fun measure(width: Int) {
                grid.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
                grid.layout(0, 0, grid.measuredWidth, grid.measuredHeight)
            }
            grid.setCourses(courses)
            measure(1080)
            val image = android.graphics.Bitmap.createBitmap(grid.width, grid.height, android.graphics.Bitmap.Config.ARGB_8888)
            val canvas = android.graphics.Canvas(image)
            grid.draw(canvas)
            val before = image.copy(image.config!!, false)
            val hits = field(grid, "cardHits") as List<*>
            val layout = field(hits.first()!!, "text")!!
            repeat(12) {
                image.eraseColor(android.graphics.Color.TRANSPARENT)
                grid.draw(canvas)
                assertTrue("重复采样不应改变课程文字", image.sameAs(before))
            }
            assertSame(layout, field((field(grid, "cardHits") as List<*>).first()!!, "text"))
            measure(900)
            grid.draw(canvas)
            assertNotSame(layout, field((field(grid, "cardHits") as List<*>).first()!!, "text"))
            grid.setCourses(courses.map { it.copy(name = "新课程") })
            grid.draw(canvas)
            assertFalse(image.sameAs(before))
            image.recycle(); before.recycle()
        }
    }

    private fun field(instance: Any, name: String): Any? = instance.javaClass.getDeclaredField(name)
        .apply { isAccessible = true }.get(instance)

    private fun pointer(down: Long, action: Int, x: Float, y: Float) {
        MotionEvent.obtain(down, android.os.SystemClock.uptimeMillis(), action, x, y, 0).also {
            it.source = InputDevice.SOURCE_TOUCHSCREEN
            instrumentation.sendPointerSync(it)
            it.recycle()
        }
    }

    private fun publish(state: UpdateDownloads.State) {
        UpdateDownloads::class.java.getDeclaredMethod("publish", UpdateDownloads.State::class.java)
            .apply { isAccessible = true }.invoke(UpdateDownloads, state)
    }

    private fun available() {
        clickCheck()
        clickDialog("模拟有更新")
        await { dialog()?.window?.decorView?.let { text(it, "发现新版本") } != null }
        main {
            fun descendants(view: View): List<View> = listOf(view) + if (view is ViewGroup)
                (0 until view.childCount).flatMap { descendants(view.getChildAt(it)) } else emptyList()
            val body = descendants(dialog()!!.window!!.decorView).filterIsInstance<TextView>()
                .single { it.text.contains("更新内容") }.text as android.text.Spanned
            val spans = body.getSpans(0, body.length, Any::class.java).map { it.javaClass.simpleName }
            for (kind in listOf("Heading", "StrongEmphasis", "Code")) {
                assertTrue("检查更新按钮入口应渲染 $kind", spans.any { it.contains(kind) })
            }
            assertTrue(body.getSpans(0, body.length, android.text.style.ClickableSpan::class.java).isNotEmpty())
        }
    }

    private fun captureOverlay(name: String) {
        instrumentation.waitForIdleSync(); Thread.sleep(100L)
        val screenshot = instrumentation.uiAutomation.takeScreenshot()!!
        try {
            java.io.File(activity.getExternalFilesDir(null), "$name-${activity.resources.configuration.screenWidthDp}dp.png")
                .outputStream().use { screenshot.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        } finally { screenshot.recycle() }
    }

    private fun clickCheck() = main { text(activity.window.decorView, "检查更新")!!.performClick() }

    private fun clickDialog(label: String) {
        main { assertTrue(text(dialog()!!.window!!.decorView, label)!!.performClick()) }
        Thread.sleep(400L)
    }

    private fun show(tab: BottomPillBar.Tab) {
        MainActivity::class.java.getDeclaredMethod("show", BottomPillBar.Tab::class.java, java.time.LocalDate::class.java)
            .apply { isAccessible = true }.invoke(activity, tab, null)
    }

    private fun dialog(): Dialog? {
        @Suppress("UNCHECKED_CAST")
        val list = GlassDialog::class.java.getDeclaredField("openDialogs").apply { isAccessible = true }
            .get(null) as List<WeakReference<Dialog>>
        return list.lastOrNull { it.get()?.isShowing == true }?.get()
    }

    private fun text(view: View, value: String): TextView? {
        if (view is TextView && view.text.toString() == value) return view
        if (view is ViewGroup) for (i in 0 until view.childCount) text(view.getChildAt(i), value)?.let { return it }
        return null
    }

    private fun await(timeout: Long = 3_000L, condition: () -> Boolean) {
        val until = System.currentTimeMillis() + timeout
        while (System.currentTimeMillis() < until) {
            var success = false
            main { success = condition() }
            if (success) return
            Thread.sleep(50L)
        }
        fail("等待更新状态超时")
    }

    private fun main(block: () -> Unit) = instrumentation.runOnMainSync(block)
}
