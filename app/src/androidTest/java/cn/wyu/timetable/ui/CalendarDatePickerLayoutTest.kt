package cn.wyu.timetable.ui

import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.data.PrefsRepository
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import kotlin.math.abs
import cn.wyu.timetable.ui.dialog.CalendarDatePicker

@RunWith(AndroidJUnit4::class)
class CalendarDatePickerLayoutTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val base get() = instrumentation.targetContext

    @Test fun selectionKeepsEveryDateInTheSameColumnAsItsWeekday() = main {
        listOf(LocalDate.of(2026, 10, 15), LocalDate.of(2027, 11, 12), LocalDate.of(2025, 3, 31)).forEach { initial ->
            val picker = CalendarDatePicker(base, initial)
            layout(picker, 284)
            val columns = row(picker, 2)
            val positions = cells(picker).map { it.left to it.width }
            val month = cells(picker).mapNotNull { cell ->
                cell.contentDescription?.toString()?.let { cell }
            }
            month.forEach { selected ->
                selected.performClick()
                layout(picker, 284)
                cells(picker).forEachIndexed { index, cell ->
                    if ((cell.parent as View).visibility == View.GONE) return@forEachIndexed
                    val column = columns.getChildAt(index % 7)
                    assertEquals("日期 ${cell.text} 的列起点", column.left, cell.left)
                    assertEquals("日期 ${cell.text} 的列宽", column.width, cell.width)
                    assertEquals("选中 ${selected.text} 不应移动其他日期", positions[index], cell.left to cell.width)
                    if (cell.text.isNotEmpty()) {
                        assertEquals("日期 ${cell.text} 不应换行", 1, cell.lineCount)
                        val line = cell.layout
                        val center = cell.compoundPaddingLeft + (line.getLineLeft(0) + line.getLineRight(0)) / 2f
                        assertTrue("日期 ${cell.text} 的文字应居中: $center / ${cell.width}", abs(center - cell.width / 2f) <= 1.5f)
                    }
                }
            }
        }
    }

    @Test fun wideFontAndLargeAppTextKeepTwoDigitDatesOnOneLineWithinTheirCell() = main {
        val oldSize = AppCore.prefs.getString("appFontPercent")
        try {
            AppCore.prefs.appFontPercent = PrefsRepository.MAX_FONT_PERCENT
            val picker = CalendarDatePicker(base, LocalDate.of(2027, 11, 12))
            cells(picker).forEach { it.textScaleX = 1.4f }
            val navigation = picker.getChildAt(1) as ViewGroup
            val heading = navigation.getChildAt(2) as ViewGroup
            val month = heading.getChildAt(0) as TextView
            month.textScaleX = 1.4f
            layout(picker, 220)
            assertEquals("2027年11月", month.text)
            assertTrue(heading.bottom <= navigation.getChildAt(0).top)
            assertTrue(month.layout.getLineWidth(0) <= month.width)
            cells(picker).filter { it.text.isNotEmpty() }.forEach { cell ->
                assertEquals("大字号下日期 ${cell.text} 不应换行", 1, cell.lineCount)
                val available = cell.width - cell.compoundPaddingLeft - cell.compoundPaddingRight
                assertTrue("日期 ${cell.text} 不能裁切", cell.layout.getLineWidth(0) <= available + 1f)
            }
            // 130% 字号叠加宽字形时，340dp 仍可合理分行；充足宽度下应恢复同行。
            val requiredWidth = (1..12).maxOf { month.paint.measureText("2027年${it}月") } + Glass.dp(base, 184)
            instrumentation.sendStatus(0, android.os.Bundle().apply {
                putFloat("wideCalendarRequiredDp", requiredWidth / base.resources.displayMetrics.density)
            })
            layout(picker, 420)
            assertTrue("宽屏足以放下标题和四个导航入口", requiredWidth <= picker.width)
            assertEquals(navigation.getChildAt(0).top, heading.top)
        } finally {
            AppCore.prefs.putString("appFontPercent", oldSize)
        }
    }

    @Test fun monthNavigationRetainsTheSelectionAndSixRowsAcrossLeapDaysAndYearBoundaries() = main {
        val initial = LocalDate.of(2024, 2, 29)
        val picker = CalendarDatePicker(base, initial)
        listOf("下个月", "上个月", "下一年", "上一年").forEach { description ->
            val navigation = picker.getChildAt(1) as ViewGroup
            (0 until navigation.childCount).map { navigation.getChildAt(it) }
                .single { it.contentDescription == description }.performClick()
            layout(picker, 284)
            assertEquals(initial, picker.selectedDate)
            assertEquals(42, cells(picker).size)
        }
        assertEquals(1, cells(picker).count { it.text == "29" })
        val next = cells(picker).single { it.text == "28" }
        next.performClick()
        assertEquals(LocalDate.of(2024, 2, 28), picker.selectedDate)
    }

    @Test fun todayIsDistinctFromSelectedDateAndItsShortcutReturnsToTheCurrentMonth() = main {
        val today = LocalDate.of(2026, 12, 13)
        val initial = today.plusDays(2)
        val picker = CalendarDatePicker(base, initial, today)
        layout(picker, 284)
        val todayCell = cells(picker).single { it.text == "13" }
        assertEquals("今天", androidx.core.view.ViewCompat.getStateDescription(todayCell))
        assertFalse(todayCell.isSelected)
        assertTrue(cells(picker).single { it.text == "15" }.isSelected)
        val nav = picker.getChildAt(1) as ViewGroup
        nav.getChildAt(3).performClick()
        assertEquals(initial, picker.selectedDate)
        val selection = row(picker, 0)
        selection.getChildAt(1).performClick()
        layout(picker, 284)
        assertEquals(today, picker.selectedDate)
        assertTrue(cells(picker).single { it.text == "13" }.isSelected)
        assertEquals("12月13日 周日", (selection.getChildAt(0) as TextView).text)
    }

    private fun row(picker: CalendarDatePicker, index: Int) = picker.getChildAt(index) as LinearLayout
    private fun cells(picker: CalendarDatePicker): List<TextView> {
        val grid = picker.getChildAt(3) as ViewGroup
        val rows = grid.getChildAt(0) as ViewGroup
        return (0..5).flatMap { index ->
            val row = rows.getChildAt(index) as ViewGroup
            (0..6).map { row.getChildAt(it) as TextView }
        }
    }
    private fun layout(picker: CalendarDatePicker, widthDp: Int) {
        picker.measure(View.MeasureSpec.makeMeasureSpec(Glass.dp(picker.context, widthDp), View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        picker.layout(0, 0, picker.measuredWidth, picker.measuredHeight)
    }
    private fun main(work: () -> Unit) = instrumentation.runOnMainSync(work)
}
