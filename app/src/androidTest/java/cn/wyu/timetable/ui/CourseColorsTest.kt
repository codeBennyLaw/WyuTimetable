package cn.wyu.timetable.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.RectF
import android.view.View
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.wyu.timetable.Course
import cn.wyu.timetable.ui.timetable.TimetableGridView
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** 检查实际卡片绘制颜色，覆盖连续浏览五个学期及超过预设调色盘的情况。 */
@RunWith(AndroidJUnit4::class)
class CourseColorsTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test fun fiveSemestersUseSeparatePalettesAndReturningKeepsTheirColors() = main {
        val grid = TimetableGridView(instrumentation.targetContext)
        val colors = mutableMapOf<String, Map<String, Int>>()
        val palette = field(grid, "palette") as IntArray
        for (semester in 5 downTo 1) {
            val scope = "学期$semester"
            grid.setCourses(courses(scope, 10), colorScope = scope)
            colors[scope] = drawnColors(grid)
            assertEquals(10, colors.getValue(scope).values.toSet().size)
            assertTrue("每个学期独立使用预设颜色", colors.getValue(scope).values.all { it in palette })
        }
        for (semester in 1..5) {
            val scope = "学期$semester"
            grid.setCourses(courses(scope, 10).reversed(), colorScope = scope)
            assertEquals(colors[scope], drawnColors(grid))
        }
    }

    @Test fun moreThanTwelveCoursesHaveDifferentDrawnColorsAndConflictChangesKeepOtherColors() = main {
        val grid = TimetableGridView(instrumentation.targetContext)
        val courses = courses("课程多的学期", 18)
        grid.setCourses(courses, colorScope = "large")
        val initial = drawnColors(grid)
        assertEquals(18, initial.values.toSet().size)
        val changed = courses.dropLast(2) + courses.takeLast(2).map { it.copy(name = it.name + "替换") }
        grid.setCourses(changed, colorScope = "large")
        val updated = drawnColors(grid)
        assertEquals(18, updated.values.toSet().size)
        courses.dropLast(2).forEach { assertEquals(initial[it.name], updated[it.name]) }
        grid.setCourses(courses, colorScope = "large")
        assertEquals(initial, drawnColors(grid))
    }

    private fun courses(scope: String, count: Int) = (0 until count).map { i ->
        Course(i % 7 + 1, i / 7 * 2 + 1, i / 7 * 2 + 2, "$scope-课程$i", "教师", "教室")
    }

    private fun drawnColors(grid: TimetableGridView): Map<String, Int> {
        grid.measure(View.MeasureSpec.makeMeasureSpec(840, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        grid.layout(0, 0, grid.measuredWidth, grid.measuredHeight)
        val bitmap = Bitmap.createBitmap(grid.width, grid.height, Bitmap.Config.ARGB_8888)
        grid.draw(Canvas(bitmap))
        val density = grid.resources.displayMetrics.density
        val colors = (field(grid, "cardHits") as List<*>).associate { item ->
            val hit = requireNotNull(item)
            val course = field(hit, "course") as Course
            val rect = field(hit, "rect") as RectF
            // 取文字右侧的卡片填充色，避免窄屏长标题覆盖下方取样点。
            course.name to bitmap.getPixel((rect.right - 2 * density).toInt(), rect.centerY().toInt())
        }
        bitmap.recycle()
        return colors
    }

    private fun field(instance: Any, name: String) = instance.javaClass.getDeclaredField(name)
        .apply { isAccessible = true }.get(instance)
    private fun main(block: () -> Unit) = instrumentation.runOnMainSync(block)
}
