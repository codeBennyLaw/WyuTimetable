package cn.wyu.timetable.ui

import android.app.Dialog
import android.content.Intent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.MainActivity
import cn.wyu.timetable.data.ManualAgenda
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.lang.ref.WeakReference
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

/** 检查预览日期传入、真实日历操作、输入法替换冒号及保存后的数据库记录。 */
@RunWith(AndroidJUnit4::class)
class AgendaEditDialogTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private lateinit var activity: MainActivity
    private val preview = LocalDate.of(2041, 4, 15)
    private val prefix = "日期时间测试-${UUID.randomUUID()}"
    private val saved = mutableMapOf<String, String>()

    @Before fun setUp() {
        main {
            listOf("examCheckedDate", "scheduleCheckedDate").forEach {
                saved[it] = AppCore.prefs.getString(it)
                AppCore.prefs.putString(it, LocalDate.now(ZoneId.of("Asia/Shanghai")).toString())
            }
        }
        activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
    }

    @After fun tearDown() = main {
        dialogs().forEach { it.dismiss() }
        activity.finish()
        AppCore.agendaTasks.all().filter { it.title.startsWith(prefix) }.forEach { AppCore.agendaTasks.delete(it.id) }
        saved.forEach { (key, value) -> AppCore.prefs.putString(key, value) }
        AgendaPage.discardPrewarm()
    }

    @Test fun newTaskUsesThePreviewDateAndNormalizesTypedOrPastedColonsBeforeSaving() {
        main {
            MainActivity::class.java.getDeclaredMethod("show", BottomPillBar.Tab::class.java, LocalDate::class.java)
                .apply { isAccessible = true }.invoke(activity, BottomPillBar.Tab.AGENDA, preview)
            val page = field(activity, "agendaPage")!!
            (field(page, "addButton") as View).performClick()
        }
        await { dialogs().isNotEmpty() }
        lateinit var root: View
        main {
            root = dialogs().last().window!!.decorView
            val date = described(root, "选择日期") as TextView
            assertEquals(preview.toString(), date.text.toString())
            val form = date.parent as LinearLayout
            assertEquals("日期", (form.getChildAt(0) as TextView).text.toString())
            assertSame(date, form.getChildAt(1))
            input(root, "日程名称").setText(prefix)
            val start = input(root, "开始时间")
            start.setText("0937")
            start.requestFocus(); start.setSelection(2)
            start.onCreateInputConnection(EditorInfo())!!.commitText("：", 1)
            assertEquals("09:37", start.text.toString())
            assertEquals("替换冒号后光标留在输入位置", 3, start.selectionStart)
            start.setText("")
            start.onCreateInputConnection(EditorInfo())!!.commitText("9：37", 1)
            assertEquals("9:37", start.text.toString())
            val end = input(root, "结束时间")
            end.setText("10：42")
            assertEquals("10:42", end.text.toString())
            end.performClick()
            assertEquals("时间输入不打开选择弹窗", 1, dialogs().size)
            text(root, "保存")!!.performClick()
        }
        await { AppCore.agendaTasks.all().any { it.title == prefix } }
        val task = AppCore.agendaTasks.all().single { it.title == prefix }
        assertEquals(preview.toString(), task.date)
        assertEquals("09:37", task.startTime)
        assertEquals("10:42", task.endTime)
        await { text(activity.window.decorView, prefix) != null }
    }

    @Test fun editingKeepsTheTasksOwnDateAndMovesItToThePickedDayWithoutDuplicatingIt() {
        val original = ManualAgenda(title = prefix, date = preview.toString(), startTime = "08:20",
            endTime = "09:40", location = "图书馆", notes = "保留备注", tags = listOf("日程"))
        val id = AppCore.agendaTasks.save(original)
        var saves = 0
        lateinit var root: View
        main {
            val dialog = AgendaEditDialog.show(activity, preview.plusDays(3), original.copy(id = id)) { saves++ }
            root = dialog.window!!.decorView
            assertEquals(preview.toString(), (described(root, "选择日期") as TextView).text.toString())
            assertEquals("08:20", input(root, "开始时间").text.toString())
            described(root, "选择日期")!!.performClick()
        }
        await { dialogs().size == 2 }
        main {
            val calendar = dialogs().last().window!!.decorView
            described(calendar, "2041年4月16日")!!.performClick()
            text(calendar, "确定")!!.performClick()
            assertEquals(preview.plusDays(1).toString(), (described(root, "选择日期") as TextView).text.toString())
            input(root, "开始时间").setText("11：03")
            input(root, "结束时间").setText("12：17")
            text(root, "保存")!!.performClick()
        }
        await { saves == 1 }
        val updated = AppCore.agendaTasks.find(id)!!
        assertEquals(preview.plusDays(1).toString(), updated.date)
        assertEquals("11:03", updated.startTime)
        assertEquals("12:17", updated.endTime)
        assertEquals(original.notes, updated.notes)
        assertEquals(original.tags, updated.tags)
        assertEquals(original.location, updated.location)
        assertEquals(1, AppCore.agendaTasks.all().count { it.title == prefix })
    }

    @Test fun cancellingTheDatePickerAndInvalidTimeInputDoNotChangeSavedData() {
        lateinit var root: View
        var saves = 0
        main {
            root = AgendaEditDialog.show(activity, preview) { saves++ }.window!!.decorView
            input(root, "日程名称").setText(prefix)
            described(root, "选择日期")!!.performClick()
        }
        await { dialogs().size == 2 }
        main {
            val calendar = dialogs().last().window!!.decorView
            described(calendar, "2041年4月16日")!!.performClick()
            text(calendar, "取消")!!.performClick()
            assertEquals(preview.toString(), (described(root, "选择日期") as TextView).text.toString())
            input(root, "开始时间").setText("25：00")
            text(root, "保存")!!.performClick()
            assertNotNull(text(root, "请输入有效的开始时间（如 09:00）"))
            input(root, "开始时间").setText("09:15")
            input(root, "结束时间").setText("09:14")
            text(root, "保存")!!.performClick()
            assertNotNull(text(root, "结束时间须晚于开始时间"))
            input(root, "结束时间").setText("09：61")
            text(root, "保存")!!.performClick()
            assertNotNull(text(root, "请输入有效的结束时间（如 10:00）"))
            assertEquals(0, saves)
            assertFalse(AppCore.agendaTasks.all().any { it.title == prefix })
            input(root, "结束时间").setText("09:17")
            text(root, "保存")!!.performClick()
        }
        await { saves == 1 }
        assertEquals(preview.toString(), AppCore.agendaTasks.all().single { it.title == prefix }.date)
    }

    private fun input(root: View, caption: String) = described(root, caption) as EditText
    private fun described(root: View, description: String): View? {
        if (root.contentDescription?.toString() == description) return root
        if (root is ViewGroup) for (i in 0 until root.childCount) described(root.getChildAt(i), description)?.let { return it }
        return null
    }
    private fun text(root: View, value: String): TextView? {
        if (root is TextView && root.text.toString() == value) return root
        if (root is ViewGroup) for (i in 0 until root.childCount) text(root.getChildAt(i), value)?.let { return it }
        return null
    }
    private fun dialogs(): List<Dialog> {
        @Suppress("UNCHECKED_CAST") val refs = field(GlassDialog, "openDialogs") as List<WeakReference<Dialog>>
        return refs.mapNotNull { it.get()?.takeIf(Dialog::isShowing) }
    }
    private fun field(instance: Any, name: String) = instance.javaClass.getDeclaredField(name)
        .apply { isAccessible = true }.get(instance)
    private fun await(condition: () -> Boolean) {
        val until = android.os.SystemClock.uptimeMillis() + 5_000L
        while (android.os.SystemClock.uptimeMillis() < until) {
            var ready = false
            main { ready = condition() }
            if (ready) return
            Thread.sleep(30L)
        }
        fail("等待日程操作完成超时")
    }
    private fun main(block: () -> Unit) = instrumentation.runOnMainSync(block)
}
