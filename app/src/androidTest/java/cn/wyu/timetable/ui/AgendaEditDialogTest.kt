package cn.wyu.timetable.ui

import android.app.Dialog
import android.content.Intent
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.graphics.Bitmap
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.NumberPicker
import android.widget.TextView
import android.widget.TimePicker
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.MainActivity
import cn.wyu.timetable.data.ManualAgenda
import cn.wyu.timetable.data.PrefsRepository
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
import cn.wyu.timetable.ui.agenda.AgendaEditDialog
import cn.wyu.timetable.ui.agenda.AgendaPage
import cn.wyu.timetable.ui.dialog.GlassDialog

/** 检查日期和分钟选择、取消与时间顺序校验，以及保存后的数据库记录。 */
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
            listOf("themeMode", "appFontPercent").forEach { saved[it] = AppCore.prefs.getString(it) }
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

    @Test fun newTaskUsesThePreviewDateAndPicksSingleMinutesBeforeSaving() {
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
            assertEquals("09:00", time(root, "开始时间").text.toString())
            assertEquals("10:00", time(root, "结束时间").text.toString())
        }
        selectTime(root, "开始时间", 9, 37)
        selectTime(root, "结束时间", 10, 42)
        main { text(root, "保存")!!.performClick() }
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
            assertEquals("08:20", time(root, "开始时间").text.toString())
            described(root, "选择日期")!!.performClick()
        }
        await { dialogs().size == 2 }
        main {
            val calendar = dialogs().last().window!!.decorView
            described(calendar, "2041年4月16日")!!.performClick()
            text(calendar, "确定")!!.performClick()
            assertEquals(preview.plusDays(1).toString(), (described(root, "选择日期") as TextView).text.toString())
        }
        await { dialogs().size == 1 }
        selectTime(root, "开始时间", 11, 3)
        selectTime(root, "结束时间", 12, 17)
        main { text(root, "保存")!!.performClick() }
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

    @Test fun cancellingPickersAndInvalidTimeRangesDoNotChangeSavedData() {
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
        }
        await { dialogs().size == 1 }
        selectTime(root, "开始时间", 7, 12, confirm = false)
        main { assertEquals("09:00", time(root, "开始时间").text.toString()) }
        selectTime(root, "结束时间", 9, 0)
        main {
            text(root, "保存")!!.performClick()
            assertNotNull(text(root, "结束时间须晚于开始时间"))
        }
        selectTime(root, "结束时间", 8, 59)
        main {
            text(root, "保存")!!.performClick()
            assertNotNull(text(root, "结束时间须晚于开始时间"))
            assertEquals(0, saves)
            assertFalse(AppCore.agendaTasks.all().any { it.title == prefix })
        }
        selectTime(root, "开始时间", 9, 15)
        selectTime(root, "结束时间", 9, 17)
        main { text(root, "保存")!!.performClick() }
        await { saves == 1 }
        val task = AppCore.agendaTasks.all().single { it.title == prefix }
        assertEquals(preview.toString(), task.date)
        assertEquals("09:15", task.startTime)
        assertEquals("09:17", task.endTime)
    }

    @Test fun nativeWheelsStepByOneMinuteAndCommitFocusedDigitsInBothThemes() {
        for ((mode, font) in listOf("light" to 100, "dark" to PrefsRepository.MAX_FONT_PERCENT)) {
            lateinit var root: View
            lateinit var picker: TimePicker
            lateinit var minuteWheel: NumberPicker
            main {
                AppCore.prefs.themeMode = mode
                AppCore.prefs.appFontPercent = font
                activity.applyThemeInPlace(mode == "dark")
                root = AgendaEditDialog.show(activity, preview) {}.window!!.decorView
                time(root, "开始时间").performClick()
                val popup = dialogs().last().window!!.decorView
                picker = descendants(popup).filterIsInstance<TimePicker>().single()
                val wheels = descendants(picker).filterIsInstance<NumberPicker>().filter { it.isShown }
                minuteWheel = wheels.single { it.maxValue == 59 }
                assertEquals(0, minuteWheel.minValue)
                assertEquals(0, wheels.single { it.maxValue == 23 }.minValue)
                assertTrue(picker.is24HourView)
                picker.hour = 23
                picker.minute = 37
            }
            await { minuteWheel.height > 0 }
            main { assertTrue(minuteWheel.accessibilityNodeProvider.performAction(View.NO_ID,
                AccessibilityNodeInfo.ACTION_SCROLL_FORWARD, null)) }
            await { picker.minute == 38 }
            Thread.sleep(350)
            val position = IntArray(2)
            main { minuteWheel.getLocationOnScreen(position) }
            val downAt = SystemClock.uptimeMillis()
            fun touch(action: Int, fraction: Float) {
                val event = MotionEvent.obtain(downAt, SystemClock.uptimeMillis(), action,
                    position[0] + minuteWheel.width * .5f, position[1] + minuteWheel.height * fraction, 0)
                event.source = InputDevice.SOURCE_TOUCHSCREEN
                try { assertTrue(instrumentation.uiAutomation.injectInputEvent(event, true)) } finally { event.recycle() }
                Thread.sleep(25)
            }
            touch(MotionEvent.ACTION_DOWN, .75f)
            for (step in 1..8) touch(MotionEvent.ACTION_MOVE, .75f - step * .06f)
            touch(MotionEvent.ACTION_UP, .27f)
            await { picker.minute != 38 }
            main { assertEquals("外层正文不抢走分钟滚轮的手势", 0,
                descendants(dialogs().last().window!!.decorView).filterIsInstance<android.widget.ScrollView>().single().scrollY) }
            Thread.sleep(350)
            val screenshot = instrumentation.uiAutomation.takeScreenshot()!!
            File(context.getExternalFilesDir(null), "agenda-time-picker-$mode-$font.png").outputStream().use {
                screenshot.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
            screenshot.recycle()
            main {
                assertEquals(23, picker.hour)
                minuteWheel.performClick()
                val minuteInput = descendants(minuteWheel).filterIsInstance<EditText>().single()
                assertTrue("点选滚轮数字后允许直接输入", minuteInput.hasFocus())
                assertEquals(activity.getColor(cn.wyu.timetable.R.color.on_surface), minuteInput.currentTextColor)
                minuteInput.setText("59")
                text(dialogs().last().window!!.decorView, "确定")!!.performClick()
                assertEquals("23:59", time(root, "开始时间").text.toString())
            }
            await { dialogs().size == 1 }
            selectTime(root, "开始时间", 0, 0)
            main {
                assertEquals("00:00", time(root, "开始时间").text.toString())
                dialogs().forEach { it.dismiss() }
            }
        }
    }

    private fun selectTime(root: View, caption: String, hour: Int, minute: Int, confirm: Boolean = true) {
        main { time(root, caption).performClick() }
        await { dialogs().size == 2 }
        main {
            val popup = dialogs().last().window!!.decorView
            val picker = descendants(popup).filterIsInstance<TimePicker>().single()
            assertTrue(picker.is24HourView)
            val current = time(root, caption).text.toString().split(':').map(String::toInt)
            assertEquals("重新打开时保留原来的小时", current[0], picker.hour)
            assertEquals("重新打开时保留原来的分钟", current[1], picker.minute)
            picker.hour = hour
            picker.minute = minute
            text(popup, if (confirm) "确定" else "取消")!!.performClick()
        }
        await { dialogs().size == 1 }
        if (confirm) main { assertEquals("%02d:%02d".format(hour, minute), time(root, caption).text.toString()) }
    }

    private fun descendants(root: View): List<View> = listOf(root) + if (root is ViewGroup)
        (0 until root.childCount).flatMap { descendants(root.getChildAt(it)) } else emptyList()
    private fun time(root: View, caption: String) = described(root, caption) as TextView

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
