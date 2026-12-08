package cn.wyu.timetable.ui

import android.animation.ValueAnimator
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.MainActivity
import cn.wyu.timetable.data.DaySwapPlan
import cn.wyu.timetable.data.PrefsRepository
import cn.wyu.timetable.data.SemesterInfo
import cn.wyu.timetable.data.StoredCourse
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import cn.wyu.timetable.ui.timetable.TimetablePage
import cn.wyu.timetable.ui.timetable.WeekPager
import cn.wyu.timetable.ui.agenda.AgendaPage

@RunWith(AndroidJUnit4::class)
class TimetableLessonCountTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val semester = "lesson-count-${UUID.randomUUID()}"
    private val otherSemester = "$semester-next"
    private val dateSemester = "$semester-date-column"
    private val today = LocalDate.now(ZoneId.of("Asia/Shanghai"))
    private val monday = today.minusDays((today.dayOfWeek.value - 1).toLong())
    private val saved = mutableMapOf<String, String>()
    private lateinit var swaps: DaySwapPlan
    private lateinit var scenario: ActivityScenario<MainActivity>
    private lateinit var activity: MainActivity
    private lateinit var page: TimetablePage
    private var manualId = 0L
    private val pager get() = field(page, "pager") as WeekPager
    private val count get() = field(page, "lessonCount") as TextView

    @Before fun setUp() {
        main {
            // 清理此前中断的本组测试留下的专用学期，不触及真实学期。
            AppCore.db.writableDatabase.delete("courses", "semester LIKE ?", arrayOf("lesson-count-%"))
            listOf("selectedSemester", "examCheckedDate", "scheduleCheckedDate", "themeMode", "appFontPercent").forEach {
                saved[it] = AppCore.prefs.getString(it)
            }
            listOf("examCheckedDate", "scheduleCheckedDate").forEach { AppCore.prefs.putString(it, today.toString()) }
            AppCore.prefs.selectedSemester = semester
            AppCore.prefs.appFontPercent = 100
            AppCore.prefs.setLastWeek(semester, 1)
            swaps = AppCore.daySwaps.load()
            AppCore.courses.upsertSemester(SemesterInfo(semester, "每周课时统计", true, 3, 0))
            AppCore.courses.upsertSemester(SemesterInfo(otherSemester, "另一学期课表", true, 1, 0))
            AppCore.courses.saveWeekDates(otherSemester, 1,
                (1..7).map { it to monday.plusDays((it - 1).toLong()).toString() })
            AppCore.courses.insert(StoredCourse(semester = otherSemester, week = 1, dayOfWeek = 1,
                periodStart = 1, periodEnd = 6, periods = (1..6).toSet(), name = "其他学期六节", date = monday.toString()))
            for (week in 1..3) AppCore.courses.saveWeekDates(semester, week,
                (1..7).map { it to monday.plusWeeks((week - 1).toLong()).plusDays((it - 1).toLong()).toString() })
            insert(1, 1, setOf(1, 2), "连续两节")
            insert(1, 1, setOf(1, 2), "冲突候选不重复计数")
            insert(1, 2, setOf(1, 3, 5), "稀疏三节")
            insert(1, 3, setOf(7, 8), "已删除课程", deleted = true)
            manualId = insert(1, 5, setOf(2, 3, 4), "手动三节", manual = true)
            insert(2, 1, setOf(1, 2, 3, 4), "下周四节")
            insert(2, 3, setOf(7, 8), "下周两节")
        }
        scenario = ActivityScenario.launch(MainActivity::class.java)
        scenario.onActivity { activity = it; page = field(it, "timetablePage") as TimetablePage }
        awaitCount(5)
    }

    @After fun tearDown() {
        if (::scenario.isInitialized) scenario.close()
        main {
            if (::swaps.isInitialized) AppCore.daySwaps.save(swaps)
            listOf(semester, otherSemester, dateSemester).forEach {
                AppCore.courses.deleteSemesterCourses(it)
                AppCore.db.writableDatabase.delete("week_dates", "semester = ?", arrayOf(it))
                AppCore.db.writableDatabase.delete("app_prefs", "key = ?", arrayOf("lastWeek:$it"))
            }
            AppCore.courses.deleteSemesters(listOf(semester, otherSemester, dateSemester))
            saved.forEach { (key, value) -> AppCore.prefs.putString(key, value) }
            cn.wyu.timetable.TimetableApplication.applyTheme(AppCore.prefs.themeMode)
            AgendaPage.discardPrewarm()
        }
    }

    @Test fun swipingCountsContiguousLessonsAndReturningToThisWeekRestoresItsCount() {
        main {
            assertEquals("连堂计一节、稀疏节次分别计数，排除删除与冲突候选", 5, pager.currentGrid.lessonCount)
            val date = field(page, "dateLine") as TextView
            val dateBounds = Rect().also { date.getGlobalVisibleRect(it) }
            val countBounds = Rect().also { count.getGlobalVisibleRect(it) }
            assertTrue("统计在日期同一行右侧", kotlin.math.abs(dateBounds.top - countBounds.top) <= Glass.dp(activity, 1))
            assertTrue(countBounds.left > dateBounds.right)
        }
        swipeNext()
        awaitCount(2, week = 2)
        swipeNext()
        awaitCount(0, week = 3)
        main { (field(page, "fab") as View).performClick() }
        awaitCount(5, week = 1)
    }

    @Test fun dateHighlightTransitionsAndDoesNotReplayOnAHiddenGrid() {
        org.junit.Assume.assumeTrue(android.animation.ValueAnimator.areAnimatorsEnabled())
        val grid = pager.currentGrid
        val frames = mutableListOf<Float>()
        val observer = ViewTreeObserver.OnPreDrawListener {
            frames += field(grid, "todayProgress") as Float
            true
        }
        try {
            main {
                grid.setTodayHighlight(1)
                grid.viewTreeObserver.addOnPreDrawListener(observer)
                grid.setTodayHighlight(2, animate = true)
            }
            await { frames.any { it in .05f.. .95f } && field(grid, "todayProgress") == 1f }
            main {
                assertEquals(1, field(page, "displayedWeek"))
                grid.visibility = View.INVISIBLE
                grid.setTodayHighlight(3, animate = true)
                assertEquals(3, field(grid, "todayColumn"))
                assertEquals(1f, field(grid, "todayProgress") as Float, 0f)
                grid.visibility = View.VISIBLE
            }
        } finally {
            main { grid.viewTreeObserver.removeOnPreDrawListener(observer); grid.visibility = View.VISIBLE }
        }
    }

    @Test fun continuousBlocksAndSingleSectionsEachCountOnce() {
        main {
            insert(3, 1, setOf(1, 2, 3, 4), "四小节连堂")
            insert(3, 2, setOf(3), "单独一小节")
            insert(3, 3, setOf(1, 3, 4, 6), "三段不连续课次")
            insert(3, 4, setOf(1), "相邻的第一门")
            insert(3, 4, setOf(2), "相邻的另一门")
        }
        chooseWeek(3)
        awaitCount(7, week = 3)
        var originalWidth = 0
        main {
            assertEquals("连堂一节、独立一节、稀疏三节、相邻不同课程两节", 7, pager.currentGrid.lessonCount)
            originalWidth = count.width
            insert(3, 6, setOf(1, 3, 5), "另外三段课程", manual = true)
            page.refresh(recenter = false)
        }
        awaitCount(10, week = 3)
        main { assertEquals("一位与两位课次切换不挤动统计", originalWidth, count.width) }
    }

    @Test fun changingWeeksAndReturningNeverLeaveTheStatisticTransparent() = traceCountVisibility {
        swipeNext()
        awaitCount(2, week = 2)
        main { (field(page, "fab") as View).performClick() }
        awaitCount(5, week = 1)
    }

    @Test fun rapidWeekChoicesKeepTheCurrentFadeAndEndAtTheLatestCount() = traceCountVisibility {
        chooseWeek(2)
        await { count.alpha > .05f && count.alpha < .9f }
        chooseWeek(3)
        awaitCount(0, week = 3)
        chooseWeek(1)
        awaitCount(5, week = 1)
        main { page.refresh(recenter = false) }
        SystemClock.sleep(240)
        awaitCount(5, week = 1)
    }

    @Test fun actualPixelsKeepUnchangedWordsAtTheSameBrightnessDuringTheFade() {
        val trace = InstrumentationRegistry.getArguments().getString("countTracePrefix", "count")
        for (path in listOf("swipe", "week", "semester")) for (night in listOf(false, true)) {
            main { activity.applyThemeInPlace(night) }
            awaitCount(5, week = 1)
            fun capture(stage: String): Pair<Bitmap, Rect> {
                await { field(activity, "themeAnimator") == null && field(page, "switchAnimator") == null && !count.isLayoutRequested }
                val committed = java.util.concurrent.CountDownLatch(1)
                main { page.viewTreeObserver.registerFrameCommitCallback { committed.countDown() }; page.invalidate() }
                assertTrue("实际截图前显示帧已提交", committed.await(3, java.util.concurrent.TimeUnit.SECONDS))
                instrumentation.uiAutomation.waitForIdle(100, 3_000)
                val image = requireNotNull(instrumentation.uiAutomation.takeScreenshot())
                val bounds = Rect()
                main { assertTrue((field(page, "lessonCountPrefix") as View).getGlobalVisibleRect(bounds)) }
                java.io.File(activity.getExternalFilesDir(null), "$trace-pulse-$path-$night-$stage.png")
                    .outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
                return image to bounds
            }
            val (before, beforeBounds) = capture("before")
            val frozen = java.util.concurrent.CountDownLatch(1)
            var animation: ValueAnimator? = null
            val listener = object : ViewTreeObserver.OnPreDrawListener {
                override fun onPreDraw(): Boolean {
                    val current = field(page, "lessonCountAnimator") as? ValueAnimator ?: return true
                    animation = current
                    current.pause()
                    current.setCurrentFraction(.5f)
                    page.viewTreeObserver.removeOnPreDrawListener(this)
                    frozen.countDown()
                    return true
                }
            }
            var middle: Bitmap? = null
            main { page.viewTreeObserver.addOnPreDrawListener(listener) }
            try {
                when (path) {
                    "swipe" -> swipeNext()
                    "week" -> chooseWeek(2)
                    else -> main { page.selectSemester(otherSemester) }
                }
                assertTrue("必须截到真实的动画中间帧", frozen.await(3, java.util.concurrent.TimeUnit.SECONDS))
                val (image, bounds) = capture("middle")
                middle = image
                val prefixWidth = minOf(beforeBounds.width(), bounds.width())
                val background = before.getPixel(beforeBounds.left, beforeBounds.top)
                fun difference(a: Int, b: Int) = kotlin.math.abs(Color.red(a) - Color.red(b)) +
                    kotlin.math.abs(Color.green(a) - Color.green(b)) + kotlin.math.abs(Color.blue(a) - Color.blue(b))
                var sum = 0L; var samples = 0
                for (y in 0 until minOf(beforeBounds.height(), bounds.height())) for (x in 0 until prefixWidth) {
                    val expected = before.getPixel(beforeBounds.left + x, beforeBounds.top + y)
                    if (difference(expected, background) > 60) {
                        sum += difference(expected, image.getPixel(bounds.left + x, bounds.top + y))
                        samples++
                    }
                }
                assertTrue("必须包含共字的真实笔画像素", samples > 20)
                val delta = sum.toDouble() / samples / 3
                println("统计实际像素 path=$path night=$night 样本=$samples 平均色差=$delta")
                assertTrue("不变文字的亮度不能在过渡中下降：$delta", delta <= 4.0)
            } finally {
                main { page.viewTreeObserver.removeOnPreDrawListener(listener); animation?.end() }
                before.recycle(); middle?.recycle()
            }
            awaitCount(if (path == "semester") 1 else 2, week = if (path == "semester") 1 else 2)
            if (path == "semester") main { page.selectSemester(semester) } else chooseWeek(1)
            awaitCount(5, week = 1)
        }
    }

    @Test fun localEditsAndCrossWeekDateSwapsUpdateTheVisibleWeekWithoutChangingSourceRows() {
        var originalWidth = 0
        main { originalWidth = count.width }
        main {
            AppCore.daySwaps.save(requireNotNull(swaps.add(monday.plusDays(1).toString(), monday.plusWeeks(1).toString())))
            page.refresh(recenter = false)
        }
        awaitCount(3)
        main { assertEquals("日期调换后统计槽位宽度保持稳定", originalWidth, count.width) }
        main { assertEquals("日期调换不写回原始课程", 1, AppCore.courses.find(manualId)!!.week) }
        swipeNext()
        awaitCount(4, week = 2)
        main { AppCore.daySwaps.save(swaps); page.refresh(recenter = false) }
        awaitCount(2, week = 2)
        main { (field(page, "fab") as View).performClick() }
        awaitCount(5, week = 1)
        main { AppCore.courses.deleteCourse(manualId); page.refresh(recenter = false) }
        awaitCount(4)
        main { insert(1, 6, setOf(9, 10), "新增连堂", manual = true); page.refresh(recenter = false) }
        awaitCount(5)
    }

    @Test fun countFitsBothThemesAndLargeFontsWithoutCoveringTheSemesterEntry() {
        for (font in listOf(100, PrefsRepository.MAX_FONT_PERCENT)) {
            if (font != 100) {
                main { AppCore.prefs.appFontPercent = font }
                scenario.recreate()
                scenario.onActivity { activity = it; page = field(it, "timetablePage") as TimetablePage }
                awaitCount(5)
            }
            for (night in listOf(false, true)) {
                main { activity.applyThemeInPlace(night) }
                await { field(activity, "themeAnimator") == null && !count.isLayoutRequested }
                main {
                    val date = field(page, "dateLine") as TextView
                    val chip = field(page, "semesterChip") as TextView
                    val hint = field(page, "weekdayHint") as View
                    val weekdayHost = field(page, "weekdayHost") as ViewGroup
                    val weekday = (0 until weekdayHost.childCount).map(weekdayHost::getChildAt)
                        .single { it.getGlobalVisibleRect(Rect()) }
                    val scroll = field(page, "gridScroll") as View
                    fun bounds(view: View) = Rect().also { assertTrue(view.getGlobalVisibleRect(it)) }
                    val rect = bounds(count)
                    assertEquals("统计不能被裁切", count.width, rect.width())
                    assertEquals("整段统计保持单行", 1, count.lineCount)
                    assertFalse("不盖住日期", Rect.intersects(bounds(date), rect))
                    assertFalse("不盖住学期", Rect.intersects(bounds(chip), rect))
                    if (font == 100) assertTrue(kotlin.math.abs(bounds(date).top - rect.top) <= Glass.dp(activity, 1))

                    val hintBounds = bounds(hint)
                    val weekdayBounds = bounds(weekday)
                    assertEquals("表头按实际字号完整显示", weekday.height, weekdayBounds.height())
                    assertEquals("提示与表头紧密衔接", hintBounds.bottom, weekdayBounds.top)
                    assertEquals("表头与网格紧密衔接", weekdayBounds.bottom, bounds(scroll).top)
                    scroll.scrollTo(0, pager.height)
                    assertTrue("网格已滚动", scroll.scrollY > 0)
                    assertEquals("提示位置固定", hintBounds, bounds(hint))
                    assertEquals("表头位置固定", weekdayBounds, bounds(weekday))
                    scroll.scrollTo(0, 0)
                }
                val committed = java.util.concurrent.CountDownLatch(1)
                main { page.viewTreeObserver.registerFrameCommitCallback { committed.countDown() }; page.invalidate() }
                assertTrue("截图前课表布局已提交", committed.await(3, java.util.concurrent.TimeUnit.SECONDS))
                instrumentation.uiAutomation.waitForIdle(100, 3_000)
                val image = requireNotNull(instrumentation.uiAutomation.takeScreenshot())
                java.io.File(activity.getExternalFilesDir(null), "lesson-count-$font-${if (night) "dark" else "light"}.png")
                    .outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
                image.recycle()
            }
        }
    }

    @Test fun shortAndLongDatesKeepTheCountColumnStableAcrossWeekSwitchesAndFontSizes() {
        val short = LocalDate.of(today.year - 1, 1, 1).with(java.time.temporal.TemporalAdjusters.nextOrSame(java.time.DayOfWeek.MONDAY))
        val dates = mapOf(1 to short.minusWeeks(6), 7 to short, 9 to short.plusWeeks(2))
        main {
            AppCore.courses.upsertSemester(SemesterInfo(dateSemester, "日期列宽验收", false, 0, 0))
            dates.forEach { (week, monday) -> AppCore.courses.saveWeekDates(dateSemester, week,
                (1..7).map { it to monday.plusDays((it - 1).toLong()).toString() }) }
            page.selectSemester(dateSemester)
        }
        for (font in listOf(100, PrefsRepository.MAX_FONT_PERCENT)) {
            if (font != 100) {
                main {
                    AppCore.prefs.appFontPercent = font
                    MainActivity::class.java.getDeclaredMethod("applyFontSizeWithTransition")
                        .apply { isAccessible = true }.invoke(activity)
                }
                val transition = field(activity, "fontTransition")!!
                await { (field(transition, "animator") as? ValueAnimator)?.isRunning != true }
            }
            val columns = mutableListOf<Triple<Int, Int, Int>>()
            for (week in listOf(1, 7, 9, 1, 7)) {
                chooseWeek(week)
                val date = dates.getValue(week)
                val label = "%d/%d/%d".format(date.year, date.monthValue, date.dayOfMonth)
                await {
                    val dateLine = field(page, "dateLine") as TextView
                    field(page, "displayedSemester") == dateSemester && field(page, "displayedWeek") == week &&
                        dateLine.text == label && !dateLine.isLayoutRequested && !count.isLayoutRequested &&
                        field(page, "switchAnimator") == null && count.alpha == 1f
                }
                main {
                    val dateLine = field(page, "dateLine") as TextView
                    val first = Rect().also { assertTrue(dateLine.getGlobalVisibleRect(it)) }
                    val second = Rect().also { assertTrue(count.getGlobalVisibleRect(it)) }
                    columns += Triple(first.width(), second.left, second.top - first.top)
                    assertEquals("日期完整显示", 1, dateLine.lineCount)
                    assertTrue("日期不能裁切：font=$font week=$week text=$label textWidth=${dateLine.paint.measureText(label)} visible=$first width=${dateLine.width} textSize=${dateLine.textSize}",
                        dateLine.paint.measureText(label) <= first.width())
                    assertFalse("日期与统计不能重叠", Rect.intersects(first, second))
                }
            }
            println("日期列字号=$font 位置=$columns")
            assertEquals("长短日期的列宽保持一致", 1, columns.map { it.first }.distinct().size)
            assertEquals("统计不随日期长度横移", 1, columns.map { it.second }.distinct().size)
            assertEquals("统计不随日期长度反复换行", 1, columns.map { it.third }.distinct().size)
        }
    }

    /** 在真实预绘制帧上检查可见文字层，旧版单层淡出会在中途接近全透明。 */
    private fun traceCountVisibility(action: () -> Unit) {
        val samples = mutableListOf<Float>()
        val fixedLabelAlphas = mutableListOf<Pair<Float, Float>>()
        val listener = ViewTreeObserver.OnPreDrawListener {
            val parent = count.parent as ViewGroup
            var coverage = 0f
            for (index in 0 until parent.childCount) {
                val label = parent.getChildAt(index) as? TextView ?: continue
                if (label.visibility == View.VISIBLE && label.text.isNotEmpty() && label.text.all(Char::isDigit))
                    coverage += label.alpha * (1f - coverage)
            }
            samples += coverage
            fixedLabelAlphas += (field(page, "lessonCountPrefix") as View).alpha to (field(page, "lessonCountSuffix") as View).alpha
            true
        }
        main { page.viewTreeObserver.addOnPreDrawListener(listener) }
        try { action() } finally { main { page.viewTreeObserver.removeOnPreDrawListener(listener) } }
        assertTrue("必须观察到实际过渡帧：${samples.size}", samples.size >= 6)
        val minimum = samples.min()
        println("周课时统计 ${samples.size} 帧，最低文字覆盖率 $minimum")
        assertTrue("切周过程数字不能短暂消失：$minimum", minimum >= .65f)
        assertTrue("前后缀保持全不透明", fixedLabelAlphas.all { it.first == 1f && it.second == 1f })
    }

    private fun insert(week: Int, day: Int, periods: Set<Int>, name: String, manual: Boolean = false, deleted: Boolean = false): Long =
        AppCore.courses.insert(StoredCourse(semester = semester, week = week, dayOfWeek = day,
            periodStart = periods.min(), periodEnd = periods.max(), periods = periods, name = name,
            date = monday.plusWeeks((week - 1).toLong()).plusDays((day - 1).toLong()).toString(),
            origin = if (manual) StoredCourse.ORIGIN_MANUAL else StoredCourse.ORIGIN_API,
            userState = if (deleted) StoredCourse.STATE_DELETED else StoredCourse.STATE_UNTOUCHED))

    private fun swipeNext() {
        await { !pager.isMoving && activity.hasWindowFocus() }
        var x = 0f; var y = 0f; var width = 0f
        main {
            val location = IntArray(2).also(pager::getLocationOnScreen)
            width = pager.width.toFloat(); x = location[0] + width * .85f
            y = (location[1] + Glass.dp(activity, 70)).toFloat()
        }
        val down = SystemClock.uptimeMillis()
        fun send(action: Int, offset: Float) {
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x + offset, y, 0)
            instrumentation.sendPointerSync(event); event.recycle()
        }
        send(MotionEvent.ACTION_DOWN, 0f)
        for (step in 1..8) { SystemClock.sleep(16); send(MotionEvent.ACTION_MOVE, -width * .7f * step / 8) }
        send(MotionEvent.ACTION_UP, -width * .7f)
    }

    private fun chooseWeek(week: Int) = main {
        TimetablePage::class.java.getDeclaredMethod("setViewed", Int::class.javaPrimitiveType,
            Boolean::class.javaPrimitiveType, Boolean::class.javaPrimitiveType)
            .apply { isAccessible = true }.invoke(page, week, true, true)
    }

    private fun awaitCount(value: Int, week: Int? = null) = await {
        count.text == value.toString() && count.alpha == 1f && count.isShown &&
            count.width > 0 && !count.isLayoutRequested && page.alpha == 1f && (field(page, "column") as View).alpha == 1f &&
            (week == null || field(page, "viewedWeek") == week) && field(page, "lessonCountAnimator") == null
    }
    private fun field(value: Any, name: String): Any? = value.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(value)
    private fun main(block: () -> Unit) = instrumentation.runOnMainSync(block)
    private fun await(check: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + 10_000
        while (SystemClock.uptimeMillis() < end) {
            var done = false; main { done = check() }; if (done) return; Thread.sleep(25)
        }
        fail("周课时统计或布局未更新")
    }
}
