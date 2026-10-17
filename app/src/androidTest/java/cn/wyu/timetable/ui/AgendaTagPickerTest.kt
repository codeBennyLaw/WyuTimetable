package cn.wyu.timetable.ui

import android.app.Dialog
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.MainActivity
import cn.wyu.timetable.data.AgendaTags
import cn.wyu.timetable.data.ManualAgenda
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

@RunWith(AndroidJUnit4::class)
class AgendaTagPickerTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private lateinit var activity: MainActivity
    private val prefix = "标签-${UUID.randomUUID().toString().take(6)}"
    private val draft = "$prefix-草稿"
    private val unused = "$prefix-未使用"
    private val racing = "$prefix-引用变化"
    private val saved = mutableMapOf<String, String>()
    private val ownedTasks = mutableListOf<Long>()
    private val date = LocalDate.of(2041, 4, 15)

    @Before fun setUp() {
        main {
            listOf("agendaTags", "agendaTagColors", "examCheckedDate", "scheduleCheckedDate").forEach {
                saved[it] = AppCore.prefs.getString(it)
            }
            listOf("examCheckedDate", "scheduleCheckedDate").forEach {
                AppCore.prefs.putString(it, LocalDate.now(ZoneId.of("Asia/Shanghai")).toString())
            }
            val tags = AppCore.prefs.getString("agendaTags").split('|').filter { it.isNotBlank() }
            AppCore.prefs.putString("agendaTags", (tags + unused + racing).distinct().joinToString("|"))
        }
        activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
    }

    @After fun tearDown() {
        main { dialogs().forEach { it.dismiss() }; activity.finish(); AgendaPage.discardPrewarm() }
        ownedTasks.forEach { AppCore.agendaTasks.delete(it) }
        main { saved.forEach { (key, value) -> AppCore.prefs.putString(key, value) } }
    }

    @Test fun uncheckingADraftTagThenCancellingCannotDeleteTheTagStillUsedByTheOuterForm() {
        main { AgendaEditDialog.show(activity, date) {} }
        openPicker()
        main {
            click("新建")
            descendants(root()).filterIsInstance<EditText>().single { it.hint == "标签名称" }.setText(draft)
            click("添加")
        }
        await { dialogs().size == 2 && option(draft, checked = true) != null }
        main { click("完成") }
        await { dialogs().size == 1 }
        main { assertNotNull(described(root(), "标签 $draft")) }
        openPicker(); filter(draft)
        main {
            option(draft, checked = true)!!.performClick()
            assertNotNull(option(draft, checked = false))
            assertNotNull(text(root(), "当前日程使用"))
            assertNull(described(root(), "从标签库删除标签 $draft"))
            click("取消")
        }
        await { dialogs().size == 1 }
        main { assertNotNull(described(root(), "标签 $draft")) }
        assertTrue(library().contains(draft))
        assertFalse(AppCore.agendaTasks.all().any { draft in it.tags })
    }

    @Test fun existingAgendaTagsAreImportedIntoTheLibraryAndStayProtectedAfterUnchecking() {
        val tag = "$prefix-已有日程"
        val task = seed("已有日程", listOf(tag))
        assertFalse(library().contains(tag))
        main { AgendaEditDialog.show(activity, date, task) {} }
        openPicker(); filter(tag)
        await { library().contains(tag) && text(root(), "1 项日程使用") != null }
        main {
            option(tag, checked = true)!!.performClick()
            assertNull(described(root(), "从标签库删除标签 $tag"))
            click("取消")
        }
        await { dialogs().size == 1 }
        main { assertNotNull(described(root(), "标签 $tag")) }
        assertEquals(task.tags, AppCore.agendaTasks.find(task.id)!!.tags)
    }

    @Test fun onlyUnusedTagsCanBeDeletedAndReferencesAreRecheckedAtConfirmation() {
        main { AgendaEditDialog.show(activity, date) {} }
        openPicker(); filter(unused)
        await { described(root(), "从标签库删除标签 $unused") != null }
        main { described(root(), "从标签库删除标签 $unused")!!.performClick(); click("删除标签") }
        await { dialogs().size == 2 && unused !in library() }
        filter(racing)
        await { described(root(), "从标签库删除标签 $racing") != null }
        main { described(root(), "从标签库删除标签 $racing")!!.performClick() }
        seed("确认时新增引用", listOf(racing))
        main { click("删除标签") }
        await { dialogs().size == 2 && text(root(), "1 项日程使用") != null }
        main {
            assertNull(described(root(), "从标签库删除标签 $racing"))
            click("取消")
        }
        await { dialogs().size == 1 }
        assertTrue(racing in library())
        main {
            assertNotNull(described(root(), "标签 日程"))
            assertNull(described(root(), "标签 $unused"))
        }
    }

    @Test fun builtInTagsAreImmutableSearchKeepsSelectionsAndFooterOrderIsPreserved() {
        main { AgendaEditDialog.show(activity, date) {} }
        openPicker()
        await { described(root(), "从标签库删除标签 $unused") != null }
        main {
            assertFalse((described(root(), "搜索标签") as EditText).hasFocus())
            AgendaTags.BUILT_IN.forEach { tag ->
                assertNotNull(AgendaBadge.resource(tag))
                assertNotNull(option(tag, checked = tag == AgendaTags.DEFAULT))
                assertNull(described(root(), "从标签库删除标签 $tag"))
            }
            option("课程", false)!!.performClick()
            option("考试", false)!!.performClick()
            val action = text(root(), "新建")!!
            val row = action.parent as ViewGroup
            assertEquals(listOf("新建", "取消", "完成"), (0 until row.childCount).map { (row.getChildAt(it) as TextView).text.toString() })
        }
        capture("tag-picker-improved-library")
        filter(unused)
        main { assertNotNull(text(root(), "已选 3 个 · 点选标签切换选择")); assertNotNull(option(unused, false)) }
        capture("tag-picker-improved-search")
        filter("不存在的标签-$prefix")
        main { assertNotNull(text(root(), "没有找到标签")) }
        filter("")
        main {
            assertNotNull(option("课程", true)); assertNotNull(option("考试", true))
            click("完成")
        }
        await { dialogs().size == 1 }
        main { listOf("日程", "课程", "考试").forEach { assertNotNull(described(root(), "标签 $it")) } }
    }

    @Test fun agendaBodyTapsDoNotEditButTheEditButtonStillWorks() {
        val task = seed("仅按钮编辑", listOf("日程"))
        main {
            MainActivity::class.java.getDeclaredMethod("show", BottomPillBar.Tab::class.java, LocalDate::class.java)
                .apply { isAccessible = true }.invoke(activity, BottomPillBar.Tab.AGENDA, date)
            // 测试直接写入数据库后，主动刷新已预热的页面快照。
            (MainActivity::class.java.getDeclaredField("agendaPage").apply { isAccessible = true }.get(activity) as AgendaPage).refresh()
        }
        await { text(activity.window.decorView, task.title) != null }
        lateinit var title: TextView
        lateinit var button: View
        main {
            title = text(activity.window.decorView, task.title)!!
            val entry = title.parent as View
            assertFalse(entry.isClickable)
            val row = entry.parent as ViewGroup
            button = (0 until row.childCount).map { row.getChildAt(it) }.single { it.contentDescription == "编辑日程" }
        }
        tap(title)
        Thread.sleep(250)
        main { assertTrue(dialogs().isEmpty()) }
        tap(button)
        await { dialogs().lastOrNull()?.window?.decorView?.let { text(it, "编辑日程") } != null }
    }

    private fun seed(title: String, tags: List<String>): ManualAgenda {
        val row = ManualAgenda(title = "$prefix-$title", date = date.toString(), startTime = "09:00", endTime = "10:00", tags = tags)
        val id = AppCore.agendaTasks.save(row)
        ownedTasks += id
        return row.copy(id = id)
    }
    private fun library() = AppCore.prefs.getString("agendaTags").split('|')
    private fun openPicker() {
        main { described(root(), "选择标签")!!.performClick() }
        await { text(root(), "选择标签") != null && described(root(), "搜索标签") != null }
    }
    private fun filter(value: String) = main { (described(root(), "搜索标签") as EditText).setText(value) }
    private fun option(tag: String, checked: Boolean): View? = descendants(root()).firstOrNull {
        it.contentDescription?.toString()?.let { description ->
            val prefix = "${if (checked) "取消选择" else "选择"}标签 $tag"
            description == prefix || description.startsWith("$prefix，")
        } == true
    }
    private fun click(value: String) { text(root(), value)!!.performClick() }
    private fun root() = dialogs().last().window!!.decorView
    private fun text(root: View, value: String) = descendants(root).filterIsInstance<TextView>().firstOrNull { it.text.toString() == value }
    private fun described(root: View, value: String) = descendants(root).firstOrNull { it.contentDescription?.toString() == value }
    private fun descendants(root: View): List<View> = listOf(root) + if (root is ViewGroup)
        (0 until root.childCount).flatMap { descendants(root.getChildAt(it)) } else emptyList()
    private fun dialogs(): List<Dialog> {
        @Suppress("UNCHECKED_CAST") val refs = GlassDialog::class.java.getDeclaredField("openDialogs")
            .apply { isAccessible = true }.get(GlassDialog) as List<WeakReference<Dialog>>
        return refs.mapNotNull { it.get()?.takeIf(Dialog::isShowing) }
    }
    private fun tap(view: View) {
        val position = IntArray(2)
        var x = 0f; var y = 0f
        main { view.getLocationOnScreen(position); x = position[0] + view.width / 2f; y = position[1] + view.height / 2f }
        val time = SystemClock.uptimeMillis()
        listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP).forEach { action ->
            val event = MotionEvent.obtain(time, SystemClock.uptimeMillis(), action, x, y, 0).apply { source = InputDevice.SOURCE_TOUCHSCREEN }
            instrumentation.sendPointerSync(event); event.recycle()
        }
    }
    private fun capture(name: String) {
        Thread.sleep(300)
        val bitmap = ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand("screencap -p"))
            .use { requireNotNull(BitmapFactory.decodeStream(it)) }
        File(context.getExternalFilesDir(null), "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }
    private fun await(condition: () -> Boolean) {
        val until = SystemClock.uptimeMillis() + 6_000L
        while (SystemClock.uptimeMillis() < until) {
            var ready = false
            main { ready = condition() }
            if (ready) return
            Thread.sleep(40)
        }
        fail("等待标签操作完成超时")
    }
    private fun main(block: () -> Unit) = instrumentation.runOnMainSync(block)
}
