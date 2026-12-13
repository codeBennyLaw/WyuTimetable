package cn.wyu.timetable.ui

import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.RectF
import android.view.View
import androidx.core.graphics.ColorUtils
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.wyu.timetable.Course
import cn.wyu.timetable.R
import cn.wyu.timetable.ui.timetable.TimetableGridView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

@RunWith(AndroidJUnit4::class)
class CurrentClassHighlightTest {
    @Test fun outlineFollowsClassTimesAndStaysInsideTheCorrectCard() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext
        val date = LocalDate.parse("2026-12-07")
        val zone = ZoneId.of("Asia/Shanghai")
        val current = Course(1, 1, 2, "软件测试技术", "李老师", "北主楼605",
            periods = setOf(1, 2), date = date.toString(), startTime = "08:16", endTime = "09:48")
        val anotherDay = current.copy(dayOfWeek = 2, date = date.plusDays(1).toString(), name = "操作系统")
        val sparse = Course(1, 3, 5, "数据库实验", "王老师", "实验楼203",
            periods = setOf(3, 5), date = date.toString(), startTime = "10:10", endTime = "15:15")
        val firstBlock = sparse.copy(periodEnd = 3, periods = setOf(3), endTime = "10:55")
        val secondBlock = sparse.copy(periodStart = 5, periods = setOf(5), startTime = "14:30")

        for ((name, mode) in listOf("light" to Configuration.UI_MODE_NIGHT_NO, "dark" to Configuration.UI_MODE_NIGHT_YES)) {
            lateinit var preview: Bitmap
            instrumentation.runOnMainSync {
                val config = Configuration(app.resources.configuration).apply {
                    uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or mode
                }
                val context = app.createConfigurationContext(config)
                val grid = TimetableGridView(context).apply {
                    setBackgroundColor(context.getColor(R.color.app_bg))
                    setWeekDates(mapOf(1 to current.date, 2 to anotherDay.date))
                    setTodayHighlight(1)
                    setCourses(listOf(current, anotherDay, sparse))
                    measure(View.MeasureSpec.makeMeasureSpec(Glass.dp(context, 400), View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(Glass.dp(context, 690), View.MeasureSpec.EXACTLY))
                    layout(0, 0, measuredWidth, measuredHeight)
                }
                fun render() = Bitmap.createBitmap(grid.width, grid.height, Bitmap.Config.ARGB_8888)
                    .also { grid.draw(Canvas(it)) }
                fun at(time: String): Bitmap {
                    grid.updateClassHighlight(date.atTime(LocalTime.parse(time)).atZone(zone), animate = false)
                    return render()
                }
                fun edge(bitmap: Bitmap, bounds: RectF) = bitmap.getPixel(bounds.centerX().toInt(), bounds.top.toInt() + 1)
                val card = requireNotNull(grid.courseCardBounds(current))
                val neighbour = requireNotNull(grid.courseCardBounds(anotherDay))
                val before = at("08:15")
                preview = at("08:16")
                val todayX = card.centerX().toInt()
                val headerTone = preview.getPixel(todayX, Glass.dp(context, 2))
                val bodyTone = preview.getPixel(todayX, preview.height - Glass.dp(context, 12))
                if (mode == Configuration.UI_MODE_NIGHT_NO) {
                    assertTrue("浅色今日表头深于今日栏背景",
                        ColorUtils.calculateLuminance(headerTone) < ColorUtils.calculateLuminance(bodyTone))
                    val bottomStroke = card.bottom - .75f * context.resources.displayMetrics.density
                    fun lowerEdge(bitmap: Bitmap) = bitmap.getPixel(card.centerX().toInt(), bottomStroke.toInt())
                    val lightEdge = lowerEdge(preview)
                    assertTrue("浅色高光轮廓须与表格底色清晰区分",
                        ColorUtils.calculateContrast(lightEdge, context.getColor(R.color.app_bg)) >= 3.0)
                    val palette = ThemePalette(context)
                    grid.retheme { palette.color(it, 1f, false, true) }
                    assertNotEquals(lightEdge, lowerEdge(render()))
                    grid.retheme { palette.color(it, 1f, true, false) }
                    assertEquals(lightEdge, lowerEdge(render()))
                } else assertEquals("深色今日表头和表体沿用同一底色", headerTone, bodyTone)
                val betweenPeriods = at("09:02")
                val after = at("09:48")
                assertNotEquals(edge(before, card), edge(preview, card))
                assertEquals(edge(preview, card), edge(betweenPeriods, card))
                assertEquals(edge(before, card), edge(after, card))
                assertEquals(edge(before, neighbour), edge(preview, neighbour))
                assertEquals(before.getPixel(card.centerX().toInt(), card.centerY().toInt()),
                    preview.getPixel(card.centerX().toInt(), card.centerY().toInt()))

                val morning = requireNotNull(grid.courseCardBounds(firstBlock))
                val afternoon = requireNotNull(grid.courseCardBounds(secondBlock))
                val morningClass = at("10:30")
                val gap = at("12:00")
                val afternoonClass = at("14:30")
                assertNotEquals(edge(gap, morning), edge(morningClass, morning))
                assertEquals(edge(gap, afternoon), edge(morningClass, afternoon))
                assertNotEquals(edge(gap, afternoon), edge(afternoonClass, afternoon))
                assertEquals(edge(gap, morning), edge(afternoonClass, morning))
            }
            File(app.getExternalFilesDir(null), "current-class-$name.png").outputStream().use {
                preview.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
        }
    }
}
