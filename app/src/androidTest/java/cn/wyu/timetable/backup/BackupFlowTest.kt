package cn.wyu.timetable.backup

import android.app.Activity
import android.app.Dialog
import android.app.Instrumentation
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.view.View
import android.view.ViewGroup
import android.view.InputDevice
import android.view.MotionEvent
import android.os.SystemClock
import android.widget.EditText
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.MainActivity
import cn.wyu.timetable.TimetableApplication
import cn.wyu.timetable.ui.BottomPillBar
import cn.wyu.timetable.ui.GlassDialog
import cn.wyu.timetable.ui.GlassSwitch
import cn.wyu.timetable.ui.SettingsPage
import android.widget.ScrollView
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.lang.ref.WeakReference
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

/** 通过系统文件契约返回 URI，覆盖真正的流读写、密码重试、导入预览和 Activity 重建。 */
@RunWith(AndroidJUnit4::class)
class BackupFlowTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val repository get() = BackupRepository(AppCore.db, AppCore.daySwaps)
    private lateinit var activity: MainActivity
    private lateinit var originalSettings: JSONObject
    private val markers = mutableMapOf<String, String>()
    private val monitors = mutableListOf<Instrumentation.ActivityMonitor>()
    private val files = mutableListOf<File>()

    @Before fun setUp() {
        main {
            originalSettings = repository.capture(setOf(BackupSection.SETTINGS))
            listOf("examCheckedDate", "scheduleCheckedDate").forEach {
                markers[it] = AppCore.prefs.getString(it)
                AppCore.prefs.putString(it, LocalDate.now(ZoneId.of("Asia/Shanghai")).toString())
            }
        }
        activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
        main {
            MainActivity::class.java.getDeclaredMethod("show", BottomPillBar.Tab::class.java, LocalDate::class.java)
                .apply { isAccessible = true }.invoke(activity, BottomPillBar.Tab.SETTINGS, null)
        }
        Thread.sleep(500L)
    }

    @After fun tearDown() {
        monitors.forEach(instrumentation::removeMonitor)
        main {
            dialog()?.dismiss()
            Stage.entries.flatMap { ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(it) }
                .filterIsInstance<MainActivity>().toSet().forEach(Activity::finish)
            repository.restore(originalSettings, setOf(BackupSection.SETTINGS))
            markers.forEach { (key, value) -> AppCore.prefs.putString(key, value) }
            TimetableApplication.applyTheme(AppCore.prefs.themeMode)
        }
        files.forEach(File::delete)
    }

    @Test fun exportDialogChecksSelectionAndPasswordThenWritesOnlySelectedSettings() {
        val expected = repository.capture(setOf(BackupSection.SETTINGS))
        val file = file()
        val picker = picker(Intent.ACTION_CREATE_DOCUMENT, file)
        main { text(activity.window.decorView, "导出数据")!!.performClick() }
        await { dialog()?.window?.decorView?.let { text(it, "导出") != null } == true }
        main {
            val root = dialog()!!.window!!.decorView
            BackupSection.entries.forEach { select(root, it.label, false) }
            text(root, "导出")!!.performClick()
            assertNotNull(text(root, "请至少选择一项数据"))
            select(root, BackupSection.ACCOUNT.label, true)
            text(root, "导出")!!.performClick()
            assertNotNull(text(root, "备份密码至少需要 8 位"))
            select(root, BackupSection.ACCOUNT.label, false)
            select(root, BackupSection.SETTINGS.label, true)
            text(root, "导出")!!.performClick()
        }
        await { file.length() > 0L }
        val exported = BackupCodec.decode(BackupCodec.envelope(file.readBytes()))
        assertEquals(setOf(BackupSection.SETTINGS), repository.available(exported))
        assertEquals(1, picker.hits)
        assertEquals(expected.getJSONObject("sections").toString(), exported.getJSONObject("sections").toString())
    }

    @Test fun openingExportKeepsThePageAndInitialFormAtTheirOriginalPositions() {
        val account = AppCore.account.get()
        try {
            instrumentation.setInTouchMode(true)
            for (withAccount in listOf(false, true)) {
                lateinit var page: SettingsPage
                var position = 0
                val sourcePosition = IntArray(2)
                var tapX = 0f
                var tapY = 0f
                main {
                    if (withAccount) AppCore.account.save("export-fixture", "", null, null)
                    else AppCore.db.writableDatabase.delete("account", null, null)
                    page = descendants(activity.window.decorView).filterIsInstance<SettingsPage>().single()
                    edits(page).first().requestFocus()
                    page.scrollTo(0, (page.getChildAt(0).height - page.height -
                        cn.wyu.timetable.ui.Glass.dp(activity, 48)).coerceAtLeast(0))
                }
                Thread.sleep(250)
                main {
                    position = page.scrollY
                    val source = text(activity.window.decorView, "导出数据")!!
                    source.getLocationOnScreen(sourcePosition)
                    tapX = sourcePosition[0] + source.width / 2f
                    tapY = sourcePosition[1] + source.height / 2f
                }
                val down = SystemClock.uptimeMillis()
                for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                    val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, tapX, tapY, 0).apply {
                        source = InputDevice.SOURCE_TOUCHSCREEN
                    }
                    try { assertTrue(instrumentation.uiAutomation.injectInputEvent(event, true)) }
                    finally { event.recycle() }
                }
                await { dialog()?.window?.decorView?.width?.let { it > 0 } == true }
                Thread.sleep(700)
                main {
                    assertEquals("打开导出不移动设置页 withAccount=$withAccount", position, page.scrollY)
                    val after = IntArray(2)
                    text(activity.window.decorView, "导出数据")!!.getLocationOnScreen(after)
                    assertArrayEquals("页面整体也不发生窗口平移", sourcePosition, after)
                    assertSame("设置页不再保留屏幕外登录框的焦点", page, page.findFocus())
                    val scroll = descendants(dialog()!!.window!!.decorView).filterIsInstance<ScrollView>().single()
                    assertEquals("导出初始显示第一项 withAccount=$withAccount focus=${dialog()!!.currentFocus}", 0, scroll.scrollY)
                    assertFalse("初始焦点不落在密码框", dialog()!!.currentFocus is EditText)
                    if (withAccount) {
                        val password = edits(dialog()!!.window!!.decorView).first()
                        assertTrue("用户仍能主动进入密码输入", password.requestFocus())
                        assertSame(password, dialog()!!.currentFocus)
                    }
                    dialog()!!.dismiss()
                }
                Thread.sleep(250)
                main { assertEquals("关闭导出也不移动设置页", position, page.scrollY) }
            }
        } finally {
            main {
                if (account == null) AppCore.db.writableDatabase.delete("account", null, null)
                else AppCore.account.save(account.username, account.displayName, account.passwordCipher, account.passwordIv)
            }
        }
    }

    @Test fun settingsImportPreviewsThenRecreatesWithTheImportedFontSize() {
        val payload = repository.capture(setOf(BackupSection.SETTINGS))
        payload.getJSONObject("sections").getJSONObject("settings").getJSONObject("preferences").put("appFontPercent", "125")
        val file = file().apply { writeBytes(BackupCodec.encode(payload)) }
        val picker = picker(Intent.ACTION_OPEN_DOCUMENT, file)
        main { text(activity.window.decorView, "导入数据")!!.performClick() }
        await { dialog()?.window?.decorView?.let { text(it, "所选类别会替换本地同类内容，未选类别保持不变。") } != null }
        main { text(dialog()!!.window!!.decorView, "导入")!!.performClick() }
        await(8_000L) { resumed()?.let { it !== activity && it.resources.configuration.fontScale == 1.25f } == true }
        main {
            assertEquals(125, AppCore.prefs.appFontPercent)
            assertNotNull(text(resumed()!!.window.decorView, "应用字号：125%"))
            assertNotNull(text(resumed()!!.window.decorView, "数据"))
        }
        assertEquals(1, picker.hits)
    }

    @Test fun encryptedImportAllowsPasswordRetryWithoutChangingDataBeforeConfirmation() {
        val payload = repository.capture(setOf(BackupSection.SETTINGS))
        payload.getJSONObject("sections").put("account", JSONObject().put("username", "backup-fixture")
            .put("displayName", "测试账号").put("password", "fixture-account-secret"))
        val file = file().apply { writeBytes(BackupCodec.encode(payload, "fixture-backup-secret")) }
        picker(Intent.ACTION_OPEN_DOCUMENT, file)
        val before = repository.capture(setOf(BackupSection.SETTINGS)).getJSONObject("sections").toString()
        val accountBefore = AppCore.account.get()?.username
        main { text(activity.window.decorView, "导入数据")!!.performClick() }
        await { dialog()?.window?.decorView?.let { text(it, "打开备份") } != null }
        main {
            val root = dialog()!!.window!!.decorView
            edits(root).single().setText("wrong-secret")
            text(root, "继续")!!.performClick()
        }
        await { dialog()?.window?.decorView?.let { text(it, "备份密码不正确，或文件已损坏") } != null }
        main {
            val root = dialog()!!.window!!.decorView
            edits(root).single().setText("fixture-backup-secret")
            text(root, "继续")!!.performClick()
        }
        await { dialog()?.window?.decorView?.let { text(it, "已保存账号，包含密码") } != null }
        assertEquals(before, repository.capture(setOf(BackupSection.SETTINGS)).getJSONObject("sections").toString())
        assertEquals(accountBefore, AppCore.account.get()?.username)
        main { text(dialog()!!.window!!.decorView, "取消")!!.performClick() }
    }

    private fun picker(action: String, file: File) = instrumentation.addMonitor(IntentFilter(action).apply {
        addDataType("*/*"); addCategory(Intent.CATEGORY_OPENABLE)
    },
        Instrumentation.ActivityResult(Activity.RESULT_OK, Intent().setData(Uri.fromFile(file))), true).also(monitors::add)
    private fun file() = File(context.cacheDir, "backup-ui-${UUID.randomUUID()}.wyubak").also(files::add)
    private fun select(root: View, label: String, checked: Boolean) {
        val toggle = switches(root).single { (field(it, "labelView") as TextView).text.toString() == label }
        if (toggle.isChecked != checked) (field(toggle, "input") as View).performClick()
        assertEquals(checked, toggle.isChecked)
    }
    private fun switches(view: View): List<GlassSwitch> = when (view) {
        is GlassSwitch -> listOf(view)
        is ViewGroup -> (0 until view.childCount).flatMap { switches(view.getChildAt(it)) }
        else -> emptyList()
    }
    private fun edits(view: View): List<EditText> = when (view) {
        is EditText -> listOf(view)
        is ViewGroup -> (0 until view.childCount).flatMap { edits(view.getChildAt(it)) }
        else -> emptyList()
    }
    private fun text(view: View, value: String): TextView? {
        if (view is TextView && view.text.toString() == value) return view
        if (view is ViewGroup) for (i in 0 until view.childCount) text(view.getChildAt(i), value)?.let { return it }
        return null
    }
    private fun descendants(view: View): List<View> = listOf(view) + if (view is ViewGroup)
        (0 until view.childCount).flatMap { descendants(view.getChildAt(it)) } else emptyList()
    private fun dialog(): Dialog? {
        @Suppress("UNCHECKED_CAST")
        val dialogs = GlassDialog::class.java.getDeclaredField("openDialogs").apply { isAccessible = true }
            .get(null) as List<WeakReference<Dialog>>
        return dialogs.lastOrNull { it.get()?.isShowing == true }?.get()
    }
    private fun resumed() = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
        .filterIsInstance<MainActivity>().firstOrNull()
    private fun field(instance: Any, name: String) = instance.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(instance)
    private fun await(timeout: Long = 5_000L, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + timeout
        while (System.currentTimeMillis() < end) {
            var ready = false
            main { ready = condition() }
            if (ready) return
            Thread.sleep(60L)
        }
        fail("等待备份操作完成超时")
    }
    private fun main(block: () -> Unit) = instrumentation.runOnMainSync(block)
}
