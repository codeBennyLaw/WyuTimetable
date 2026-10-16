package cn.wyu.timetable.update

import android.app.Dialog
import android.content.Intent
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.MainActivity
import cn.wyu.timetable.ui.BottomPillBar
import cn.wyu.timetable.ui.GlassDialog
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
            UpdateDownloads.cancel(context)
            UpdateDownloads.dismiss(context)
        }
        activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
        main { show(BottomPillBar.Tab.SETTINGS) }
    }

    @After fun tearDown() {
        main {
            dialog()?.dismiss()
            UpdateDownloads.cancel(context)
            UpdateDownloads.dismiss(context)
            saved.forEach { (key, value) -> AppCore.prefs.putString(key, value) }
            activity.finish()
        }
    }

    @Test fun noUpdateChoiceShowsCurrentVersionWithoutStartingDownload() {
        clickCheck()
        main { assertNotNull(text(dialog()!!.window!!.decorView, "模拟有更新")) }
        clickDialog("模拟无更新")
        await { dialog()?.window?.decorView?.let { text(it, "当前已是最新版本") } != null }
        main { assertEquals(UpdateDownloads.Stage.IDLE, UpdateDownloads.state.stage) }
    }

    @Test fun downloadingClosesPromptSurvivesPageAndBackgroundAndCanBeCancelled() {
        available()
        clickDialog("下载更新")
        await { UpdateDownloads.state.progress > 0 }
        main {
            assertNull("进度不再使用模态窗口", dialog())
            assertEquals(UpdateDownloads.Stage.DOWNLOADING, UpdateDownloads.state.stage)
            show(BottomPillBar.Tab.TIMETABLE)
            assertNotNull(text(activity.window.decorView, "更新下载 ${UpdateDownloads.state.progress}%"))
            activity.moveTaskToBack(true)
        }
        val previous = UpdateDownloads.state.progress
        Thread.sleep(600L)
        main { assertTrue(UpdateDownloads.state.progress > previous) }
        context.startActivity(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
        main { UpdateDownloads.cancel(context) }
        Thread.sleep(350L)
        main { assertEquals(UpdateDownloads.Stage.IDLE, UpdateDownloads.state.stage) }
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

    @Test fun immediateRetryAndActivityRecreationKeepTheNewDownload() {
        available()
        clickDialog("下载更新")
        await { UpdateDownloads.state.progress > 0 }
        val selected = UpdateDownloads.state.update!!
        main {
            UpdateDownloads.cancel(context)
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
            assertNotNull(text(activity.window.decorView, "更新下载 ${UpdateDownloads.state.progress}%"))
        }
    }

    private fun available() {
        clickCheck()
        clickDialog("模拟有更新")
        await { dialog()?.window?.decorView?.let { text(it, "发现新版本") } != null }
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
