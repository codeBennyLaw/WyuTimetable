package cn.wyu.timetable.ui

import android.app.Dialog
import android.content.Intent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ScrollView
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.MainActivity
import cn.wyu.timetable.data.PrefsRepository
import cn.wyu.timetable.data.StoredCourse
import cn.wyu.timetable.sync.CourseKeys
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.lang.ref.WeakReference
import java.time.LocalDate
import java.time.ZoneId
import cn.wyu.timetable.ui.timetable.CourseEditDialog
import cn.wyu.timetable.ui.agenda.AgendaPage
import cn.wyu.timetable.ui.dialog.DialogFrostedColumn
import cn.wyu.timetable.ui.dialog.GlassDialog

@RunWith(AndroidJUnit4::class)
class CourseEditDialogTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private lateinit var activity: MainActivity
    private val semester = "998702"
    private val date = LocalDate.of(2041, 4, 15)
    private val preferences = mutableMapOf<String, String>()
    private lateinit var original: StoredCourse
    private lateinit var sibling: StoredCourse
    private var ownsFixture = false

    @Before fun setUp() {
        // 该保留学期只供此测试使用；进程被系统终止时也能重建夹具。
        AppCore.courses.deleteSemesterCourses(semester)
        AppCore.db.writableDatabase.delete("week_dates", "semester = ?", arrayOf(semester))
        assertTrue(AppCore.courses.allRows(semester).isEmpty())
        ownsFixture = true
        fun insert(week: Int): StoredCourse {
            val row = StoredCourse(semester = semester, week = week, dayOfWeek = 1,
                periodStart = 1, periodEnd = 2, periods = setOf(1, 2), name = "课程测试",
                teacher = "原教师", location = "原地点", date = date.plusWeeks((week - 1).toLong()).toString(),
                startTime = "08:15", endTime = "09:50", courseType = "专业必修", courseSequence = "001",
                assessmentMethod = "考试", raw = "{\"kcrwdm\":\"ui-test\",\"jxbdm\":\"class\"}",
                identityKey = CourseKeys.identity(semester, week, date.plusWeeks((week - 1).toLong()).toString(), 1, 1, "课程测试"))
            return AppCore.courses.find(AppCore.courses.insert(row))!!
        }
        original = insert(1); sibling = insert(2)
        AppCore.courses.saveWeekDates(semester, 1, (1..7).map { it to date.plusDays((it - 1).toLong()).toString() })
        main {
            listOf("themeMode", "appFontPercent").forEach { preferences[it] = AppCore.prefs.getString(it) }
            listOf("examCheckedDate", "scheduleCheckedDate").forEach {
                preferences[it] = AppCore.prefs.getString(it)
                AppCore.prefs.putString(it, LocalDate.now(ZoneId.of("Asia/Shanghai")).toString())
            }
        }
        activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
    }

    @After fun tearDown() {
        main {
            dialogs().forEach { it.dismiss() }
            if (::activity.isInitialized) activity.finish()
            preferences.forEach { (key, value) -> AppCore.prefs.putString(key, value) }
            AgendaPage.discardPrewarm()
        }
        if (ownsFixture) {
            AppCore.courses.deleteSemesterCourses(semester)
            AppCore.db.writableDatabase.delete("week_dates", "semester = ?", arrayOf(semester))
        }
    }

    @Test fun detailsAreReadOnlyAndCancellingTheSeparateEditorLeavesTheLessonUnchanged() {
        lateinit var detail: View
        main {
            detail = CourseEditDialog.create(activity, semester, original) {}.window!!.decorView
            assertTrue(descendants(detail).none { it is EditText })
            assertEquals(listOf("课程名称", "教师", "地点", "课序号", "课程大类", "考核方式"),
                descendants(detail).filter { it.contentDescription != null }.map { it.contentDescription.toString() })
            listOf("课程测试", "原教师", "原地点", "001", "专业必修", "考试", "删除", "编辑").forEach {
                assertNotNull(text(detail, it))
            }
            assertNull(text(detail, "保存"))
            text(detail, "编辑")!!.performClick()
            val editor = dialogs().last().window!!.decorView
            assertNotNull(text(editor, "编辑课程"))
            assertEquals(listOf("课程名称", "教师", "地点", "开始节次", "结束节次", "考核方式"),
                descendants(editor).filterIsInstance<EditText>().map { it.contentDescription.toString() })
            input(editor, "课程名称").setText("不保存")
            text(editor, "取消")!!.performClick()
        }
        await { dialogs().size == 1 }
        assertEquals(original, AppCore.courses.find(original.id))
        main { assertNotNull(text(detail, "课程测试")) }
    }

    @Test fun fixedCourseDetailsFitWithoutScrollingAtNormalAndLargeFontSizes() {
        for ((mode, font) in listOf("light" to 100, "dark" to PrefsRepository.MAX_FONT_PERCENT)) {
            lateinit var dialog: Dialog
            main {
                AppCore.prefs.themeMode = mode
                AppCore.prefs.appFontPercent = font
                activity.applyThemeInPlace(mode == "dark")
                dialog = CourseEditDialog.create(activity, semester, original) {}
            }
            await {
                val views = descendants(dialog.window!!.decorView)
                views.filterIsInstance<ScrollView>().single().height > 0 &&
                    (views.filterIsInstance<DialogFrostedColumn>().single().parent as View).alpha >= .999f
            }
            // 实时玻璃持续刷新，不等待消息队列空闲；以上布局和入场条件已经就绪。
            val screenshot = instrumentation.uiAutomation.takeScreenshot()!!
            java.io.File(context.getExternalFilesDir(null), "course-fixed-$mode-$font.png").outputStream().use {
                screenshot.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
            }
            screenshot.recycle()
            main {
                val root = dialog.window!!.decorView
                val scroll = descendants(root).filterIsInstance<ScrollView>().single()
                assertFalse("$mode/$font 固定六项详情应一次显示完整", scroll.canScrollVertically(1))
                assertFalse(scroll.canScrollVertically(-1))
                assertEquals("$mode/$font 短正文也允许边缘回弹", View.OVER_SCROLL_ALWAYS, scroll.overScrollMode)
                val last = described(root, "考核方式")!!
                val item = IntArray(2).also(last::getLocationOnScreen)
                val viewport = IntArray(2).also(scroll::getLocationOnScreen)
                assertTrue("$mode/$font 最后一项完整位于清晰正文内: ${item[1] + last.height} / " +
                    "${viewport[1] + scroll.height - scroll.paddingBottom}", item[1] + last.height <=
                    viewport[1] + scroll.height - scroll.paddingBottom + Glass.dp(activity, 1))
                val button = text(root, "编辑")!!
                assertTrue(button.isShown && button.height > 0)
                scroll.scrollTo(0, 10_000)
                assertEquals(0, scroll.scrollY)
            }
            main { dialog.dismiss() }
        }
    }

    @Test fun exceptionallyLongCourseDetailsRemainReadableAndKeepTheirActionsVisible() {
        lateinit var dialog: Dialog
        main {
            dialog = CourseEditDialog.create(activity, semester, original.copy(name = "很长的课程信息。".repeat(300))) {}
        }
        await { descendants(dialog.window!!.decorView).filterIsInstance<ScrollView>().single().height > 0 }
        main {
            val root = dialog.window!!.decorView
            val scroll = descendants(root).filterIsInstance<ScrollView>().single()
            assertTrue("实际超出屏幕时仍可查看全部信息", scroll.canScrollVertically(1))
            assertEquals(View.OVER_SCROLL_ALWAYS, scroll.overScrollMode)
            scroll.scrollTo(0, scroll.getChildAt(0).height)
            val last = described(root, "考核方式")!!
            val position = IntArray(2).also(last::getLocationOnScreen)
            val button = text(root, "编辑")!!
            val actionPosition = IntArray(2).also(button::getLocationOnScreen)
            assertTrue("最后一项可滑到按钮上方", position[1] + last.height <= actionPosition[1])
            assertTrue(button.isShown && button.height > 0)
        }
    }

    @Test fun savingUsesTheCalendarAndUpdatesSharedFieldsWithoutMovingOtherLessons() {
        var saves = 0
        lateinit var editor: View
        main {
            val detail = CourseEditDialog.create(activity, semester, original, displayedDate = date) { saves++ }
            text(detail.window!!.decorView, "编辑")!!.performClick()
            editor = dialogs().last().window!!.decorView
            assertEquals(date.toString(), (described(editor, "选择日期") as TextView).text.toString())
            described(editor, "选择日期")!!.performClick()
            val picker = dialogs().last().window!!.decorView
            described(picker, "2041年4月23日")!!.performClick()
            text(picker, "确定")!!.performClick()
            assertEquals("2041-04-23", (described(editor, "选择日期") as TextView).text.toString())
        }
        // 子层退出期间仍拦截输入，真实点击不能穿透到下面的保存按钮。
        await { dialogs().size == 2 }
        main {
            input(editor, "课程名称").setText("新课程名称")
            input(editor, "教师").setText("新教师")
            input(editor, "地点").setText("新地点")
            input(editor, "开始节次").setText("5")
            input(editor, "结束节次").setText("4")
            text(editor, "保存")!!.performClick()
            assertNotNull(text(editor, "结束节次过早"))
            assertEquals(original, AppCore.courses.find(original.id))
            input(editor, "结束节次").setText("6")
            input(editor, "考核方式").setText("考查")
            text(editor, "保存")!!.performClick()
        }
        await { saves == 1 && dialogs().isEmpty() }
        val moved = AppCore.courses.find(original.id)!!
        val other = AppCore.courses.find(sibling.id)!!
        assertEquals("2041-04-23", moved.date); assertEquals(2, moved.week); assertEquals(2, moved.dayOfWeek)
        assertEquals(setOf(5, 6), moved.periods); assertEquals("考查", moved.assessmentMethod)
        assertEquals("新课程名称", other.name); assertEquals("新教师", other.teacher); assertEquals("新地点", other.location)
        assertEquals(sibling.date, other.date); assertEquals(sibling.periods, other.periods)
        assertEquals("考试", other.assessmentMethod); assertEquals("专业必修", moved.courseType)
    }

    @Test fun deletionSaysThisLessonAndRequiresConfirmationBeforeDeletingOnlyTheSelectedRow() {
        var saves = 0
        lateinit var detail: View
        main {
            detail = CourseEditDialog.create(activity, semester, original) { saves++ }.window!!.decorView
            text(detail, "删除")!!.performClick()
            val confirmation = dialogs().last().window!!.decorView
            assertNotNull(text(confirmation, "删除后将从课表中移除这节课。"))
            text(confirmation, "取消")!!.performClick()
        }
        await { dialogs().size == 1 }
        assertEquals(original, AppCore.courses.find(original.id))
        main {
            text(detail, "删除")!!.performClick()
            text(dialogs().last().window!!.decorView, "确认删除")!!.performClick()
        }
        await { saves == 1 && dialogs().isEmpty() }
        assertEquals(StoredCourse.STATE_DELETED, AppCore.courses.find(original.id)!!.userState)
        assertEquals(sibling, AppCore.courses.find(sibling.id))
    }

    private fun descendants(root: View): List<View> = listOf(root) + if (root is ViewGroup)
        (0 until root.childCount).flatMap { descendants(root.getChildAt(it)) } else emptyList()
    private fun described(root: View, caption: String) = descendants(root).firstOrNull { it.contentDescription?.toString() == caption }
    private fun input(root: View, caption: String) = described(root, caption) as EditText
    private fun text(root: View, value: String) = descendants(root).filterIsInstance<TextView>().firstOrNull { it.text.toString() == value }
    private fun dialogs(): List<Dialog> {
        @Suppress("UNCHECKED_CAST") val refs = field(GlassDialog, "openDialogs") as List<WeakReference<Dialog>>
        return refs.mapNotNull { it.get()?.takeIf(Dialog::isShowing) }
    }
    private fun field(instance: Any, name: String) = instance.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(instance)
    private fun main(block: () -> Unit) = instrumentation.runOnMainSync(block)
    private fun await(condition: () -> Boolean) {
        val until = android.os.SystemClock.uptimeMillis() + 5_000L
        while (android.os.SystemClock.uptimeMillis() < until) {
            var ready = false
            main { ready = condition() }
            if (ready) return
            Thread.sleep(30)
        }
        fail("等待课程操作完成超时")
    }
}
