package cn.wyu.timetable.ui

import android.app.Dialog
import android.content.Intent
import android.graphics.Bitmap
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.MotionEvent
import android.widget.ListView
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.MainActivity
import cn.wyu.timetable.R
import cn.wyu.timetable.data.AcademicReadRepository
import cn.wyu.timetable.net.SemesterDiscovery
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.ZoneId

@RunWith(AndroidJUnit4::class)
class MoreNavigationTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private lateinit var activity: MainActivity
    private lateinit var more: MorePage
    private val saved = mutableMapOf<String, String>()
    private var ownsAccount = false
    private val fixtureOwner = "more400-ui-fixture"

    @Before fun setUp() {
        main {
            listOf("examCheckedDate", "scheduleCheckedDate").forEach {
                saved[it] = AppCore.prefs.getString(it)
                AppCore.prefs.putString(it, LocalDate.now(ZoneId.of("Asia/Shanghai")).toString())
            }
            saved["themeMode"] = AppCore.prefs.getString("themeMode")
            saved["selectedSemester"] = AppCore.prefs.selectedSemester
            saved["appFontPercent"] = AppCore.prefs.getString("appFontPercent")
            AppCore.prefs.selectedSemester = "202601"
        }
        activity = instrumentation.startActivitySync(Intent(instrumentation.targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
        main {
            (field(activity, "pill") as BottomPillBar).onTab!!(BottomPillBar.Tab.AGENDA)
            more = field(activity, "morePage") as MorePage
        }
        await { settled(more) && activity.hasWindowFocus() }
    }

    @After fun tearDown() = main {
        if (::activity.isInitialized) { GlassDialog.dismissAll(activity); activity.finish() }
        if (ownsAccount) {
            AppCore.db.writableDatabase.delete("account", "username = ?", arrayOf(fixtureOwner))
            AppCore.db.writableDatabase.delete("academic_read_cache", "owner = ?", arrayOf(fixtureOwner))
        }
        saved.forEach { (key, value) -> AppCore.prefs.putString(key, value) }
    }

    @Test fun topDockFitsFourAccessibleTargetsAndIsVisuallySmallerThanTheBottomDock() {
        main {
            val dock = descendants(more).filterIsInstance<MoreTabDock>().single()
            val bottom = field(activity, "pill") as BottomPillBar
            assertTrue(descendants(activity.window.decorView).filterIsInstance<TextView>().any { it.text == "更多" })
            val labels = descendants(dock).filterIsInstance<TextView>()
            assertEquals(MoreTab.entries.map { it.label }, labels.map { it.text.toString() })
            assertTrue((field(dock, "surface") as View).height < bottom.height)
            assertTrue((field(dock, "bead") as View).height < bottom.capsule.height)
            labels.forEach { assertTrue(it.width in dp(44)..dp(60) && it.height >= dp(48)); assertTrue(it.isFocusable) }
            assertTrue(dock.left >= 0 && dock.right <= more.width)
            MoreTab.entries.forEachIndexed { index, tab ->
                val bounds = dock.originFor(tab)!!.boundsIn(dock)!!
                assertEquals("入口跟随实际标签中心", labels[index].x + labels[index].width / 2f, bounds.centerX(), 1f)
            }
        }
    }

    @Test fun bothDockSizesShareTheMaterialReflectionAndThemeParameters() {
        lateinit var top: BottomPillBar
        lateinit var bottom: BottomPillBar
        main {
            top = field(descendants(more).filterIsInstance<MoreTabDock>().single(), "surface") as BottomPillBar
            bottom = field(activity, "pill") as BottomPillBar
            assertEquals(bottom.javaClass, top.javaClass)
            assertEquals(bottom.capsule.foreground.javaClass, top.capsule.foreground.javaClass)
            assertTrue("底座需要有与主导航相同的浮起阴影", top.elevation > 0f)
        }
        for (night in listOf(true, false)) {
            main { AppCore.prefs.themeMode = if (night) "dark" else "light"; activity.applyThemeInPlace(night) }
            await { (field(activity, "themeAnimator") as? android.animation.ValueAnimator)?.isRunning != true }
            main {
                fun optics(view: Any, key: String): Float = com.qmdeve.liquidglass.widget.LiquidGlassView::class.java
                    .getDeclaredField(key).apply { isAccessible = true }.getFloat(view)
                for (key in listOf("tintAlpha", "tintColorRed", "tintColorGreen", "tintColorBlue", "dispersion", "blurRadius"))
                    assertEquals("底座材质 $key", optics(bottom, key), optics(top, key), .0001f)
                for (key in listOf("tintAlpha", "surfaceAlpha", "blurRadius", "dispersion", "refractionHeight", "refractionOffset"))
                    assertEquals("液滴光学 $key", optics(bottom.capsule, key), optics(top.capsule, key), .0001f)
                val source = field(more, "source") as View
                assertEquals("采样包含顶部背景", 0, source.top)
                assertEquals(more.height, source.height)
                val color = (source.background as android.graphics.drawable.ColorDrawable).color
                assertEquals(activity.getColor(R.color.app_bg), color)
            }
            screenshot(if (night) "more400-dock-dark" else "more400-dock-light")
        }
    }

    @Test fun realTouchesSelectAllFourTabsAndCancelledDraggingReturnsToTheSameEntry() {
        lateinit var dock: MoreTabDock
        main { dock = descendants(more).filterIsInstance<MoreTabDock>().single() }
        for (tab in MoreTab.entries) {
            touchDock(dock, tab.ordinal, tab.ordinal)
            await { selected() == tab && activePage()?.let(::settled) == true }
        }
        touchDock(dock, 0, 0)
        await { selected() == MoreTab.AGENDA && settled(more.agenda) }
        touchDock(dock, 0, MoreTab.entries.lastIndex, cancel = true)
        await {
            val surface = field(dock, "surface") as BottomPillBar
            val bead = field(dock, "bead") as View
            val expected = dock.originFor(MoreTab.AGENDA)!!.boundsIn(dock)!!
            selected() == MoreTab.AGENDA && kotlin.math.abs(bead.translationX - expected.left) < 1f &&
                kotlin.math.abs(surface.scaleX - 1f) < .002f
        }
        touchDock(dock, 0, MoreTab.entries.lastIndex)
        await { selected() == MoreTab.FITNESS && activePage()?.let(::settled) == true }
    }

    private fun touchDock(dock: MoreTabDock, from: Int, to: Int, cancel: Boolean = false) {
        await { activity.hasWindowFocus() && dock.isShown && settled(more) }
        var x0 = 0f; var x1 = 0f; var y = 0f
        main {
            val pos = IntArray(2); dock.getLocationOnScreen(pos)
            x0 = pos[0] + (from + .5f) * dock.width / MoreTab.entries.size
            x1 = pos[0] + (to + .5f) * dock.width / MoreTab.entries.size
            y = pos[1] + dock.height / 2f
        }
        val down = SystemClock.uptimeMillis()
        fun send(action: Int, x: Float) {
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0)
            instrumentation.sendPointerSync(event); event.recycle()
        }
        send(MotionEvent.ACTION_DOWN, x0)
        if (from != to) for (step in 1..8) { SystemClock.sleep(16); send(MotionEvent.ACTION_MOVE, x0 + (x1 - x0) * step / 8f) }
        send(if (cancel) MotionEvent.ACTION_CANCEL else MotionEvent.ACTION_UP, x1)
    }

    @Test fun repeatedSwitchesCachePagesAndPauseTheHiddenAgendaTimer() {
        for (round in 0..2) for (tab in MoreTab.entries) {
            select(tab)
            await { selected() == tab && activePage()?.let(::settled) == true }
            main {
                val host = field(more, "host") as ViewGroup
                assertEquals(1, (0 until host.childCount).count { host.getChildAt(it).visibility == View.VISIBLE })
                assertEquals(tab == MoreTab.AGENDA, field(more.agenda, "running"))
                assertTrue(host.childCount <= 5)
            }
        }
        select(MoreTab.AGENDA)
        await { settled(more.agenda) }
    }

    @Test fun gradesKeepZeroAndTextScoresFilterLocallyAndRecycleLongLists() {
        seedReadCache()
        select(MoreTab.GRADES)
        val page = records(MoreTab.GRADES)
        await { list(page).adapter.count == 61 && settled(page) }
        chooseGradeSemester(page, "")
        await { list(page).adapter.count == 122 }
        main { assertTrue(list(page).childCount < 20); list(page).setSelection(list(page).adapter.count - 1) }
        await { texts(page).contains("0") }
        main { list(page).setSelection(0) }
        await { list(page).firstVisiblePosition == 0 }
        screenshot("more400-grades")
        chooseGradeSemester(page, "202502")
        await { list(page).adapter.count == 61 }
        select(MoreTab.AGENDA); await { settled(more.agenda) }
        select(MoreTab.GRADES); await { activePage()?.let(::settled) == true }
        main { assertEquals(61, list(page).adapter.count) }
        chooseGradeSemester(page, "")
        await { list(page).adapter.count == 122 }
    }

    @Test fun recreationRestoresTheChildTabAndItsSemesterFilter() {
        seedReadCache(); select(MoreTab.GRADES)
        val page = records(MoreTab.GRADES)
        await { list(page).adapter.count == 61 }
        chooseGradeSemester(page, "202502")
        await { list(page).adapter.count == 61 }
        val original = activity
        main { original.recreate() }
        await {
            ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).filterIsInstance<MainActivity>()
                .firstOrNull { it !== original }?.let { activity = it; true } == true
        }
        main { more = field(activity, "morePage") as MorePage }
        await { selected() == MoreTab.GRADES && descendants(more).filterIsInstance<AcademicRecordPage>()
            .firstOrNull { it.tab == MoreTab.GRADES }?.let { list(it).adapter.count == 61 } == true }
    }

    @Test fun fitnessUsesItsOwnCachedFieldsAndHasNoSemesterSelector() {
        seedReadCache(); select(MoreTab.FITNESS)
        val page = records(MoreTab.FITNESS)
        await { list(page).adapter.count == 1 && settled(page) }
        main {
            assertTrue(texts(page).contains("肺活量")); assertTrue(texts(page).contains("4200"))
            assertTrue(texts(page).contains("身体指标")); assertTrue(texts(page).contains("体能项目"))
            assertTrue(texts(page).contains("良好")); assertTrue(texts(page).contains("评分 85 · 等级 良好"))
            assertTrue(texts(page).containsAll(listOf("身高", "体重", "50米跑", "1000米跑", "立定跳远", "坐位体前屈", "引体向上")))
            assertFalse(descendants(page).any { it.contentDescription?.contains("学期筛选") == true })
        }
        screenshot("more400-fitness")
        main { list(page).scrollListBy(list(page).height) }
        instrumentation.waitForIdleSync()
        main {
            val lastProject = descendants(page).filterIsInstance<TextView>().single { it.text == "引体向上" }
            assertTrue("体测卡片底部项目可以完整滑入正文", lastProject.getGlobalVisibleRect(android.graphics.Rect()))
        }
        screenshot("more400-fitness-bottom")
        main {
            list(page).setSelectionFromTop(0, 0)
            AppCore.prefs.themeMode = "dark"; activity.applyThemeInPlace(true)
        }
        await { (field(activity, "themeAnimator") as? android.animation.ValueAnimator)?.isRunning != true }
        instrumentation.waitForIdleSync()
        screenshot("more400-fitness-dark")
    }

    @Test fun recreationOnSettingsRestoresTheHiddenMoreTabAndAgendaDateWhenOpenedLater() {
        seedReadCache()
        val preview = LocalDate.of(2030, 4, 18)
        main { more.openAgenda(preview) }
        select(MoreTab.GRADES)
        val page = records(MoreTab.GRADES)
        await { list(page).adapter.count == 61 && settled(page) }
        chooseGradeSemester(page, "202502")
        await { list(page).adapter.count == 61 }
        main { (field(activity, "pill") as BottomPillBar).onTab!!(BottomPillBar.Tab.SETTINGS) }
        await { (field(activity, "settingsPage") as? View)?.let(::settled) == true }
        val original = activity
        main { original.recreate() }
        await { ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).filterIsInstance<MainActivity>()
            .firstOrNull { it !== original }?.let { activity = it; true } == true }
        main {
            assertEquals(BottomPillBar.Tab.SETTINGS, field(activity, "tab"))
            (field(activity, "pill") as BottomPillBar).onTab!!(BottomPillBar.Tab.AGENDA)
            more = field(activity, "morePage") as MorePage
        }
        await { selected() == MoreTab.GRADES && recordsOrNull(MoreTab.GRADES)?.let { list(it).adapter.count == 61 } == true }
        select(MoreTab.AGENDA)
        await { settled(more.agenda) }
        main { assertEquals(preview, more.agenda.selectedDate()) }
    }

    @Test fun accountRemovalClearsPreviouslyDisplayedGrades() {
        seedReadCache(); select(MoreTab.GRADES)
        val page = records(MoreTab.GRADES)
        await { list(page).adapter.count == 61 }
        main { AppCore.db.writableDatabase.delete("account", "username = ?", arrayOf(fixtureOwner)); page.resume() }
        await { list(page).adapter.count == 0 && texts(page).any { it.contains("请先在设置中登录") } }
    }

    @Test fun defaultGradeSemesterTracksTheTimetableAndManualAllScopeIsRetained() {
        seedReadCache(); select(MoreTab.GRADES)
        val page = records(MoreTab.GRADES)
        await { list(page).adapter.count == 61 && settled(page) }
        main {
            assertNull(field(page, "selectedSemester"))
            assertTrue(gradeRows(page).all { it.semester == "202601" })
            AppCore.prefs.selectedSemester = "202502"; page.resume()
        }
        await { gradeRows(page).all { it.semester == "202502" } }
        chooseGradeSemester(page, "")
        await { list(page).adapter.count == 122 }
        main { AppCore.prefs.selectedSemester = "202601"; page.resume() }
        await { list(page).adapter.count == 122 }
        main { assertEquals("", field(page, "selectedSemester")) }
        chooseGradeSemester(page, null)
        await { list(page).adapter.count == 61 && gradeRows(page).all { it.semester == "202601" } }
        main { assertNull(field(page, "selectedSemester")) }
    }

    @Test fun gradeMenuAppliesAllFourSortOrdersWithoutTurningUnknownsIntoZero() {
        seedReadCache(); select(MoreTab.GRADES)
        val page = records(MoreTab.GRADES)
        await { list(page).adapter.count == 61 && settled(page) }
        chooseGradeSemester(page, "")
        await { list(page).adapter.count == 122 }
        chooseSort(page, "成绩从低到高")
        await { gradeRows(page).first().name == "数据结构" }
        main { assertTrue(texts(page).contains("总评成绩")); assertTrue(texts(page).contains("学分")); assertTrue(texts(page).contains("绩点")) }
        chooseSort(page, "名称正序")
        lateinit var names: List<String>
        main { names = gradeRows(page).map { it.name } }
        chooseSort(page, "名称倒序")
        await { gradeRows(page).map { it.name } == names.reversed() }
        chooseSort(page, "成绩从高到低")
        await { gradeRows(page).last().name == "数据结构" }
        main { assertTrue(gradeRows(page).any { it.score == "优秀" }) }
        screenshot("more400-grades-rich")
    }

    @Test fun allThreeReadTabsUseTheTodayStyleIconButtonOnTheBottomDockBaseline() {
        main { assumeTrue(AppCore.account.get() == null) }
        val bottom = field(activity, "pill") as View
        for (tab in MoreTab.entries.drop(1)) {
            select(tab)
            await { selected() == tab && activePage()?.let(::settled) == true }
            main {
                val refresh = descendants(activePage()!!).filterIsInstance<DockRefreshButton>().single()
                assertEquals(dp(60), refresh.width); assertEquals(dp(60), refresh.height)
                val pos = IntArray(2); refresh.getLocationOnScreen(pos)
                val dockPos = IntArray(2); bottom.getLocationOnScreen(dockPos)
                assertEquals("${tab.label}刷新按钮基线", dockPos[1] + bottom.height / 2f, pos[1] + refresh.height / 2f, 1f)
                assertTrue(descendants(refresh).none { it is TextView })
                val button = descendants(refresh).single { it.contentDescription == "刷新${tab.label}" }
                assertTrue(button.isFocusable)
            }
        }
    }

    @Test fun childWindowsExpandFromAndReturnToTheirActualTopEntriesWithoutHostClipping() {
        val host = field(more, "host") as ViewGroup
        val dock = descendants(more).filterIsInstance<MoreTabDock>().single()
        main { assertFalse(host.clipChildren); assertFalse((field(more, "source") as ViewGroup).clipChildren) }
        for (tab in MoreTab.entries.drop(1)) {
            val opening = mutableListOf<android.graphics.RectF>()
            val closing = mutableListOf<android.graphics.RectF>()
            var returning = false
            val observer = android.view.ViewTreeObserver.OnPreDrawListener {
                entryView(tab)?.takeIf { it.visibility == View.VISIBLE && it.alpha > .003f }?.let {
                    assertEquals(it.scaleX, it.scaleY, .0001f)
                    (if (returning) closing else opening).add(it.surfaceBounds())
                }
                true
            }
            main { host.viewTreeObserver.addOnPreDrawListener(observer) }
            try {
                select(tab)
                await { selected() == tab && entryView(tab)?.let(::settled) == true }
                lateinit var origin: android.graphics.RectF
                main {
                    origin = dock.originFor(tab)!!.boundsIn(host)!!
                    assertTrue("$tab 确实从小尺寸展开", opening.any { it.width() < host.width * .5f })
                    assertTrue("$tab 从顶部实际入口进入", opening.first().centerY() < dp(100))
                    returning = true
                }
                select(MoreTab.AGENDA)
                await { entryView(tab)?.visibility == View.INVISIBLE && settled(more.agenda) }
                main {
                    assertTrue("$tab 收回有连续缩放", closing.any { it.width() < host.width * .5f })
                    assertEquals(origin.centerX(), closing.last().centerX(), dp(16).toFloat())
                    assertEquals(origin.centerY(), closing.last().centerY(), dp(16).toFloat())
                }
            } finally { main { host.viewTreeObserver.removeOnPreDrawListener(observer) } }
        }
    }

    @Test fun semesterChipLeavesItsSurroundingBlankSpaceNonClickableAndShowsOnlySemesterNames() {
        seedReadCache(); select(MoreTab.GRADES)
        val page = records(MoreTab.GRADES)
        await { list(page).adapter.count == 61 && settled(page) && activity.hasWindowFocus() }
        lateinit var chip: View
        var blankX = 0f; var blankY = 0f
        main {
            chip = descendants(page).single { it.contentDescription?.startsWith("成绩学期筛选") == true }
            val holder = chip.parent as ViewGroup
            assertTrue("学期入口不再扩展到右侧空白", holder.width - chip.width >= dp(8))
            assertEquals("筛选胶囊保持紧凑高度", dp(36), chip.height)
            assertFalse(texts(page).any { "跟随" in it })
            val pos = IntArray(2); holder.getLocationOnScreen(pos)
            blankX = pos[0] + holder.width - dp(4).toFloat(); blankY = pos[1] + holder.height / 2f
        }
        val down = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, blankX, blankY, 0)
            instrumentation.sendPointerSync(event); event.recycle()
        }
        instrumentation.waitForIdleSync()
        main { assertTrue("空白处不会打开学期选择", dialogs().isEmpty()) }
        main { AppCore.prefs.themeMode = "dark"; activity.applyThemeInPlace(true) }
        await { (field(activity, "themeAnimator") as? android.animation.ValueAnimator)?.isRunning != true }
        val idle = instrumentation.uiAutomation.takeScreenshot()!!
        val bounds = android.graphics.Rect()
        main { chip.getGlobalVisibleRect(bounds) }
        val pressAt = SystemClock.uptimeMillis()
        fun pointer(action: Int, dy: Float = 0f) {
            val event = MotionEvent.obtain(pressAt, SystemClock.uptimeMillis(), action,
                bounds.exactCenterX(), bounds.exactCenterY() + dy, 0)
            instrumentation.sendPointerSync(event); event.recycle()
        }
        pointer(MotionEvent.ACTION_DOWN)
        try {
            await { chip.scaleY > 1.015f }
            val pressed = instrumentation.uiAutomation.takeScreenshot()!!
            try {
                java.io.File(activity.getExternalFilesDir(null), "filter-idle.png").outputStream().use { idle.compress(Bitmap.CompressFormat.PNG, 100, it) }
                java.io.File(activity.getExternalFilesDir(null), "filter-pressed.png").outputStream().use { pressed.compress(Bitmap.CompressFormat.PNG, 100, it) }
                java.io.File(activity.getExternalFilesDir(null), "filter-bounds.txt").writeText(bounds.toString())
                val y = bounds.top - 1
                val samples = (bounds.left + bounds.width() / 3)..(bounds.right - bounds.width() / 3)
                assertTrue("按压放大的上缘应真实画出，不能被行高平切", samples.any { x ->
                    val before = idle.getPixel(x, y); val after = pressed.getPixel(x, y)
                    kotlin.math.abs(android.graphics.Color.red(after) - android.graphics.Color.red(before)) +
                        kotlin.math.abs(android.graphics.Color.green(after) - android.graphics.Color.green(before)) +
                        kotlin.math.abs(android.graphics.Color.blue(after) - android.graphics.Color.blue(before)) > 5
                })
            } finally { pressed.recycle() }
            for (dy in listOf(-dp(120).toFloat(), dp(120).toFloat())) {
                pointer(MotionEvent.ACTION_MOVE, dy)
                main {
                    val slot = chip.parent as ViewGroup
                    val actual = android.graphics.RectF(0f, 0f, chip.width.toFloat(), chip.height.toFloat())
                    chip.matrix.mapRect(actual); actual.offset(chip.left.toFloat(), chip.top.toFloat())
                    assertTrue("上拉或下拉时按钮不能越过专属槽位遮挡其他内容：$actual",
                        actual.left >= 0f && actual.top >= 0f && actual.right <= slot.width && actual.bottom <= slot.height)
                }
            }
        } finally { idle.recycle(); pointer(MotionEvent.ACTION_CANCEL) }
        await { kotlin.math.abs(chip.scaleY - 1f) < .002f }
        main { chip.performClick() }
        await { dialogs().isNotEmpty() }
        main { assertFalse(texts(dialogs().last().window!!.decorView).any { "跟随" in it }) }
    }

    @Test fun scrollingExamGradeAndFitnessListsCannotPaintOverTheirHeaders() {
        seedReadCache()
        val manualIds = mutableListOf<Long>()
        main {
            val fitness = JSONArray()
            for (i in 0 until 20) fitness.put(JSONObject().put("xnmc", "体测样例 $i").put("zcj", 88).put("fhl", 4200).put("bmi", 20.3))
            AcademicReadRepository(AppCore.db).put(fixtureOwner, "FITNESS",
                JSONObject().put("total", fitness.length()).put("rows", fitness).put("columns", JSONObject()).toString())
            for (i in 0 until 12) manualIds += AppCore.agendaTasks.save(cn.wyu.timetable.data.ManualAgenda(
                title = "边界检查考试 $i", date = LocalDate.of(2026, 11, 13).plusDays(i.toLong()).toString(),
                startTime = "09:00", endTime = "11:00", tags = listOf("考试")))
        }
        try {
            for (tab in listOf(MoreTab.EXAMS, MoreTab.GRADES, MoreTab.FITNESS)) {
                select(tab)
                val page = records(tab)
                await { settled(page) && list(page).adapter.count >= 10 && field(page, "loading") == false }
                main { list(page).setSelection(0) }
                await { list(page).firstVisiblePosition == 0 && list(page).alpha == 1f }
                instrumentation.waitForIdleSync()
                val header = android.graphics.Rect()
                main {
                    val top = IntArray(2); page.getLocationOnScreen(top)
                    val listTop = IntArray(2); (field(page, "listViewport") as View).getLocationOnScreen(listTop)
                    header.set(top[0] + dp(4), top[1], top[0] + page.width - dp(4), listTop[1] - 1)
                }
                val baseline = instrumentation.uiAutomation.takeScreenshot()!!
                fun assertHeaderUnchanged(phase: String) {
                    val current = instrumentation.uiAutomation.takeScreenshot()!!
                    try {
                        java.io.File(activity.getExternalFilesDir(null), "more400-$tab-$phase.png").outputStream().use {
                            current.compress(Bitmap.CompressFormat.PNG, 100, it)
                        }
                        var changed = 0
                        for (y in header.top until header.bottom step 3) for (x in header.left until header.right step 3) {
                            val a = baseline.getPixel(x, y); val b = current.getPixel(x, y)
                            val delta = kotlin.math.abs(android.graphics.Color.red(a) - android.graphics.Color.red(b)) +
                                kotlin.math.abs(android.graphics.Color.green(a) - android.graphics.Color.green(b)) +
                                kotlin.math.abs(android.graphics.Color.blue(a) - android.graphics.Color.blue(b))
                            if (delta > 8) changed++
                        }
                        assertTrue("$tab $phase 时列表不能盖住标题、统计或筛选文字，变化像素=$changed", changed <= 4)
                    } finally { current.recycle() }
                }
                try {
                    main { list(page).smoothScrollBy(dp(650), 400) }
                    SystemClock.sleep(120)
                    assertHeaderUnchanged("scrolling")
                    await { list(page).firstVisiblePosition > 0 }
                    SystemClock.sleep(450)
                    assertHeaderUnchanged("scrolled")
                    select(MoreTab.AGENDA); await { settled(more.agenda) }
                    select(tab); await { settled(page) }
                    assertHeaderUnchanged("returned")
                } finally { baseline.recycle() }
            }
        } finally { main { manualIds.forEach(AppCore.agendaTasks::delete) } }
    }

    @Test fun changingToASemesterWithoutGradesShowsAnEmptyState() {
        seedReadCache(); select(MoreTab.GRADES)
        val page = records(MoreTab.GRADES)
        await { list(page).adapter.count == 61 && field(page, "loading") == false }
        main { AppCore.prefs.selectedSemester = "202701"; page.resume() }
        await { list(page).adapter.count == 0 && field(page, "loading") == false }
        main { assertTrue((field(page, "status") as TextView).text.contains("暂无成绩")) }
    }

    @Test fun failedGradeRefreshStaysVisibleAfterSortingAndReturningToThePage() {
        seedReadCache(); select(MoreTab.GRADES)
        val page = records(MoreTab.GRADES)
        await { list(page).adapter.count == 61 && settled(page) }
        val cooldown = AppCore.engine.javaClass.getDeclaredField("cooldownUntil").apply { isAccessible = true }
        val previous = cooldown.getLong(AppCore.engine)
        try {
            // 独立模拟器中阻断联网，稳定覆盖失败后的本地阅读行为。
            cooldown.setLong(AppCore.engine, System.currentTimeMillis() + 300_000)
            main { descendants(page).single { it.contentDescription == "刷新成绩" }.performClick() }
            await { field(page, "loading") == false && (field(page, "status") as TextView).text.contains("登录") }
            chooseSort(page, "名称正序")
            main { assertTrue("排序不能擦掉刷新失败提示", (field(page, "status") as TextView).text.contains("登录")) }
            select(MoreTab.AGENDA); await { settled(more.agenda) }
            select(MoreTab.GRADES); await { settled(page) && field(page, "loading") == false }
            main { assertTrue("缓存命中不等于在线刷新成功", (field(page, "status") as TextView).text.contains("登录")) }
        } finally { cooldown.setLong(AppCore.engine, previous) }
    }

    @Test fun semesterAndSortChipsKeepTheirWidthWhileTextAndContentCrossfade() {
        seedReadCache(); select(MoreTab.GRADES)
        val page = records(MoreTab.GRADES)
        await { list(page).adapter.count == 61 && settled(page) && list(page).alpha == 1f }
        lateinit var chip: AcademicFilterChip
        lateinit var sort: AcademicFilterChip
        val widths = mutableListOf<Int>(); val textAlpha = mutableListOf<Float>(); val listAlpha = mutableListOf<Float>()
        main {
            chip = descendants(page).filterIsInstance<AcademicFilterChip>().single { it.contentDescription?.startsWith("成绩学期筛选") == true }
            sort = descendants(page).filterIsInstance<AcademicFilterChip>().single { it.contentDescription?.startsWith("成绩排序") == true }
        }
        val observer = android.view.ViewTreeObserver.OnPreDrawListener {
            widths += chip.width; textAlpha += (field(chip, "label") as View).alpha; listAlpha += list(page).alpha; true
        }
        main { page.viewTreeObserver.addOnPreDrawListener(observer) }
        try {
            chooseGradeSemester(page, ""); chooseSort(page, "名称倒序")
            main {
                assertEquals(dp(216), chip.width); assertEquals(dp(92), sort.width)
                assertTrue("切换短学期名称时按钮长度保持不变", widths.isNotEmpty() && widths.all { it == dp(216) })
                assertTrue("文字有连续透明度过渡", textAlpha.any { it in .01f.. .99f })
                assertTrue("列表更换范围或排序时有过渡", listAlpha.any { it in .01f.. .99f })
            }
        } finally { main { page.viewTreeObserver.removeOnPreDrawListener(observer) } }
    }

    @Test fun settingsNoLongerContainsDataImportOrExportAndMoreHasOnlyFourTabs() {
        main {
            assertEquals(listOf("日程", "考试", "成绩", "体测"), MoreTab.entries.map { it.label })
            (field(activity, "pill") as BottomPillBar).onTab!!(BottomPillBar.Tab.SETTINGS)
        }
        await { (field(activity, "settingsPage") as View).let(::settled) }
        main { assertTrue(texts(field(activity, "settingsPage") as View).none { it in listOf("数据", "导入数据", "导出数据") }) }
    }

    @Test fun filtersOfUnopenedTabsSurviveTwoConsecutiveActivityRecreations() {
        seedReadCache(); select(MoreTab.GRADES)
        val page = records(MoreTab.GRADES)
        await { list(page).adapter.count == 61 && settled(page) }
        chooseGradeSemester(page, "")
        await { list(page).adapter.count == 122 }
        select(MoreTab.AGENDA); await { settled(more.agenda) }
        repeat(2) {
            val original = activity
            main { original.recreate() }
            await {
                ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).filterIsInstance<MainActivity>()
                    .firstOrNull { it !== original }?.let { activity = it; true } == true
            }
            main { more = field(activity, "morePage") as MorePage }
            await { selected() == MoreTab.AGENDA && settled(more) }
        }
        select(MoreTab.GRADES)
        await { recordsOrNull(MoreTab.GRADES)?.let { field(it, "loaded") == true && settled(it) } == true }
        main { assertEquals("中途没有打开的成绩标签仍应保留全部学期", 122, list(recordsOrNull(MoreTab.GRADES)!!).adapter.count) }
    }

    @Test fun unchangedExamSnapshotRecomputesItsPhaseAfterTheClockMoves() {
        main { assumeTrue(AppCore.account.get() == null) }
        val executor = java.util.concurrent.Executors.newSingleThreadExecutor()
        lateinit var page: AcademicRecordPage
        var added = false
        var id = 0L
        fun at(time: String) = java.time.LocalDateTime.parse("2026-11-13T$time").atZone(ZoneId.of("Asia/Shanghai")).toInstant().toEpochMilli()
        var now = at("08:00")
        try {
            main {
                id = AppCore.agendaTasks.save(cn.wyu.timetable.data.ManualAgenda(title = "时钟变化考试", date = "2026-11-13",
                    startTime = "09:00", endTime = "11:00", tags = listOf("考试")))
                page = AcademicRecordPage(activity, MoreTab.EXAMS, executor, {}, {}, {}, { now })
                added = true
                (field(more, "host") as ViewGroup).addView(page, ViewGroup.LayoutParams(-1, -1))
                page.resume()
            }
            await { field(page, "loaded") == true && field(page, "loading") == false }
            fun phase(): cn.wyu.timetable.data.ExamPresentation.Phase? {
                var section: cn.wyu.timetable.data.ExamPresentation.Phase? = null
                for (row in (field(page, "visibleRows") as List<*>).filterNotNull()) {
                    (field(row, "section") as? cn.wyu.timetable.data.ExamPresentation.Phase)?.let { section = it }
                    if (field(row, "title") == "时钟变化考试") return section
                }
                return null
            }
            main { assertEquals(cn.wyu.timetable.data.ExamPresentation.Phase.UPCOMING, phase()); now = at("09:30"); page.invalidateData() }
            await { field(page, "loading") == false }
            main { assertEquals("数据没变也要随时钟进入正在考试", cn.wyu.timetable.data.ExamPresentation.Phase.ACTIVE, phase()); now = at("11:01"); page.invalidateData() }
            await { field(page, "loading") == false }
            main { assertEquals("时钟越过结束时间后应显示已结束", cn.wyu.timetable.data.ExamPresentation.Phase.COMPLETED, phase()) }
        } finally {
            main { if (added) { page.pause(); (page.parent as? ViewGroup)?.removeView(page) }; if (id != 0L) AppCore.agendaTasks.delete(id) }
            executor.shutdownNow()
        }
    }

    private fun gradeRows(page: View): List<cn.wyu.timetable.net.GradeRecord> = list(page).let { list ->
        (0 until list.adapter.count).mapNotNull { field(list.adapter.getItem(it), "grade") as? cn.wyu.timetable.net.GradeRecord }
    }
    private fun chooseSort(page: View, label: String) {
        main { descendants(page).single { it.contentDescription?.startsWith("成绩排序") == true }.performClick() }
        await { dialogs().isNotEmpty() }
        main { descendants(dialogs().last().window!!.decorView).filterIsInstance<TextView>().single { it.text == label }.performClick() }
        await { dialogs().isEmpty() }
        await { field(requireNotNull(field(page, "contentTransition")), "animator") == null && list(page).alpha == 1f &&
            descendants(page).filterIsInstance<AcademicFilterChip>().all { field(it, "textAnimator") == null } }
    }
    private fun entryView(tab: MoreTab): View? {
        val entries = field(more, "entries") as Map<*, *>
        return entries[tab]?.let { field(it, "view") as View }
    }

    @Test fun summaryAndSemesterShareTheTopRowAndSortLivesBesideTheRefreshTime() {
        seedReadCache()
        for (tab in listOf(MoreTab.EXAMS, MoreTab.GRADES)) {
            select(tab)
            val page = records(tab)
            await { settled(page) && field(page, "loading") == false }
            main {
                val summary = field(page, "summary") as TextView
                val filter = field(page, "filter") as View
                val first = android.graphics.Rect(); val second = android.graphics.Rect()
                assertTrue(summary.getGlobalVisibleRect(first)); assertTrue(filter.getGlobalVisibleRect(second))
                assertTrue("学期在统计右侧", first.right <= second.left)
                assertTrue("学期与统计处于同一行", first.top < second.bottom && second.top < first.bottom)
                assertFalse("顶部不再附加页面标题", (field(page, "title") as View).isAttachedToWindow)
                if (tab == MoreTab.GRADES) {
                    val sort = android.graphics.Rect(); (field(page, "sort") as View).getGlobalVisibleRect(sort)
                    assertTrue("排序放在下一行右侧", sort.top >= second.bottom)
                    assertEquals(second.right, sort.right)
                }
            }
            screenshot("more400-compact-${tab.name.lowercase()}")
        }
    }

    @Test fun creatingEditingAndRemovingAManualExamCannotBeLostDuringAnExistingRead() {
        seedReadCache(); select(MoreTab.EXAMS)
        val page = records(MoreTab.EXAMS)
        await { settled(page) && field(page, "loading") == false }
        val executor = field(more, "executor") as java.util.concurrent.ExecutorService
        var id = 0L
        try {
            main {
                page.invalidateData()
                val finishedRead = java.util.concurrent.CountDownLatch(1)
                executor.execute { finishedRead.countDown() }
                assertTrue("先读完旧快照，回填尚在主线程排队", finishedRead.await(4, java.util.concurrent.TimeUnit.SECONDS))
                id = AppCore.agendaTasks.save(cn.wyu.timetable.data.ManualAgenda(title = "及时同步样例", date = "2026-11-14",
                    startTime = "09:00", endTime = "11:00", tags = listOf("考试", "已缓考")))
                more.agenda.onDataChanged?.invoke()
            }
            await { texts(page).contains("及时同步样例") && texts(page).contains("已缓考") && field(page, "loading") == false }
            main {
                val task = AppCore.agendaTasks.find(id)!!
                AppCore.agendaTasks.save(task.copy(title = "改名后的考试", tags = listOf("考试", "补考")))
                more.agenda.onDataChanged?.invoke()
            }
            await { texts(page).contains("改名后的考试") && texts(page).contains("补考") && !texts(page).contains("及时同步样例") }
            main {
                AppCore.agendaTasks.save(AppCore.agendaTasks.find(id)!!.copy(tags = listOf("日程")))
                more.agenda.onDataChanged?.invoke()
            }
            await { !texts(page).contains("改名后的考试") && field(page, "loading") == false }
        } finally { main { if (id != 0L) AppCore.agendaTasks.delete(id) } }
    }

    @Test fun successfulRefreshDatesSurviveFilteringReturningAndAnEmptyExamList() {
        seedReadCache()
        var expected = ""
        main {
            val cache = AcademicReadRepository(AppCore.db)
            cache.put(fixtureOwner, "EXAMS:202601", "{}")
            expected = RefreshTime.text(cache.get(fixtureOwner, "EXAMS:202601")!!.updatedAt)
        }
        select(MoreTab.EXAMS)
        val exams = records(MoreTab.EXAMS)
        await { settled(exams) && field(exams, "loading") == false }
        main { assertEquals(expected, (field(exams, "refreshedAt") as TextView).text.toString()) }
        val cooldown = AppCore.engine.javaClass.getDeclaredField("cooldownUntil").apply { isAccessible = true }
        val oldCooldown = cooldown.getLong(AppCore.engine)
        try {
            cooldown.setLong(AppCore.engine, System.currentTimeMillis() + 300_000)
            main { descendants(exams).single { it.contentDescription == "刷新考试" }.performClick() }
            await { field(exams, "loading") == false && (field(exams, "status") as TextView).text.contains("登录") }
            main { assertEquals("失败不改写最近成功时间", expected, (field(exams, "refreshedAt") as TextView).text.toString()) }
        } finally { cooldown.setLong(AppCore.engine, oldCooldown) }
        select(MoreTab.GRADES)
        val grades = records(MoreTab.GRADES)
        await { list(grades).adapter.count == 61 && settled(grades) }
        val gradeTime = (field(grades, "refreshedAt") as TextView).text.toString()
        chooseGradeSemester(grades, ""); chooseSort(grades, "名称正序")
        main { assertEquals(gradeTime, (field(grades, "refreshedAt") as TextView).text.toString()) }
        select(MoreTab.AGENDA); select(MoreTab.EXAMS)
        await { settled(exams) && field(exams, "loading") == false }
        main { assertEquals(expected, (field(exams, "refreshedAt") as TextView).text.toString()) }
    }

    @Test fun settingsGlassActionsRetainTheirButtonVisibilityAndStableFooterLabels() {
        main { (field(activity, "pill") as BottomPillBar).onTab!!(BottomPillBar.Tab.SETTINGS) }
        val settings = field(activity, "settingsPage") as SettingsPage
        await { settled(settings) }
        main {
            val buttons = descendants(settings).filterIsInstance<android.widget.Button>().filterNot { it is android.widget.CheckBox }
            assertTrue(buttons.isNotEmpty()); assertTrue(buttons.all { it.parent is GlassActionFrame })
            val login = field(settings, "loginButton") as View
            val logout = field(settings, "logoutButton") as View
            assertEquals(login.visibility, (login.parent as View).visibility)
            assertEquals(logout.visibility, (logout.parent as View).visibility)
            assertEquals("检查更新", (field(settings, "checkUpdatesButton") as TextView).text.toString())
            assertEquals("更新日志", (field(settings, "releaseNotesButton") as TextView).text.toString())
        }
        screenshot("more400-settings-glass")
    }

    @Test fun settingsGlassButtonMovesAsAWholeAndTracksHiddenAndDisabledStates() {
        main { (field(activity, "pill") as BottomPillBar).onTab!!(BottomPillBar.Tab.SETTINGS) }
        val settings = field(activity, "settingsPage") as SettingsPage
        val button = field(settings, "loginButton") as View
        val frame = button.parent as GlassActionFrame
        await { settled(settings) && frame.width > 0 && activity.hasWindowFocus() }
        val rect = android.graphics.Rect()
        main { assertTrue(button.getGlobalVisibleRect(rect)) }
        val down = SystemClock.uptimeMillis()
        fun pointer(action: Int, offset: Float = 0f) {
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action,
                rect.exactCenterX() + offset, rect.exactCenterY() + offset, 0)
            event.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
            instrumentation.sendPointerSync(event); event.recycle()
        }
        pointer(MotionEvent.ACTION_DOWN)
        try {
            await { button.isPressed && frame.scaleX > 1.005f }
            Thread.sleep(android.view.ViewConfiguration.getLongPressTimeout().toLong() + 40)
            pointer(MotionEvent.ACTION_MOVE, dp(24).toFloat())
            await { frame.translationY > .5f }
            main { assertTrue("玻璃按钮跟手位移仍受限", frame.translationY <= dp(2).toFloat()) }
            screenshot("more400-settings-glass-held")
        } finally { pointer(MotionEvent.ACTION_CANCEL) }
        await { !button.isPressed && kotlin.math.abs(frame.scaleX - 1f) < .002f && kotlin.math.abs(frame.translationY) < .5f }
        main { button.isEnabled = false }
        await { (field(frame, "material") as View).alpha == .45f }
        main { button.isEnabled = true; (field(settings, "logoutButton") as View).visibility = View.VISIBLE }
        await { ((field(settings, "logoutButton") as View).parent as View).visibility == View.VISIBLE }
        main { (field(settings, "logoutButton") as View).visibility = View.GONE }
        await { ((field(settings, "logoutButton") as View).parent as View).visibility == View.GONE }
        screenshot("more400-settings-glass-recovered")
    }

    @Test fun gradeCardsShowAgendaStyleStatesFromPortalFieldsAndMatchingExams() {
        seedReadCache()
        var previous = emptyList<cn.wyu.timetable.data.Exam>()
        main {
            previous = AppCore.exams.forSemester("202601")
            AppCore.exams.replace("202601", listOf(cn.wyu.timetable.data.Exam("badge-fixture", "202601", "乙课程", "补考",
                "2026-11-14", "09:00", "11:00")))
            AcademicReadRepository(AppCore.db).put(fixtureOwner, "GRADES", """{"total":3,"rows":[
                {"kcmc":"甲课程","xnxqdm":"202601","zcj":80,"ksxzmc":"已缓考"},
                {"kcmc":"乙课程","xnxqdm":"202601","zcj":70},
                {"kcmc":"丙课程","xnxqdm":"202601","zcj":"缓考"}]}""")
        }
        try {
            select(MoreTab.GRADES)
            val page = records(MoreTab.GRADES)
            await { settled(page) && list(page).adapter.count == 3 }
            main { assertTrue((field(page, "summary") as TextView).text.contains("已出成绩 2 门")) }
            for (label in listOf("已缓考", "补考", "缓考")) {
                main {
                    val rows = field(page, "visibleRows") as List<*>
                    val index = rows.indexOfFirst { field(it!!, "examTag") == label }
                    assertTrue("可识别 $label", index >= 0)
                    list(page).setSelection(index)
                }
                await { texts(page).contains(label) }
            }
            screenshot("more400-grade-state-badges")
        } finally { main { AppCore.exams.replace("202601", previous) } }
    }

    private fun seedReadCache() = main {
        assumeTrue("仅在无真实账号的独立模拟器中放入模拟记录", AppCore.account.get() == null)
        AppCore.account.save(fixtureOwner, "界面样例", null, null); ownsAccount = true
        val rows = JSONArray()
        rows.put(JSONObject().put("kcmc", "数据结构").put("zcj", 0).put("xnxqdm", "202601").put("xf", "3").put("cjjd", "0").put("kcflmc", "专业必修"))
        rows.put(JSONObject().put("kcmc", "软件工程").put("zcj", "优秀").put("xnxqdm", "202502").put("xf", "2").put("cjjd", "4.0").put("kcflmc", "专业必修"))
        for (i in 0 until 120) rows.put(JSONObject().put("kcmc", "课程样例 ${i + 1}").put("zcj", 80 + i % 20)
            .put("xnxqdm", if (i % 2 == 0) "202601" else "202502").put("xf", "2").put("cjjd", "4.0").put("kcflmc", "专业必修"))
        val cache = AcademicReadRepository(AppCore.db)
        cache.put(fixtureOwner, "GRADES", JSONObject().put("rows", rows).put("total", rows.length()).toString())
        cache.put(fixtureOwner, "FITNESS", """{"total":1,"rows":[{"xnmc":"2026学年","zcj":88,"dj":"良好",
            "sg":172,"tz":65,"fhl":4200,"bmi":20.3,"fhlScore":85,"fhlGrade":"良好",
            "p50":"7.2","p1000":"4:10","jump":220,"reach":15,"pullups":10}],
            "columns":{"dj":"总评等级","sg":"身高","tz":"体重","fhlScore":"肺活量评分","fhlGrade":"肺活量等级",
            "p50":"50米跑成绩","p1000":"1000米跑成绩","jump":"立定跳远成绩","reach":"坐位体前屈成绩","pullups":"引体向上成绩"}}""")
    }

    private fun chooseGradeSemester(page: View, code: String?) {
        main { descendants(page).single { it.contentDescription?.startsWith("成绩学期筛选") == true }.performClick() }
        await { dialogs().isNotEmpty() }
        main {
            val text = when (code) { null -> SemesterDiscovery.synthesizeLabel(AppCore.prefs.selectedSemester); "" -> "全部学期"; else -> SemesterDiscovery.synthesizeLabel(code) }
            descendants(dialogs().last().window!!.decorView).filterIsInstance<TextView>().single { it.text == text }.performClick()
        }
        await { dialogs().isEmpty() }
        await { field(requireNotNull(field(page, "contentTransition")), "animator") == null && list(page).alpha == 1f &&
            descendants(page).filterIsInstance<AcademicFilterChip>().all { field(it, "textAnimator") == null } }
    }
    private fun screenshot(name: String) {
        val image = instrumentation.uiAutomation.takeScreenshot()!!
        java.io.File(activity.getExternalFilesDir(null), "$name.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }; image.recycle()
    }
    private fun select(tab: MoreTab) = main { descendants(more).filterIsInstance<TextView>().single { it.contentDescription == "更多：${tab.label}" }.performClick() }
    private fun records(tab: MoreTab): AcademicRecordPage { lateinit var page: AcademicRecordPage
        await { descendants(more).filterIsInstance<AcademicRecordPage>().firstOrNull { it.tab == tab }?.let { page = it; true } == true }; return page }
    private fun recordsOrNull(tab: MoreTab) = descendants(more).filterIsInstance<AcademicRecordPage>().firstOrNull { it.tab == tab }
    private fun activePage() = (field(more, "host") as ViewGroup).let { host -> (0 until host.childCount).map(host::getChildAt).lastOrNull { it.visibility == View.VISIBLE } }
    private fun selected() = field(more, "selected") as MoreTab
    private fun list(page: View) = descendants(page).filterIsInstance<ListView>().single()
    private fun texts(view: View) = descendants(view).filterIsInstance<TextView>().map { it.text.toString() }
    private fun descendants(view: View): List<View> = listOf(view) + if (view is ViewGroup) (0 until view.childCount).flatMap { descendants(view.getChildAt(it)) } else emptyList()
    private fun settled(view: View) = view.width > 0 && view.alpha == 1f && view.clipBounds == null
    private fun dialogs(): List<Dialog> { @Suppress("UNCHECKED_CAST") val refs = field(GlassDialog, "openDialogs") as List<java.lang.ref.WeakReference<Dialog>>; return refs.mapNotNull { it.get()?.takeIf(Dialog::isShowing) } }
    private fun dp(value: Int) = Glass.dp(activity, value)
    private fun field(value: Any, name: String) = value.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(value)
    private fun main(block: () -> Unit) = instrumentation.runOnMainSync(block)
    private fun await(check: () -> Boolean) { val end = SystemClock.uptimeMillis() + 12_000
        while (SystemClock.uptimeMillis() < end) { var done = false; main { done = check() }; if (done) return; Thread.sleep(25) }; fail("更多页面等待超时") }
}
