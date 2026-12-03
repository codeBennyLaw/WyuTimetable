package cn.wyu.timetable.ui

import android.content.res.Configuration
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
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
        val context = base.createConfigurationContext(Configuration(base.resources.configuration).apply { fontScale = 1.5f })
        val picker = CalendarDatePicker(context, LocalDate.of(2027, 11, 12))
        // OEM fonts can have wider digits than the emulator's default font.
        cells(picker).forEach { it.textScaleX = 1.4f }
        layout(picker, 244)
        cells(picker).filter { it.text.isNotEmpty() }.forEach { cell ->
            assertEquals("大字号下日期 ${cell.text} 不应换行", 1, cell.lineCount)
            val available = cell.width - cell.compoundPaddingLeft - cell.compoundPaddingRight
            assertTrue("日期 ${cell.text} 不能裁切", cell.layout.getLineWidth(0) <= available + 1f)
        }
    }

    @Test fun monthNavigationRetainsTheSelectionAndSixRowsAcrossLeapDaysAndYearBoundaries() = main {
        val initial = LocalDate.of(2024, 2, 29)
        val picker = CalendarDatePicker(base, initial)
        listOf("下个月", "上个月", "下一年", "上一年").forEach { description ->
            val navigation = row(picker, 1)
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

    private fun row(picker: CalendarDatePicker, index: Int) = picker.getChildAt(index) as LinearLayout
    private fun cells(picker: CalendarDatePicker): List<TextView> = (3..8).flatMap { index ->
        val row = row(picker, index)
        (0..6).map { row.getChildAt(it) as TextView }
    }
    private fun layout(picker: CalendarDatePicker, widthDp: Int) {
        picker.measure(View.MeasureSpec.makeMeasureSpec(Glass.dp(picker.context, widthDp), View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        picker.layout(0, 0, picker.measuredWidth, picker.measuredHeight)
    }
    private fun main(work: () -> Unit) = instrumentation.runOnMainSync(work)
}
