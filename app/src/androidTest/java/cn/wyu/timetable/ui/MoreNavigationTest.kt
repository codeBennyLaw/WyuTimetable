package cn.wyu.timetable.ui

import android.app.Dialog
import android.content.Intent
import android.graphics.Bitmap
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.MotionEvent
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.ListView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.MainActivity
import cn.wyu.timetable.R
import cn.wyu.timetable.data.AcademicReadRepository
import cn.wyu.timetable.net.SemesterDiscovery
import cn.wyu.timetable.data.PrefsRepository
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
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.TimeUnit
import cn.wyu.timetable.ui.timetable.TimetablePage
import cn.wyu.timetable.ui.academic.AcademicCardContent
import cn.wyu.timetable.ui.academic.AcademicCardView
import cn.wyu.timetable.ui.academic.AcademicFilterChip
import cn.wyu.timetable.ui.academic.AcademicRecordPage
import cn.wyu.timetable.ui.academic.DataValueText
import cn.wyu.timetable.ui.academic.FitnessCardView
import cn.wyu.timetable.ui.dialog.CalendarDatePicker
import cn.wyu.timetable.ui.dialog.GlassActionFrame
import cn.wyu.timetable.ui.dialog.GlassDialog
import cn.wyu.timetable.ui.feedback.RefreshFeedback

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
        cn.wyu.timetable.TimetableApplication.applyTheme(AppCore.prefs.themeMode)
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
        await { selected() == MoreTab.CREDITS && activePage()?.let(::settled) == true }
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
        select(MoreTab.EXAMS)
        val page = records(MoreTab.EXAMS)
        await { dataAdapter(page).count == 62 && settled(page) }
        main { assertTrue(texts(page).contains("已结束 · 61 门")) }
        chooseGradeSemester(page, "")
        await { dataAdapter(page).count == 123 }
        main { assertTrue(list(page).childCount < 20); list(page).setSelection(dataAdapter(page).count - 1) }
        await { texts(page).contains("0") }
        main { list(page).setSelection(0) }
        await { list(page).firstVisiblePosition == 0 }
        screenshot("more400-grades")
        chooseGradeSemester(page, "202502")
        await { dataAdapter(page).count == 62 }
        var loadedToken = 0
        var cachedRow: Any? = null
        main {
            loadedToken = field(page, "token") as Int
            cachedRow = dataAdapter(page).getItem(1)
        }
        select(MoreTab.AGENDA); await { settled(more.agenda) }
        select(MoreTab.EXAMS); await { activePage()?.let(::settled) == true }
        main {
            assertEquals(62, dataAdapter(page).count)
            assertEquals("切回考试无需重读数据库", loadedToken, field(page, "token"))
            assertSame(cachedRow, dataAdapter(page).getItem(1))
            page.invalidateData()
        }
        await { field(page, "loading") == false }
        main {
            assertEquals(loadedToken + 1, field(page, "token"))
            assertSame("显式重读也复用内容相同的行", cachedRow, dataAdapter(page).getItem(1))
        }
        chooseGradeSemester(page, "")
        await { dataAdapter(page).count == 123 }
    }

    @Test fun recreationRestoresTheChildTabAndItsSemesterFilter() {
        seedReadCache(); select(MoreTab.EXAMS)
        val page = records(MoreTab.EXAMS)
        await { dataAdapter(page).count == 62 }
        chooseGradeSemester(page, "202502")
        await { dataAdapter(page).count == 62 }
        val original = activity
        main { original.recreate() }
        await {
            ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).filterIsInstance<MainActivity>()
                .firstOrNull { it !== original }?.let { activity = it; true } == true
        }
        main { more = field(activity, "morePage") as MorePage }
        await { selected() == MoreTab.EXAMS && descendants(more).filterIsInstance<AcademicRecordPage>()
            .firstOrNull { it.tab == MoreTab.EXAMS }?.let { dataAdapter(it).count == 62 } == true }
    }

    @Test fun fitnessUsesItsOwnCachedFieldsAndHasNoSemesterSelector() {
        seedReadCache(); select(MoreTab.FITNESS)
        val page = records(MoreTab.FITNESS)
        showFitnessCards(page)
        await { dataAdapter(page).count == 1 && settled(page) }
        main {
            assertTrue(texts(page).contains("肺活量")); assertTrue(texts(page).contains("4200"))
            assertTrue(texts(page).contains("室内项目")); assertTrue(texts(page).contains("室外项目"))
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

    @Test fun fitnessReusesTheLoadedCardsAndAppliesBackgroundSyncBeforeReturning() {
        seedReadCache()
        select(MoreTab.FITNESS)
        val page = records(MoreTab.FITNESS)
        showFitnessCards(page)
        val summary = field(page, "summary") as DataValueText
        await { settled(page) && field(page, "loading") == false && dataAdapter(page).count == 1 }
        val originalToken = field(page, "token") as Int
        val originalRow = dataAdapter(page).getItem(0)
        val originalGraduation = field(page, "fitnessGraduation")
        select(MoreTab.AGENDA); await { settled(more.agenda) }
        select(MoreTab.FITNESS); await { settled(page) }
        main {
            assertEquals(originalToken, field(page, "token"))
            assertSame(originalRow, dataAdapter(page).getItem(0))
            assertNotNull(originalGraduation)
            assertSame(originalGraduation, field(page, "fitnessGraduation"))
        }

        select(MoreTab.AGENDA); await { settled(more.agenda) && !page.isShown }
        main {
            AcademicReadRepository(AppCore.db).put(fixtureOwner, "FITNESS", """{"total":1,
                "rows":[{"xnmc":"2026学年","bzzf":96,"zcj":65,"dj":"及格","bzzfdjmc":"优秀","fhl":4200}]}""")
            AppCore.syncEngine.afterDataChange?.invoke(cn.wyu.timetable.sync.AcademicDataChange(recordKinds = setOf("FITNESS")))
        }
        await { !summary.isTransitioning && field(page, "loading") == false && summary.text.startsWith("已获折算分  16 分") }
        select(MoreTab.FITNESS)
        await { settled(page) && texts(page).contains("96") }
        main {
            assertEquals(originalToken + 1, field(page, "token"))
            val card = descendants(page).filterIsInstance<FitnessCardView>().single()
            assertEquals("优秀", (field(card, "grade") as TextView).text.toString())
            assertFalse(summary.isTransitioning)
        }
    }

    @Test fun recreationOnSettingsRestoresTheHiddenMoreTabAndAgendaDateWhenOpenedLater() {
        seedReadCache()
        val preview = LocalDate.of(2030, 4, 18)
        main { more.openAgenda(preview) }
        select(MoreTab.EXAMS)
        val page = records(MoreTab.EXAMS)
        await { dataAdapter(page).count == 62 && settled(page) }
        chooseGradeSemester(page, "202502")
        await { dataAdapter(page).count == 62 }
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
        await { selected() == MoreTab.EXAMS && recordsOrNull(MoreTab.EXAMS)?.let { dataAdapter(it).count == 62 } == true }
        select(MoreTab.AGENDA)
        await { settled(more.agenda) }
        main { assertEquals(preview, more.agenda.selectedDate()) }
    }

    @Test fun accountRemovalClearsPreviouslyDisplayedGrades() {
        seedReadCache(); select(MoreTab.EXAMS)
        val page = records(MoreTab.EXAMS)
        await { dataAdapter(page).count == 62 }
        main { AppCore.db.writableDatabase.delete("account", "username = ?", arrayOf(fixtureOwner)); page.resume() }
        await { dataAdapter(page).count == 0 && texts(page).any { it.contains("请先在设置中登录") } }
    }

    @Test fun latestExamSemesterIsIndependentAndManualSemesterOrAllScopeIsRetained() {
        seedReadCache()
        main { AppCore.prefs.selectedSemester = "202502" }
        select(MoreTab.EXAMS)
        val page = records(MoreTab.EXAMS)
        await { dataAdapter(page).count == 62 && settled(page) }
        main {
            assertNull(field(page, "selectedSemester"))
            assertTrue(gradeRows(page).all { it.semester == "202601" })
            AppCore.prefs.selectedSemester = "202402"; page.resume()
        }
        await { field(page, "loading") == false }
        main { assertTrue(gradeRows(page).all { it.semester == "202601" }) }
        chooseGradeSemester(page, "202502")
        await { dataAdapter(page).count == 62 && gradeRows(page).all { it.semester == "202502" } }
        main { AppCore.prefs.selectedSemester = "202601"; page.resume() }
        await { field(page, "loading") == false }
        main { assertEquals("202502", field(page, "selectedSemester")); assertTrue(gradeRows(page).all { it.semester == "202502" }) }
        chooseGradeSemester(page, "")
        await { dataAdapter(page).count == 123 }
        main { AppCore.prefs.selectedSemester = "202601"; page.resume() }
        await { dataAdapter(page).count == 123 }
        main { assertEquals("", field(page, "selectedSemester")) }
        chooseGradeSemester(page, "202601")
        await { dataAdapter(page).count == 62 && gradeRows(page).all { it.semester == "202601" } }
        main { assertEquals("202601", field(page, "selectedSemester")) }
    }

    @Test fun defaultExamScopeStaysCurrentWhenFutureSemesterDataArrives() {
        seedReadCache(); select(MoreTab.EXAMS)
        val page = records(MoreTab.EXAMS)
        await { dataAdapter(page).count == 62 && settled(page) }
        main {
            val cache = AcademicReadRepository(AppCore.db)
            val payload = JSONObject(cache.get(fixtureOwner, "GRADES")!!.body)
            payload.getJSONArray("rows").put(JSONObject().put("kcmc", "最新学期课程").put("xnxqdm", "203001").put("zcj", 90))
            payload.put("total", payload.getJSONArray("rows").length())
            cache.put(fixtureOwner, "GRADES", payload.toString())
            page.invalidateData()
        }
        await { field(page, "loading") == false && "203001" in field(page, "semesterOptions") as List<*> }
        main {
            assertNull(field(page, "selectedSemester"))
            assertEquals(62, dataAdapter(page).count)
            assertTrue(gradeRows(page).all { it.semester == "202601" })
        }
        chooseGradeSemester(page, "203001")
        await { dataAdapter(page).count == 2 && gradeRows(page).single().semester == "203001" }
    }

    @Test fun gradeMenuAppliesAllFourSortOrdersWithoutTurningUnknownsIntoZero() {
        seedReadCache(); select(MoreTab.EXAMS)
        val page = records(MoreTab.EXAMS)
        await { dataAdapter(page).count == 62 && settled(page) }
        chooseGradeSemester(page, "")
        await { dataAdapter(page).count == 123 }
        chooseSort(page, "成绩从低到高")
        await { gradeRows(page).first().name == "数据结构" }
        main { assertTrue(texts(page).contains("总评成绩")); assertTrue(texts(page).any { it.startsWith("学分") }); assertTrue(texts(page).any { it.startsWith("绩点") }) }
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

    @Test fun bothReadTabsUseTheTodayStyleIconButtonOnTheBottomDockBaseline() {
        main { assumeTrue(AppCore.account.get() == null) }
        val bottom = field(activity, "pill") as View
        for (tab in MoreTab.entries.drop(1)) {
            select(tab)
            await { selected() == tab && activePage()?.let(::settled) == true }
            main {
                val refresh = field(activePage()!!, "refresh") as DockRefreshButton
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
                    assertTrue("$tab 从顶部实际入口进入：${opening.first()}，入口 $origin",
                        opening.minBy { it.width() }.centerY() < origin.centerY() + dp(64))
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
        seedReadCache(); select(MoreTab.EXAMS)
        val page = records(MoreTab.EXAMS)
        await { dataAdapter(page).count == 62 && settled(page) && activity.hasWindowFocus() }
        lateinit var chip: View
        var blankX = 0f; var blankY = 0f
        main {
            chip = descendants(page).single { it.contentDescription?.startsWith("考试学期筛选") == true }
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
        val committed = java.util.concurrent.CountDownLatch(1)
        main { chip.viewTreeObserver.registerFrameCommitCallback { committed.countDown() }; chip.invalidate() }
        assertTrue("按压对照前主题显示帧已提交", committed.await(3, java.util.concurrent.TimeUnit.SECONDS))
        instrumentation.uiAutomation.waitForIdle(100, 3_000)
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
            await { chip.isPressed }
            main {
                assertEquals("普通学期入口不使用玻璃拉伸", 1f, chip.scaleY, .001f)
                val reference = field(field(activity, "timetablePage")!!, "semesterChip") as View
                assertEquals("统一入口的背景与焦点样式", reference.background.javaClass, chip.background.javaClass)
                assertFalse("白光入口不叠加系统水波纹", chip.background is android.graphics.drawable.RippleDrawable)
            }
            SystemClock.sleep(140)
            val pressed = instrumentation.uiAutomation.takeScreenshot()!!
            try {
                java.io.File(activity.getExternalFilesDir(null), "filter-idle.png").outputStream().use { idle.compress(Bitmap.CompressFormat.PNG, 100, it) }
                java.io.File(activity.getExternalFilesDir(null), "filter-pressed.png").outputStream().use { pressed.compress(Bitmap.CompressFormat.PNG, 100, it) }
                java.io.File(activity.getExternalFilesDir(null), "filter-bounds.txt").writeText(bounds.toString())
                val y = bounds.top - 1
                val samples = (bounds.left + bounds.width() / 3)..(bounds.right - bounds.width() / 3)
                assertTrue("白色光感不会溢出按钮边界", samples.all { x ->
                    val before = idle.getPixel(x, y); val after = pressed.getPixel(x, y)
                    kotlin.math.abs(android.graphics.Color.red(after) - android.graphics.Color.red(before)) +
                        kotlin.math.abs(android.graphics.Color.green(after) - android.graphics.Color.green(before)) +
                        kotlin.math.abs(android.graphics.Color.blue(after) - android.graphics.Color.blue(before)) <= 5
                })
                val whitePixels = whiteGlowPixels(idle, pressed, bounds)
                assertTrue("按钮内应真实绘制白色按压光感：$whitePixels", whitePixels > 20)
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

    @Test fun timetableSemesterAndWeekEntriesUseWhiteGlowWithoutChangingTheirBounds() {
        main { (field(activity, "pill") as BottomPillBar).onTab!!(BottomPillBar.Tab.TIMETABLE) }
        lateinit var page: TimetablePage
        await { (field(activity, "timetablePage") as? TimetablePage)?.let { page = it; settled(it) } == true }
        main { activity.applyThemeInPlace(true) }
        await { field(activity, "themeAnimator") == null && activity.hasWindowFocus() }
        val targets = mutableListOf<Pair<String, View>>()
        main {
            targets += "semester" to (field(page, "semesterChip") as View)
            targets += "week" to ((field(page, "weekLine") as View).parent as View)
        }
        targets.forEach { (name, target) -> assertWhiteSelectorGlow(name, target) }
    }

    @Test fun agendaDateEntryUsesWhiteGlowAndOpensTheCalendarOnTap() {
        main { activity.applyThemeInPlace(true) }
        await { field(activity, "themeAnimator") == null && field(more.agenda, "initialDataReady") == true }
        lateinit var target: View
        main { target = field(more.agenda, "title") as View }
        assertWhiteSelectorGlow("agenda-date", target)
        val bounds = android.graphics.Rect()
        main { assertTrue(target.getGlobalVisibleRect(bounds)) }
        val down = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, bounds.exactCenterX(), bounds.exactCenterY(), 0)
            instrumentation.sendPointerSync(event); event.recycle()
        }
        await { dialogs().isNotEmpty() }
        main {
            val window = dialogs().last().window!!.decorView
            assertTrue(texts(window).contains("选择日期"))
            assertTrue(descendants(window).any { it is CalendarDatePicker })
            dialogs().last().dismiss()
        }
        await { dialogs().isEmpty() }
    }

    private fun assertWhiteSelectorGlow(name: String, target: View) {
        instrumentation.uiAutomation.waitForIdle(100, 3_000)
        val idle = requireNotNull(instrumentation.uiAutomation.takeScreenshot())
        val bounds = android.graphics.Rect()
        main { assertTrue(target.getGlobalVisibleRect(bounds)) }
        val down = SystemClock.uptimeMillis()
        fun send(action: Int) {
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, bounds.exactCenterX(), bounds.exactCenterY(), 0)
            instrumentation.sendPointerSync(event); event.recycle()
        }
        send(MotionEvent.ACTION_DOWN)
        try {
            await { target.isPressed }
            SystemClock.sleep(140)
            val pressed = requireNotNull(instrumentation.uiAutomation.takeScreenshot())
            try {
                main {
                    val after = android.graphics.Rect().also { target.getGlobalVisibleRect(it) }
                    assertEquals("$name 按压不改变入口位置", bounds, after)
                    assertEquals(1f, target.scaleX, .001f); assertEquals(1f, target.scaleY, .001f)
                }
                assertTrue("$name 使用白色光感", whiteGlowPixels(idle, pressed, bounds) > 20)
                java.io.File(activity.getExternalFilesDir(null), "white-selector-$name.png").outputStream()
                    .use { pressed.compress(Bitmap.CompressFormat.PNG, 100, it) }
            } finally { pressed.recycle() }
        } finally { send(MotionEvent.ACTION_CANCEL); idle.recycle() }
        SystemClock.sleep(240)
    }

    private fun whiteGlowPixels(idle: Bitmap, pressed: Bitmap, bounds: android.graphics.Rect): Int {
        var count = 0
        for (y in bounds.top + dp(4) until bounds.bottom - dp(4) step 3)
            for (x in bounds.left + dp(4) until bounds.right - dp(4) step 3) {
                val before = idle.getPixel(x, y); val after = pressed.getPixel(x, y)
                val red = android.graphics.Color.red(after) - android.graphics.Color.red(before)
                val green = android.graphics.Color.green(after) - android.graphics.Color.green(before)
                val blue = android.graphics.Color.blue(after) - android.graphics.Color.blue(before)
                if (minOf(red, green, blue) > 6 && maxOf(red, green, blue) - minOf(red, green, blue) < 6) count++
            }
        return count
    }

    @Test fun semesterLabelKeepsReadableInsetsAndFitsAtNormalAndLargeFontSizes() {
        seedReadCache(); select(MoreTab.EXAMS)
        var page = records(MoreTab.EXAMS)
        await { dataAdapter(page).count == 62 && settled(page) }
        for (font in listOf(100, PrefsRepository.MAX_FONT_PERCENT)) {
            if (font != 100) {
                main { AppCore.prefs.appFontPercent = font }
                val previous = activity
                main { previous.recreate() }
                await { ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                    .filterIsInstance<MainActivity>().firstOrNull { it !== previous }?.let { activity = it; true } == true }
                main { (field(activity, "pill") as BottomPillBar).onTab!!(BottomPillBar.Tab.TIMETABLE) }
                await { (field(activity, "timetablePage") as? View)?.let(::settled) == true }
                main {
                    (field(activity, "pill") as BottomPillBar).onTab!!(BottomPillBar.Tab.AGENDA)
                    more = field(activity, "morePage") as MorePage
                }
                page = records(MoreTab.EXAMS)
                await { dataAdapter(page).count == 62 && settled(page) }
            }
            for (night in listOf(false, true)) {
                main { activity.applyThemeInPlace(night) }
                await { field(activity, "themeAnimator") == null &&
                    descendants(page).filterIsInstance<AcademicFilterChip>().none { it.isTextTransitioning } }
                main {
                    val chip = field(page, "filter") as AcademicFilterChip
                    val label = field(chip, "label") as TextView
                    val reference = field(field(activity, "timetablePage")!!, "semesterChip") as TextView
                    assertEquals("学期入口字号统一", reference.textSize, label.textSize, .01f)
                    assertEquals(reference.paddingStart, label.paddingStart)
                    assertEquals(reference.paddingEnd, label.paddingEnd)
                    assertTrue("文字右侧有明确留白", label.paddingEnd >= dp(10))
                    assertEquals("学期文字不被省略", 0, label.layout.getEllipsisCount(0))
                    assertTrue("文字及箭头完整放入内边距", label.paint.measureText(label.text.toString()) <=
                        label.width - label.compoundPaddingLeft - label.compoundPaddingRight)
                    assertEquals("文字继续靠右", android.view.Gravity.END,
                        label.gravity and android.view.Gravity.RELATIVE_HORIZONTAL_GRAVITY_MASK)
                }
                screenshot("exam-semester-insets-$font-${if (night) "dark" else "light"}")
            }
        }
    }

    @Test fun readingContentStartsBelowDockAndScrollsUnderItsGlassWithoutAMask() {
        seedReadCache()
        val manualIds = mutableListOf<Long>()
        main {
            val fitness = JSONArray()
            for (i in 0 until 20) fitness.put(JSONObject().put("xnmc", "体测样例 $i").put("zcj", 88).put("fhl", 4200).put("bmi", 20.3))
            AcademicReadRepository(AppCore.db).put(fixtureOwner, "FITNESS", JSONObject().put("total", fitness.length()).put("rows", fitness).put("columns", JSONObject()).toString())
            for (i in 0 until 12) manualIds += AppCore.agendaTasks.save(cn.wyu.timetable.data.ManualAgenda(
                title = "边界检查考试 $i", date = LocalDate.of(2026, 11, 13).plusDays(i.toLong()).toString(),
                startTime = "09:00", endTime = "11:00", tags = listOf("考试")))
        }
        try {
            for (tab in listOf(MoreTab.EXAMS, MoreTab.FITNESS)) {
                select(tab); val page = records(tab)
                await { settled(page) && dataAdapter(page).count >= 10 && field(page, "loading") == false }
                main {
                    assertEquals("阅读页从顶部开始而非固定遮罩下方", 0, page.top)
                    assertEquals(0, list(page).top)
                    assertTrue("初始空位仍保留", list(page).paddingTop >= dp(64))
                    list(page).setSelectionFromTop(0, list(page).paddingTop)
                }
                instrumentation.waitForIdleSync(); screenshot("merged-${tab.name.lowercase()}-initial")
                main { list(page).smoothScrollBy(dp(350), 450) }
                SystemClock.sleep(160); screenshot("merged-${tab.name.lowercase()}-under-dock")
                await { list(page).firstVisiblePosition > 0 }
                main {
                    val dock = descendants(more).filterIsInstance<MoreTabDock>().single()
                    val at = IntArray(2); dock.getLocationOnScreen(at)
                    val rowAt = IntArray(2); list(page).getChildAt(0).getLocationOnScreen(rowAt)
                    assertTrue("内容能到达 dock 下方", rowAt[1] <= at[1] + dock.height)
                    if (tab == MoreTab.EXAMS) {
                        val header = ((field(page, "summary") as View).parent.parent.parent as View)
                        assertEquals("头部已滚离绘制子项，不与卡片重叠", -1, list(page).indexOfChild(header))
                    }
                }
                screenshot("merged-${tab.name.lowercase()}-scrolled")
            }
        } finally { main { manualIds.forEach(AppCore.agendaTasks::delete) } }
    }

    @Test fun changingToASemesterWithoutGradesShowsAnEmptyState() {
        seedReadCache(); select(MoreTab.EXAMS)
        val page = records(MoreTab.EXAMS)
        await { gradeRows(page).size == 61 && field(page, "loading") == false }
        main { page.restoreState(android.os.Bundle().apply { putString("moreFilter:EXAMS", "202701") }) }
        await { (field(page, "visibleRows") as List<*>).isEmpty() && field(page, "loading") == false }
        main { assertTrue((field(page, "status") as TextView).text.contains("暂无考试")) }
    }

    @Test fun failedGradeRefreshUsesTransientFeedbackWithoutInsertingAStatusRow() {
        seedReadCache(); select(MoreTab.EXAMS)
        val page = records(MoreTab.EXAMS)
        await { dataAdapter(page).count == 62 && settled(page) }
        val cooldown = AppCore.engine.javaClass.getDeclaredField("cooldownUntil").apply { isAccessible = true }
        val previous = cooldown.getLong(AppCore.engine)
        try {
            // 独立模拟器中阻断联网，稳定覆盖失败后的本地阅读行为。
            cooldown.setLong(AppCore.engine, System.currentTimeMillis() + 300_000)
            main { descendants(page).single { it.contentDescription == "刷新考试" }.performClick() }
            await { field(page, "loading") == false && (field(page, "refreshFeedback\$delegate") as Lazy<*>).value.let {
                it is RefreshFeedback && it.isShown && it.contentDescription.contains("拒绝请求")
            } }
            main { assertEquals(View.GONE, (field(page, "status") as View).visibility) }
            chooseSort(page, "名称正序")
            main {
                val error = field(page, "readError") as String
                assertTrue("排序不应擦掉已记录的刷新错误", error.contains("拒绝请求"))
                assertFalse("访问受限不能误报登录失效", error.contains("登录"))
            }
            select(MoreTab.AGENDA); await { settled(more.agenda) }
            select(MoreTab.EXAMS); await { settled(page) && field(page, "loading") == false }
            main {
                assertTrue("缓存命中不等于在线刷新成功", (field(page, "readError") as String).contains("拒绝请求"))
                assertEquals(View.GONE, (field(page, "status") as View).visibility)
            }
        } finally { cooldown.setLong(AppCore.engine, previous) }
    }

    @Test fun uncachedReadingWaitsForTheSharedRefreshAndResumesWithoutABusyPrompt() {
        seedReadCache()
        main { AppCore.db.writableDatabase.delete("academic_read_cache", "owner = ? AND kind = ?", arrayOf(fixtureOwner, "FITNESS")) }
        val cooldown = AppCore.engine.javaClass.getDeclaredField("cooldownUntil").apply { isAccessible = true }
        val previous = cooldown.getLong(AppCore.engine)
        var permit: AutoCloseable? = null
        try {
            cooldown.setLong(AppCore.engine, System.currentTimeMillis() + 300_000)
            main { permit = requireNotNull(AppCore.syncEngine.acquireReadRefresh()) }
            select(MoreTab.FITNESS)
            val page = records(MoreTab.FITNESS)
            await { settled(page) && field(page, "loading") == false }
            main {
                assertTrue("无缓存的初次请求等候已有刷新", field(page, "networkDeferred") as Boolean)
                assertNull("等候不产生联网失败提示", field(page, "readError"))
                assertFalse(refreshFeedbackOf(page).isShown)
                val host = field(page, "refresh") as DockRefreshButton
                assertFalse((field(host, "button") as View).isEnabled)
                permit!!.close(); permit = null
            }
            await { field(page, "networkDeferred") == false && field(page, "loading") == false && !AppCore.syncEngine.isRunning }
            main {
                assertTrue("闸门释放后确实恢复网络读取", (field(page, "readError") as String).contains("拒绝请求"))
                assertFalse("自动补读不弹额外提示", refreshFeedbackOf(page).isShown)
                assertTrue((field(field(page, "refresh")!!, "button") as View).isEnabled)
            }
        } finally { permit?.close(); cooldown.setLong(AppCore.engine, previous) }
    }

    @Test fun bothReadingPagesKeepTheirContentInPlaceWhileManualRefreshIsRunning() {
        seedReadCache()
        val cooldown = AppCore.engine.javaClass.getDeclaredField("cooldownUntil").apply { isAccessible = true }
        val previous = cooldown.getLong(AppCore.engine)
        try {
            cooldown.setLong(AppCore.engine, System.currentTimeMillis() + 300_000)
            for (tab in listOf(MoreTab.EXAMS, MoreTab.FITNESS)) {
                select(tab); val page = records(tab)
                await { settled(page) && field(page, "loading") == false && list(page).alpha == 1f && !list(page).isLayoutRequested }
                val gate = java.util.concurrent.CountDownLatch(1)
                val entered = java.util.concurrent.CountDownLatch(1)
                val executor = recordExecutor(page)
                executor.execute { entered.countDown(); gate.await(8, java.util.concurrent.TimeUnit.SECONDS) }
                assertTrue(entered.await(2, java.util.concurrent.TimeUnit.SECONDS))
                var count = 0; var top = 0
                val feedback = refreshFeedbackOf(page)
                try {
                    main {
                        count = dataAdapter(page).count; top = list(page).getChildAt(0).top
                        descendants(page).single { it.contentDescription == "刷新${tab.label}" }.performClick()
                    }
                    await { feedback.isShown && feedbackIndicatorOf(feedback).isSpinning && !feedback.isLayoutRequested }
                    main {
                        assertEquals("正在更新${tab.label}", feedback.contentDescription)
                        assertEquals(View.GONE, (field(page, "status") as View).visibility)
                        assertEquals(count, dataAdapter(page).count)
                        assertEquals("刷新不能往正文顶部插入文字挤动内容", top, list(page).getChildAt(0).top)
                        assertEquals(true, field(page, "loading"))
                    }
                    instrumentation.waitForIdleSync(); SystemClock.sleep(100)
                    screenshot("more400-refresh-progress-${tab.name.lowercase()}")
                    select(MoreTab.AGENDA)
                    await { settled(more.agenda) }
                    main { assertTrue("切换子标签后继续显示正在刷新的任务", feedback.isShown) }
                    main { (field(activity, "pill") as BottomPillBar).onTab!!(BottomPillBar.Tab.SETTINGS) }
                    await { !more.isShown }
                    main { assertTrue("切换主标签后继续显示正在刷新的任务", feedback.isShown) }
                } finally { gate.countDown() }
                await { field(page, "loading") == false && !feedbackIndicatorOf(feedback).isSpinning }
                main {
                    assertTrue("后台刷新结果也显示在当前标签页", feedback.isShown)
                    assertEquals(count, dataAdapter(page).count); assertEquals(View.GONE, (field(page, "status") as View).visibility)
                    (field(activity, "pill") as BottomPillBar).onTab!!(BottomPillBar.Tab.AGENDA)
                }
                await { more.isShown && settled(more) }
            }
        } finally { cooldown.setLong(AppCore.engine, previous) }
    }

    @Test fun cacheReloadAfterARefreshRetainsTheOutcomeAndDoesNotRebindUnchangedRows() {
        seedReadCache(); select(MoreTab.FITNESS); val page = records(MoreTab.FITNESS)
        await { settled(page) && field(page, "loading") == false && !list(page).isLayoutRequested }
        val feedback = refreshFeedbackOf(page)
        for (error in listOf(null, "体测读取失败；已保留本地记录")) {
            var row: View? = null
            main {
                row = list(page).getChildAt(list(page).childCount - 1)
                // 网络结束后补读本地变更的阶段，不重新联网；补读不能把失败误报成成功。
                page.javaClass.getDeclaredField("manualRefreshPending").apply { isAccessible = true }.setBoolean(page, true)
                page.javaClass.getDeclaredField("manualRefreshError").apply { isAccessible = true }.set(page, error)
                feedback.show("正在更新体测", true)
                page.invalidateData()
            }
            val expected = error ?: "体测已是最新"
            await { field(page, "loading") == false && field(page, "manualRefreshPending") == false &&
                feedback.contentDescription == expected }
            main {
                assertSame("未变化的缓存不替换列表内容", row, list(page).getChildAt(list(page).childCount - 1))
                assertEquals(View.GONE, (field(page, "status") as View).visibility)
            }
        }
    }

    @Test fun semesterAndSortChipsKeepTheirWidthAndPreserveListOpacity() {
        seedReadCache(); select(MoreTab.EXAMS)
        val page = records(MoreTab.EXAMS)
        await { gradeRows(page).size == 61 && settled(page) && list(page).alpha == 1f }
        lateinit var chip: AcademicFilterChip
        lateinit var sort: View
        var initialWidth = 0
        val widths = mutableListOf<Int>(); val textProgress = mutableListOf<Float>(); val listAlpha = mutableListOf<Float>()
        main {
            chip = descendants(page).filterIsInstance<AcademicFilterChip>().single { it.contentDescription?.startsWith("考试学期筛选") == true }
            sort = field(page, "sort") as View
            initialWidth = chip.width
        }
        val observer = android.view.ViewTreeObserver.OnPreDrawListener {
            widths += chip.width
            textProgress += field(requireNotNull(field(chip, "label")), "progress") as Float
            listAlpha += list(page).alpha
            true
        }
        main { page.viewTreeObserver.addOnPreDrawListener(observer) }
        try {
            assertResultsTransition(page) { chooseGradeSemester(page, "") }
            await { gradeRows(page).size == 122 }
            chooseSort(page, "名称倒序")
            main {
                assertTrue(initialWidth in 1..dp(216)); assertEquals(dp(60), sort.width)
                assertEquals(initialWidth, chip.width)
                assertTrue("切换短学期名称时按钮长度保持不变", widths.isNotEmpty() && widths.all { it == initialWidth })
                assertTrue("字形交叠经过中间帧", textProgress.any { it in .01f.. .99f })
                assertTrue("筛选和排序保持整张列表不透明", listAlpha.isNotEmpty() && listAlpha.all { it == 1f })
            }
        } finally { main { page.viewTreeObserver.removeOnPreDrawListener(observer) } }
    }

    @Test fun examSemesterSwitchPreservesTheHeadingAndAnimatesShortListClamping() {
        seedReadCache()
        main {
            val grades = JSONArray()
            for ((semester, count) in listOf("202601" to 30, "202502" to 20, "202401" to 1)) {
                repeat(count) { index -> grades.put(JSONObject().put("kcmc", "$semester 课程 $index")
                    .put("zcj", 80).put("xnxqdm", semester).put("xf", "2")) }
            }
            AcademicReadRepository(AppCore.db).put(fixtureOwner, "GRADES", JSONObject().put("rows", grades).put("total", grades.length()).toString())
        }
        select(MoreTab.EXAMS)
        val page = records(MoreTab.EXAMS)
        await { gradeRows(page).size == 30 && settled(page) }
        val positions = mutableListOf<Int>()
        val trace = android.view.ViewTreeObserver.OnDrawListener {
            val chip = field(page, "filter") as View
            val location = IntArray(2)
            chip.getLocationInWindow(location)
            positions += location[1]
        }
        // 首次访问、返回已有阅读位置、短列表和全部学期都从同一可见标题衔接。
        for ((semester, count) in listOf("" to 51, "202502" to 20, "202502" to 20, "202601" to 30, "202401" to 1, "" to 51)) {
            main { list(page).setSelectionFromTop(0, -dp(20)) }
            instrumentation.waitForIdleSync()
            var headingY = 0
            main {
                assertEquals(0, list(page).firstVisiblePosition)
                positions.clear()
                trace.onDraw()
                headingY = positions.single()
                page.viewTreeObserver.addOnDrawListener(trace)
            }
            try {
                chooseGradeSemester(page, semester)
                await { gradeRows(page).size == count && !list(page).isLayoutRequested }
                main {
                    if (count == 1) {
                        val end = positions.last()
                        assertTrue("短列表的滚动边界调整经过中间帧：$positions",
                            positions.any { it > headingY && it < end })
                        val largestStep = positions.zipWithNext { a, b -> kotlin.math.abs(b - a) }.maxOrNull() ?: 0
                        assertTrue("短列表不能在某一帧突然跳到终点：$positions", largestStep < (end - headingY) * .8f)
                    } else {
                        assertTrue("切换 $semester 时标题保持原位：$headingY / $positions",
                            positions.isNotEmpty() && positions.all { kotlin.math.abs(it - headingY) <= 1 })
                    }
                    assertEquals("切换过程中列表不整体闪隐", 1f, list(page).alpha, 0f)
                }
            } finally { main { page.viewTreeObserver.removeOnDrawListener(trace) } }
        }
    }

    @Test fun semesterSwitchAnimatesCardsThatWereOutsideThePreviousViewport() {
        seedReadCache(); seedSemesterTransitionGrades(currentScore = 65, previousScore = 95)
        select(MoreTab.EXAMS)
        val page = records(MoreTab.EXAMS)
        await { gradeRows(page).size == 30 && settled(page) }
        chooseGradeSemester(page, "")
        var entering = false
        val trace = android.view.ViewTreeObserver.OnDrawListener {
            entering = entering || descendants(list(page)).filterIsInstance<AcademicCardView>().any {
                it.boundContent?.title?.startsWith("202601") == true && it.alpha in .01f.. .99f
            }
        }
        main {
            assertTrue("全部学期顶部是另一学期，目标卡片原本在屏幕外",
                descendants(list(page)).filterIsInstance<AcademicCardView>().all { it.boundContent!!.title.startsWith("202502") })
            page.viewTreeObserver.addOnDrawListener(trace)
        }
        try {
            chooseGradeSemester(page, "202601")
            main { assertTrue("数据中已有、但刚进入视口的卡片也应经过入场帧", entering) }
        } finally { main { page.viewTreeObserver.removeOnDrawListener(trace) } }
    }

    @Test fun semesterMarkersAnimateForSharedCardsAcrossRepeatedScopeChanges() {
        seedReadCache(); seedSemesterTransitionGrades(currentScore = 95, previousScore = 65)
        select(MoreTab.EXAMS)
        val page = records(MoreTab.EXAMS)
        await { gradeRows(page).size == 30 && settled(page) }
        var intermediate = false
        val trace = android.view.ViewTreeObserver.OnDrawListener {
            intermediate = intermediate || descendants(list(page)).filterIsInstance<AcademicCardView>().any {
                (field(it, "semesterMarker") as cn.wyu.timetable.ui.academic.AcademicRevealFrame).revealFraction in .01f.. .99f
            }
        }
        main { page.viewTreeObserver.addOnDrawListener(trace) }
        try {
            for (semester in listOf("", "202601", "", "202601")) {
                main { intermediate = false }
                chooseGradeSemester(page, semester)
                await { descendants(list(page)).filterIsInstance<AcademicCardView>().all {
                    !(field(it, "semesterMarker") as cn.wyu.timetable.ui.academic.AcademicRevealFrame).isTransitioning } }
                main { assertTrue("共用卡片的学期标签应连续展开和收起：$semester", intermediate) }
            }
        } finally { main { page.viewTreeObserver.removeOnDrawListener(trace) } }
    }

    @Test fun examSectionCountsCrossfadeWhenTheSemesterChanges() {
        seedReadCache(); select(MoreTab.EXAMS)
        val page = records(MoreTab.EXAMS)
        await { gradeRows(page).size == 61 && settled(page) }
        var intermediate = false
        val trace = android.view.ViewTreeObserver.OnDrawListener {
            intermediate = intermediate || descendants(list(page)).filterIsInstance<DataValueText>()
                .any { it.text.startsWith("已结束") && it.isTransitioning }
        }
        main { page.viewTreeObserver.addOnDrawListener(trace) }
        try {
            chooseGradeSemester(page, "")
            main { assertTrue("分组标题数量应经过文字过渡", intermediate) }
        } finally { main { page.viewTreeObserver.removeOnDrawListener(trace) } }
    }

    private fun seedSemesterTransitionGrades(currentScore: Int, previousScore: Int) = main {
        val grades = JSONArray()
        for ((semester, score) in listOf("202601" to currentScore, "202502" to previousScore)) {
            repeat(30) { index -> grades.put(JSONObject().put("kcmc", "$semester 课程 $index")
                .put("zcj", score).put("xnxqdm", semester).put("xf", "2")) }
        }
        AcademicReadRepository(AppCore.db).put(fixtureOwner, "GRADES",
            JSONObject().put("rows", grades).put("total", grades.length()).toString())
    }

    @Test fun settingsHasNoDataImportOrExportAndCreditsFollowFitness() {
        main {
            assertEquals(listOf("日程", "考试", "体测", "学分"), MoreTab.entries.map { it.label })
            (field(activity, "pill") as BottomPillBar).onTab!!(BottomPillBar.Tab.SETTINGS)
        }
        await { (field(activity, "settingsPage") as View).let(::settled) }
        main { assertTrue(texts(field(activity, "settingsPage") as View).none { it in listOf("数据", "导入数据", "导出数据") }) }
    }

    @Test fun filtersOfUnopenedTabsSurviveTwoConsecutiveActivityRecreations() {
        seedReadCache(); select(MoreTab.EXAMS)
        val page = records(MoreTab.EXAMS)
        await { dataAdapter(page).count == 62 && settled(page) }
        chooseGradeSemester(page, "")
        await { dataAdapter(page).count == 123 }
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
        select(MoreTab.EXAMS)
        await { recordsOrNull(MoreTab.EXAMS)?.let { field(it, "loaded") == true && settled(it) } == true }
        main { assertEquals("中途没有打开的成绩标签仍应保留全部学期", 123, dataAdapter(recordsOrNull(MoreTab.EXAMS)!!).count) }
    }

    @Test fun unchangedExamSnapshotRecomputesItsPhaseAfterTheClockMoves() {
        main { assumeTrue(AppCore.account.get() == null) }
        val executor = java.util.concurrent.Executors.newSingleThreadExecutor()
        lateinit var page: AcademicRecordPage
        var added = false
        var id = 0L
        val otherSemester = "202502"
        var previous: List<cn.wyu.timetable.data.Exam>? = null
        fun at(time: String) = java.time.LocalDateTime.parse("2026-11-13T$time").atZone(ZoneId.of("Asia/Shanghai")).toInstant().toEpochMilli()
        var now = at("08:00")
        try {
            main {
                id = AppCore.agendaTasks.save(cn.wyu.timetable.data.ManualAgenda(title = "时钟变化考试", date = "2026-11-13",
                    startTime = "09:00", endTime = "11:00", tags = listOf("考试")))
                previous = AppCore.exams.forSemester(otherSemester)
                AppCore.exams.replace(otherSemester, listOf(cn.wyu.timetable.data.Exam("other-active", otherSemester,
                    "跨学期考试", "", "2026-11-13", "09:00", "11:00")))
                page = AcademicRecordPage(activity, MoreTab.EXAMS, executor, {}, { _, _ -> }, {}, { now })
                added = true
                (field(more, "host") as ViewGroup).addView(page, ViewGroup.LayoutParams(-1, -1))
                page.resume()
            }
            await { field(page, "loaded") == true && field(page, "loading") == false }
            fun phase(title: String = "时钟变化考试"): cn.wyu.timetable.data.ExamPresentation.Phase? {
                var section: cn.wyu.timetable.data.ExamPresentation.Phase? = null
                for (row in (field(page, "visibleRows") as List<*>).filterNotNull()) {
                    (field(row, "section") as? cn.wyu.timetable.data.ExamPresentation.Phase)?.let { section = it }
                    if (field(row, "title") == title) return section
                }
                return null
            }
            var loadedToken = 0
            main {
                loadedToken = field(page, "token") as Int
                assertEquals(cn.wyu.timetable.data.ExamPresentation.Phase.UPCOMING, phase())
                assertEquals(cn.wyu.timetable.data.ExamPresentation.Phase.UPCOMING, phase("跨学期考试"))
                now = at("09:30"); page.refreshClock()
            }
            await { field(page, "loading") == false }
            main {
                assertEquals("数据没变也要随时钟进入正在考试", cn.wyu.timetable.data.ExamPresentation.Phase.ACTIVE, phase())
                assertEquals(cn.wyu.timetable.data.ExamPresentation.Phase.ACTIVE, phase("跨学期考试"))
                now = at("11:01"); page.refreshClock()
            }
            await { field(page, "loading") == false }
            main {
                assertEquals("时钟越过结束时间后应显示已结束", cn.wyu.timetable.data.ExamPresentation.Phase.COMPLETED, phase())
                assertNull("跨学期考试结束后回到所属学期", phase("跨学期考试"))
                assertEquals("开场和结束都使用缓存中的考试时间", loadedToken, field(page, "token"))
            }
        } finally {
            main {
                if (added) { page.pause(); (page.parent as? ViewGroup)?.removeView(page) }
                if (id != 0L) AppCore.agendaTasks.delete(id)
                previous?.let { AppCore.exams.replace(otherSemester, it) }
            }
            executor.shutdownNow()
        }
    }

    private fun dataAdapter(page: View): android.widget.ListAdapter {
        val source = (list(page).adapter as android.widget.HeaderViewListAdapter).wrappedAdapter
        return object : android.widget.BaseAdapter() {
            override fun getCount() = source.count
            override fun hasStableIds() = source.hasStableIds()
            override fun getViewTypeCount() = source.viewTypeCount
            override fun getItemViewType(position: Int) = source.getItemViewType(position)
            override fun areAllItemsEnabled() = source.areAllItemsEnabled()
            override fun isEnabled(position: Int) = source.isEnabled(position)
            override fun getItem(position: Int): Any = when (val item = source.getItem(position)) {
                is cn.wyu.timetable.ui.academic.AcademicListItem.Record -> item.row
                else -> item
            }
            override fun getItemId(position: Int) = source.getItemId(position)
            override fun getView(position: Int, recycled: View?, parent: ViewGroup) = source.getView(position, recycled, parent)
        }
    }

    @Test fun sortingTransitionsOnlyCompletedRowsAndLeavesUpcomingRowsAndViewportUntouched() {
        seedReadCache()
        lateinit var previous: List<cn.wyu.timetable.data.Exam>
        main {
            previous = AppCore.exams.forSemester("202601")
            val day = LocalDate.now(ZoneId.of("Asia/Shanghai"))
            AppCore.exams.replace("202601", listOf(
                cn.wyu.timetable.data.Exam("sort-future", "202601", "待考样例", "", day.plusDays(2).toString(), "09:00", "11:00"),
                cn.wyu.timetable.data.Exam("sort-ended", "202601", "已结束样例", "", day.minusDays(2).toString(), "09:00", "11:00"),
                cn.wyu.timetable.data.Exam("sort-unscheduled", "202601", "时间待定样例", "", "", "", "")))
            AcademicReadRepository(AppCore.db).put(fixtureOwner, "GRADES", """{"total":3,"rows":[
                {"kcmc":"甲课程","xnxqdm":"202601","zcj":90},
                {"kcmc":"乙课程","xnxqdm":"202601","zcj":80},
                {"kcmc":"丙课程","xnxqdm":"202601","zcj":70}]}""")
        }
        try {
            select(MoreTab.EXAMS); val page = records(MoreTab.EXAMS)
            await { settled(page) && field(page, "loading") == false && gradeRows(page).size == 3 }
            screenshot("more400-exam-first-section")
            var prefix = emptyList<Any>()
            var first = 0; var top = 0; var frames = 0; var moved = false
            main {
                val upcoming = descendants(page).filterIsInstance<TextView>().single { it.text == "待考 · 1 场" }
                val unscheduled = descendants(page).filterIsInstance<TextView>().single { it.text == "时间待定 · 1 场" }
                assertEquals("首个分区沿用页头留白", 0, upcoming.paddingTop)
                assertEquals("后续分区保留组间留白", dp(14), unscheduled.paddingTop)
                prefix = (field(page, "visibleRows") as List<*>).take(field(page, "endedStartPosition") as Int).filterNotNull()
                // 保持时间待定卡片尾部与已结束分区同时在可见区内。
                list(page).setSelectionFromTop((field(page, "endedStartPosition") as Int) - 1 + list(page).headerViewsCount, 0)
            }
            instrumentation.waitForIdleSync()
            main { first = list(page).firstVisiblePosition; top = list(page).getChildAt(0).top }
            val observer = android.view.ViewTreeObserver.OnPreDrawListener {
                if (field(requireNotNull(field(page, "rowMotion")), "running") != null) {
                    frames++
                    assertEquals("整个列表不参与排序淡出", 1f, list(page).alpha, 0f)
                    assertEquals("顶部统计不参与排序淡出", 1f, (field(page, "summary") as View).alpha, 0f)
                    for (index in 0 until list(page).childCount) {
                        val position = list(page).firstVisiblePosition + index - list(page).headerViewsCount
                        val child = list(page).getChildAt(index)
                        if (position < (field(page, "endedStartPosition") as Int)) {
                            assertEquals("非已结束内容保持原位", 0f, child.translationY, 0f)
                            assertEquals(1f, child.alpha, 0f)
                        } else if (kotlin.math.abs(child.translationY) > 1f) moved = true
                    }
                }
                true
            }
            main { page.viewTreeObserver.addOnPreDrawListener(observer) }
            try {
                chooseSort(page, "时间从早到晚")
                main {
                    assertEquals(prefix, (field(page, "visibleRows") as List<*>).take(prefix.size))
                    assertEquals(first, list(page).firstVisiblePosition)
                    assertEquals(top, list(page).getChildAt(0).top)
                    assertTrue("捕获实际局部分区动画：frames=$frames, moved=$moved, visible=${list(page).firstVisiblePosition}..${list(page).lastVisiblePosition}, ended=${field(page, "endedStartPosition")}", frames >= 2 && moved)
                    assertTrue("排序沿用稳定标识", dataAdapter(page).hasStableIds())
                }
                screenshot("more400-sort-ended-only")
            } finally { main { page.viewTreeObserver.removeOnPreDrawListener(observer) } }
        } finally { main { AppCore.exams.replace("202601", previous) } }
    }

    @Test fun sortMenuHasSixChoicesNoCancelAndCanCloseWithOutsideTouchOrBack() {
        seedReadCache(); select(MoreTab.EXAMS); val page = records(MoreTab.EXAMS)
        await { settled(page) && field(page, "loading") == false }
        fun open() {
            main { descendants(page).single { it.contentDescription?.startsWith("排序：") == true }.performClick() }
            await { dialogs().isNotEmpty() }
            instrumentation.waitForIdleSync()
        }
        open()
        main {
            val labels = texts(dialogs().last().window!!.decorView)
            assertTrue(labels.contains("排序")); assertFalse(labels.contains("成绩排序")); assertFalse(labels.contains("取消"))
            assertEquals(listOf("时间从早到晚", "时间从晚到早", "成绩从高到低", "成绩从低到高", "名称正序", "名称倒序"),
                labels.filter { it in cn.wyu.timetable.data.GradeSort.entries.map { entry -> entry.label } })
        }
        screenshot("more400-sort-six-choices")
        val down = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, 8f, dp(100).toFloat(), 0)
            instrumentation.sendPointerSync(event); event.recycle()
        }
        await { dialogs().isEmpty() }
        open(); instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
        await { dialogs().isEmpty() }
    }

    @Test fun creditSortSlidesRecordsAcrossBothViewportEdges() {
        seedReadCache()
        main {
            val credits = JSONArray()
            for (day in 1..28) credits.put(JSONObject()
                .put("sbxfdm", "sort-credit-$day")
                .put("xmmc", "学分排序样例 $day")
                .put("rdxf", 1)
                .put("shztmc", "审核通过")
                .put("cjsj", "2030-09-${day.toString().padStart(2, '0')} 12:00:00"))
            AcademicReadRepository(AppCore.db).put(fixtureOwner, "CREDITS",
                JSONObject().put("total", credits.length()).put("rows", credits).toString())
        }
        select(MoreTab.CREDITS)
        val page = records(MoreTab.CREDITS)
        val list = list(page)
        await { settled(page) && field(page, "loading") == false && dataAdapter(page).count == 28 }
        for ((anchor, label, direction) in listOf(
            Triple(1, "时间从晚到早", 1),
            Triple(20, "时间从早到晚", -1)
        )) {
            fun titles() = (0 until list.childCount).mapNotNull {
                (list.getChildAt(it) as? AcademicCardView)?.boundContent?.title
            }.toSet()
            val target = anchor + list.headerViewsCount
            main { list.setSelectionFromTop(target, 0) }
            await { !list.isLayoutRequested && target in list.firstVisiblePosition..list.lastVisiblePosition }
            var firstVisible = 0
            var previous = emptySet<String>()
            var entered = false
            var left = false
            val motion = requireNotNull(field(page, "rowMotion"))
            val observer = android.view.ViewTreeObserver.OnPreDrawListener {
                if (field(motion, "running") != null) {
                    val active = field(motion, "active") as List<*>
                    active.filterNotNull().forEach { shift ->
                        val card = field(shift, "view") as AcademicCardView
                        val title = card.boundContent?.title
                        if (field(shift, "outgoing") != null && title in previous) {
                            left = left || card.translationY * direction > 1f
                        } else if (title !in previous && card.translationY * direction > 1f) {
                            assertEquals("屏外移入保留完整不透明度", 1f, card.alpha, 0f)
                            entered = true
                        }
                    }
                }
                true
            }
            main {
                firstVisible = list.firstVisiblePosition
                previous = titles()
                page.viewTreeObserver.addOnPreDrawListener(observer)
            }
            try {
                chooseSort(page, label)
                main {
                    assertTrue("视口外的内容按来源方向移入，排序 $label", entered)
                    assertTrue("离开画面的内容继续滑出，排序 $label", left)
                    assertEquals(firstVisible, list.firstVisiblePosition)
                    assertTrue((field(motion, "active") as List<*>).isEmpty())
                }
            } finally { main { page.viewTreeObserver.removeOnPreDrawListener(observer) } }
        }
    }

    @Test fun fitnessUsesCachedPersonalGenderForBothRunningAndStrengthProjects() {
        seedReadCache(); select(MoreTab.FITNESS); val page = records(MoreTab.FITNESS)
        await { settled(page) && field(page, "loading") == false }
        for ((gender, run, strength) in listOf(Triple("FEMALE", "800米跑", "仰卧起坐"), Triple("MALE", "1000米跑", "引体向上"))) {
            main {
                AcademicReadRepository(AppCore.db).put(fixtureOwner, "FITNESS", """{"gender":"$gender","total":1,
                    "rows":[{"zcj":85,"djmc":"良好","cp":222,"cpfs":78,"strength":12,"strengthfs":80}],
                    "columns":{"cpfs":"1000/800米跑评分","cp_cj":"1000/800米跑成绩","strengthfs":"引体向上/仰卧起坐评分"}}""")
                page.invalidateData()
            }
            await { field(page, "loading") == false && texts(page).contains(run) && texts(page).contains(strength) }
            main {
                assertTrue(texts(page).contains("03'42″"))
                assertFalse(texts(page).contains(if (gender == "MALE") "800米跑" else "1000米跑"))
                assertFalse(texts(page).contains(if (gender == "MALE") "仰卧起坐" else "引体向上"))
            }
            screenshot("more400-fitness-${gender.lowercase()}")
        }
    }

    private fun gradeRows(page: View): List<cn.wyu.timetable.net.GradeRecord> = (field(page, "visibleRows") as List<*>).filterNotNull()
        .mapNotNull { field(it, "grade") as? cn.wyu.timetable.net.GradeRecord }
    private fun chooseSort(page: View, label: String) {
        main { descendants(page).single { it.contentDescription?.startsWith("排序：") == true }.performClick() }
        await { dialogs().isNotEmpty() }
        main { descendants(dialogs().last().window!!.decorView).filterIsInstance<TextView>().single { it.text == label }.performClick() }
        await { dialogs().isEmpty() }
        // 排序位移动画在下一次布局启动，不能把尚未启动误判为已结束。
        val rendered = CountDownLatch(1)
        main {
            val observer = object : android.view.ViewTreeObserver.OnPreDrawListener {
                override fun onPreDraw(): Boolean {
                    list(page).viewTreeObserver.removeOnPreDrawListener(this)
                    rendered.countDown()
                    return true
                }
            }
            list(page).viewTreeObserver.addOnPreDrawListener(observer)
            list(page).invalidate()
        }
        assertTrue("等待排序后的布局帧", rendered.await(5, TimeUnit.SECONDS))
        await { field(requireNotNull(field(page, "rowMotion")), "running") == null && list(page).alpha == 1f &&
            descendants(page).filterIsInstance<AcademicFilterChip>().none { it.isTextTransitioning } }
    }
    private fun entryView(tab: MoreTab): View? {
        val entries = field(more, "entries") as Map<*, *>
        return entries[tab]?.let { field(it, "view") as View }
    }

    @Test fun summaryAndPlainRightAlignedSemesterShareTheTopRowAndSortLivesBelow() {
        seedReadCache()
        for (tab in listOf(MoreTab.EXAMS)) {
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
                assertTrue("顶部不再附加页面标题", texts(page).none { it == tab.label })
                val entry = filter as AcademicFilterChip
                assertNull("学期入口没有玻璃层", field(entry, "material"))
                assertEquals(android.view.Gravity.END, (field(entry, "label") as TextView).gravity and android.view.Gravity.RELATIVE_HORIZONTAL_GRAVITY_MASK)
                if (tab == MoreTab.EXAMS) {
                    val sort = android.graphics.Rect(); (field(page, "sort") as View).getGlobalVisibleRect(sort)
                    val refresh = android.graphics.Rect(); (field(page, "refresh") as View).getGlobalVisibleRect(refresh)
                    assertTrue("排序位于刷新上方", sort.bottom < refresh.top)
                    assertEquals(refresh.right, sort.right)
                    assertEquals(dp(60), sort.width())
                }
            }
            screenshot("more400-compact-${tab.name.lowercase()}")
        }
    }

    @Test fun creatingEditingAndRemovingAManualExamCannotBeLostDuringAnExistingRead() {
        seedReadCache(); select(MoreTab.EXAMS)
        val page = records(MoreTab.EXAMS)
        await { settled(page) && field(page, "loading") == false }
        chooseGradeSemester(page, "")
        val examDate = LocalDate.now(ZoneId.of("Asia/Shanghai")).plusDays(1).toString()
        val executor = recordExecutor(page)
        var id = 0L
        try {
            main {
                page.invalidateData()
                val finishedRead = java.util.concurrent.CountDownLatch(1)
                executor.execute { finishedRead.countDown() }
                assertTrue("先读完旧快照，回填尚在主线程排队", finishedRead.await(4, java.util.concurrent.TimeUnit.SECONDS))
                id = AppCore.agendaTasks.save(cn.wyu.timetable.data.ManualAgenda(title = "及时同步样例", date = examDate,
                    startTime = "09:00", endTime = "11:00", tags = listOf("考试", "已缓考")))
                more.agenda.onDataChanged?.invoke(setOf(examDate), true)
            }
            await { texts(page).contains("及时同步样例") && texts(page).contains("已缓考") && field(page, "loading") == false }
            main {
                val task = AppCore.agendaTasks.find(id)!!
                AppCore.agendaTasks.save(task.copy(title = "改名后的考试", tags = listOf("考试", "补考")))
                more.agenda.onDataChanged?.invoke(setOf(examDate), true)
            }
            await { texts(page).contains("改名后的考试") && texts(page).contains("补考") && !texts(page).contains("及时同步样例") }
            main {
                AppCore.agendaTasks.save(AppCore.agendaTasks.find(id)!!.copy(tags = listOf("日程")))
                more.agenda.onDataChanged?.invoke(setOf(examDate), true)
            }
            await { !texts(page).contains("改名后的考试") && field(page, "loading") == false }
        } finally { main { if (id != 0L) AppCore.agendaTasks.delete(id) } }
    }

    @Test fun academicPagesHideRefreshTimesAndFitnessShowsGraduationInsteadOfAHeadingOrCount() {
        seedReadCache()
        for (tab in listOf(MoreTab.EXAMS, MoreTab.FITNESS)) {
            select(tab)
            val page = records(tab)
            await { settled(page) && field(page, "loading") == false }
            if (tab == MoreTab.FITNESS) showFitnessCards(page)
            main {
                assertTrue(texts(page).none { it.contains("最近刷新") || it.contains("最近更新") })
                if (tab == MoreTab.FITNESS) {
                    assertTrue((field(page, "summary") as View).isAttachedToWindow)
                    assertTrue((field(page, "summary") as TextView).text.startsWith("已获折算分  14.67 分"))
                    assertTrue(texts(page).none { it == "体测" || it.contains("次体测") })
                    val card = descendants(page).filterIsInstance<FitnessCardView>().single()
                    val score = field(card, "total") as View
                    val caption = field(card, "caption") as View
                    val grade = field(card, "grade") as View
                    assertSame(score.parent, grade.parent)
                    val captionAt = IntArray(2); val gradeAt = IntArray(2)
                    caption.getLocationOnScreen(captionAt); grade.getLocationOnScreen(gradeAt)
                    assertTrue("总评级在总成绩说明下方", gradeAt[1] >= captionAt[1] + caption.height)
                }
            }
            screenshot("more400-review-${tab.name.lowercase()}")
        }
    }

    @Test fun settingsGlassActionsRetainTheirButtonVisibilityAndStableFooterLabels() {
        main { (field(activity, "pill") as BottomPillBar).onTab!!(BottomPillBar.Tab.SETTINGS) }
        val settings = field(activity, "settingsPage") as SettingsPage
        await { settled(settings) }
        main {
            val buttons = descendants(settings).filterIsInstance<android.widget.Button>().filterNot { it is android.widget.CheckBox }
            assertTrue(buttons.isNotEmpty()); assertTrue(buttons.filterNot { it is android.widget.CompoundButton }.all { it.parent is GlassActionFrame })
            val login = field(settings, "loginButton") as View
            val logout = field(settings, "logoutButton") as View
            val loginGlass = login.parent as GlassActionFrame
            assertFalse("外层容器不再叠加固定圆角裁切", loginGlass.clipToOutline)
            val material = field(loginGlass, "material") as View
            if (material is com.qmdeve.liquidglass.widget.LiquidGlassView) {
                assertEquals(minOf(material.width, material.height) / 2f, field(material, "cornerRadius") as Float, .1f)
            }
            assertEquals(login.visibility, (login.parent as View).visibility)
            assertEquals(logout.visibility, (logout.parent as View).visibility)
            assertEquals("检查更新", (field(settings, "checkUpdatesButton") as TextView).text.toString())
            assertEquals("更新日志", (field(settings, "releaseNotesButton") as TextView).text.toString())
            assertFalse((field(settings, "checkUpdatesButton") as View).parent is GlassActionFrame)
            assertFalse((field(settings, "releaseNotesButton") as View).parent is GlassActionFrame)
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
            main { assertTrue("玻璃按钮跟手位移仍受限", frame.translationY <= dp(9).toFloat()) }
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
            select(MoreTab.EXAMS)
            val page = records(MoreTab.EXAMS)
            await { settled(page) && gradeRows(page).size == 3 }
            main { assertTrue((field(page, "summary") as TextView).text.contains("已出成绩 2 门")) }
            for (label in listOf("已缓考", "补考", "缓考")) {
                main {
                    val rows = field(page, "visibleRows") as List<*>
                    val index = rows.indexOfFirst { field(it!!, "examTag") == label }
                    assertTrue("可识别 $label", index >= 0)
                    list(page).setSelection(index + list(page).headerViewsCount)
                }
                await { texts(page).contains(label) }
            }
            screenshot("more400-grade-state-badges")
        } finally { main { AppCore.exams.replace("202601", previous) } }
    }

    @Test fun postponedOriginalDoesNotPresentAPlaceholderAsAFailedExam() {
        seedReadCache()
        val originalSemester = "202501"
        val deferredSemester = "202502"
        lateinit var previous: Map<String, List<cn.wyu.timetable.data.Exam>>
        main {
            previous = listOf(originalSemester, deferredSemester).associateWith(AppCore.exams::forSemester)
            val today = LocalDate.now(ZoneId.of("Asia/Shanghai"))
            val names = listOf("软件工程", "缓考未通过样例")
            AppCore.exams.replace(originalSemester, names.mapIndexed { index, name ->
                cn.wyu.timetable.data.Exam("defer-old-$index", originalSemester, name, "正常考试",
                    today.minusDays(60).toString(), "09:00", "11:00",
                    raw = if (index == 0) """{"sfhk":"1234567"}""" else "")
            })
            AppCore.exams.replace(deferredSemester, names.mapIndexed { index, name ->
                cn.wyu.timetable.data.Exam("defer-new-$index", deferredSemester, name, if (index == 0) "补考" else "缓考",
                    today.minusDays(2).toString(), "09:00", "11:00")
            })
            AcademicReadRepository(AppCore.db).put(fixtureOwner, "GRADES", """{"total":4,"rows":[
                {"kcmc":"软件工程","xnxqdm":"202501","zcj":0},
                {"kcmc":"缓考未通过样例","xnxqdm":"202501","zcj":"不及格"},
                {"kcmc":"软件工程","xnxqdm":"202502","zcj":77,"ksxzmc":"补考"},
                {"kcmc":"缓考未通过样例","xnxqdm":"202502","zcj":50,"ksxzmc":"缓考"}]}""")
        }
        try {
            select(MoreTab.EXAMS); val page = records(MoreTab.EXAMS)
            await { settled(page) && field(page, "loaded") == true && field(page, "loading") == false }
            chooseGradeSemester(page, "")
            main {
                val rows = (field(page, "visibleRows") as List<*>)
                    .filterIsInstance<cn.wyu.timetable.data.AcademicRecordRow>().filter { it.section == null }
                assertEquals("两门课的原场和缓考各一张卡片", 4, rows.size)
                assertEquals(listOf("缓考", "已缓考"), rows.filter { it.title == "软件工程" }.map { it.examTag })
                assertTrue((field(page, "summary") as TextView).text.contains("成绩 2 门"))
                val richCard = page.javaClass.getDeclaredMethod("richCard", cn.wyu.timetable.data.AcademicRecordRow::class.java)
                    .apply { isAccessible = true }
                fun card(id: String) = (richCard.invoke(page, rows.single { it.exam?.id == id }) as AcademicCardContent)
                for (index in 0..1) {
                    val old = card("defer-old-$index")
                    assertTrue(old.tags.contains("已缓考"))
                    assertFalse(old.tags.contains("未通过"))
                    assertFalse(old.tags.contains("已出成绩"))
                    assertEquals("—", old.hero)
                }
                assertEquals("77", card("defer-new-0").hero)
                assertEquals(listOf("缓考", "已出成绩"), card("defer-new-0").tags)
                assertFalse(card("defer-new-0").tags.contains("未通过"))
                assertEquals("50", card("defer-new-1").hero)
                assertTrue(card("defer-new-1").tags.contains("已出成绩"))
                assertTrue(card("defer-new-1").tags.contains("未通过"))
            }
        } finally { main { previous.forEach { (semester, exams) -> AppCore.exams.replace(semester, exams) } } }
    }

    @Test fun oldGradeTabStateRestoresIntoMergedExamWithItsFilterAndSort() {
        seedReadCache()
        main {
            more.restoreState(android.os.Bundle().apply {
                putString("moreTab", "GRADES")
                putString("moreFilter:GRADES", "")
                putString("moreSort:GRADES", "NAME_DESC")
                putString("moreSort:EXAMS", "SCORE_DESC")
            })
        }
        val page = records(MoreTab.EXAMS)
        await { settled(page) && gradeRows(page).size == 122 }
        main {
            assertEquals("", field(page, "selectedSemester"))
            assertEquals(cn.wyu.timetable.data.GradeSort.NAME_DESC, field(page, "gradeSort"))
            assertEquals(4, MoreTab.entries.size)
        }
    }

    @Test fun draggingExamAgendaActionDrawsAboveTheCardEdgeAndKeepsTapWorking() {
        seedReadCache()
        val date = LocalDate.now(ZoneId.of("Asia/Shanghai")).plusDays(2)
        val ids = mutableListOf<Long>()
        try {
            main {
                listOf("拖动日程样例", "相邻考试样例").forEachIndexed { index, title ->
                    ids += AppCore.agendaTasks.save(cn.wyu.timetable.data.ManualAgenda(0, title,
                        date.plusDays(index.toLong()).toString(), "08:15", "09:00", "教学楼", tags = listOf("考试")))
                }
            }
            select(MoreTab.EXAMS)
            val page = records(MoreTab.EXAMS)
            lateinit var card: AcademicCardView
            lateinit var neighbor: AcademicCardView
            lateinit var action: AcademicFilterChip
            await {
                val cards = descendants(list(page)).filterIsInstance<AcademicCardView>()
                val first = cards.firstOrNull { it.boundContent?.title == "拖动日程样例" }
                val second = cards.firstOrNull { it.boundContent?.title == "相邻考试样例" }
                val button = first?.let { descendants(it).filterIsInstance<AcademicFilterChip>().firstOrNull() }
                if (first == null || second == null || button == null || !settled(page)) false
                else { card = first; neighbor = second; action = button; true }
            }
            val area = android.graphics.Rect()
            main {
                assertTrue(action.getGlobalVisibleRect(area))
                action.overlay.add(android.graphics.drawable.ColorDrawable(android.graphics.Color.GREEN).apply {
                    setBounds(0, 0, action.width, action.height)
                })
            }
            val down = SystemClock.uptimeMillis()
            fun send(type: Int, offset: Float = 0f) {
                val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), type,
                    area.exactCenterX(), area.exactCenterY() + offset, 0)
                event.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
                instrumentation.sendPointerSync(event); event.recycle()
            }
            send(MotionEvent.ACTION_DOWN)
            try {
                await { action.isPressed && card.z > neighbor.z }
                Thread.sleep(android.view.ViewConfiguration.getLongPressTimeout().toLong() + 40)
                send(MotionEvent.ACTION_MOVE, dp(95).toFloat())
                await { action.translationY >= dp(10) }
                var border = 0
                var buttonBottom = 0
                var sampleX = 0
                main {
                    val position = IntArray(2)
                    card.getLocationOnScreen(position)
                    border = position[1] + card.height
                    action.getLocationOnScreen(position)
                    buttonBottom = position[1] + (action.height * action.scaleY).toInt()
                    sampleX = position[0] + (action.width * action.scaleX / 2).toInt()
                    assertTrue("形变后的按钮应越过卡片下边缘: $buttonBottom / $border", buttonBottom > border + dp(1))
                }
                var inside = 0
                var outside = 0
                // 触摸位置先到达 UI 线程，像素要等 GPU 实际合成这一帧。
                for (frame in 0..7) {
                    Thread.sleep(100)
                    val bitmap = instrumentation.uiAutomation.takeScreenshot()
                    try {
                        inside = bitmap.getPixel(sampleX, border - dp(4))
                        outside = bitmap.getPixel(sampleX, border + dp(1))
                    } finally { bitmap.recycle() }
                    if (outside == android.graphics.Color.GREEN) break
                }
                assertEquals("卡片内应能看到玻璃按钮的测试标记", android.graphics.Color.GREEN, inside)
                assertEquals("按钮跨过卡片下边缘仍要完整绘制", android.graphics.Color.GREEN, outside)
            } finally { send(MotionEvent.ACTION_CANCEL) }
            await { card.translationZ == 0f && action.translationZ == 0f && action.translationY == 0f }
            main { assertTrue(action.performClick()) }
            await { settled(more.agenda) && more.agenda.isShown }
        } finally { main { ids.forEach(AppCore.agendaTasks::delete) } }
    }

    @Test fun largeFontExamCardKeepsItsTitleFieldsAndFloatingActionsInsideThePage() {
        seedReadCache()
        main {
            AppCore.prefs.appFontPercent = PrefsRepository.MAX_FONT_PERCENT
            val cache = AcademicReadRepository(AppCore.db)
            val snapshot = JSONObject(cache.get(fixtureOwner, "GRADES")!!.body)
            val grades = snapshot.getJSONArray("rows")
            for (i in 0 until grades.length()) grades.getJSONObject(i).put("kcmc", "数据库系统原理与应用课程长名称布局样例 $i")
            cache.put(fixtureOwner, "GRADES", snapshot.toString())
        }
        val original = activity
        main { original.recreate() }
        await { ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).filterIsInstance<MainActivity>()
            .firstOrNull { it !== original }?.let { activity = it; true } == true }
        main { more = field(activity, "morePage") as MorePage; (field(activity, "pill") as BottomPillBar).onTab!!(BottomPillBar.Tab.AGENDA) }
        select(MoreTab.EXAMS); val page = records(MoreTab.EXAMS)
        await { settled(page) && gradeRows(page).size == 61 && list(page).childCount > 1 }
        main {
            assertEquals("窄屏大字号统计保持两行", 2, (field(page, "summary") as TextView).lineCount)
            descendants(list(page)).filterIsInstance<AcademicCardView>().forEach { card ->
                val title = field(card, "title") as TextView
                assertEquals("大字标题不省略", 0, (0 until title.lineCount).sumOf { title.layout.getEllipsisCount(it) })
                val hero = field(card, "hero") as View
                val rect = android.graphics.Rect(0, 0, hero.width, hero.height)
                card.offsetDescendantRectToMyCoords(hero, rect)
                assertTrue("分数在卡片内部", rect.left >= 0 && rect.right <= card.width && rect.bottom <= card.height)
                assertTrue(card.width <= page.width)
            }
            val sort = field(page, "sort") as View; val refresh = field(page, "refresh") as View
            assertEquals(dp(60), sort.width); assertEquals(refresh.right, sort.right)
            assertTrue(sort.bottom < refresh.top)
        }
        screenshot("merged-exams-font${PrefsRepository.MAX_FONT_PERCENT}-${activity.resources.configuration.screenWidthDp}dp")
    }

    @Test fun mergedExamCardsShowScheduleScoreAndRetakeInBothThemes() {
        seedReadCache()
        val semester = "202601"
        lateinit var old: List<cn.wyu.timetable.data.Exam>
        main {
            old = AppCore.exams.forSemester(semester)
            val day = LocalDate.now(ZoneId.of("Asia/Shanghai"))
            AppCore.exams.replace(semester, listOf(
                cn.wyu.timetable.data.Exam("merged-a", semester, "数据库系统原理与应用", "期末考试", day.plusDays(5).toString(), "09:00", "11:00", "北主楼401", "12"),
                cn.wyu.timetable.data.Exam("merged-b", semester, "操作系统", "补考", day.minusDays(4).toString(), "14:30", "16:30", "综合实验大楼212B", "08")))
            AcademicReadRepository(AppCore.db).put(fixtureOwner, "GRADES", """{"total":4,"rows":[
                {"kcmc":"操作系统","xnxqdm":"202601","zcj":86,"xf":3,"cjjd":3.6,"kcflmc":"专业必修","ksxzmc":"补考","xzfsmc":"重修报名"},
                {"kcmc":"高等数学（下）","xnxqdm":"202601","zcj":58,"xf":4,"cjjd":0,"kcflmc":"公共必修"},
                {"kcmc":"大学英语","xnxqdm":"202601","zcj":"优秀","xf":2,"cjjd":4.5,"kcflmc":"公共必修"},
                {"kcmc":"软件测试技术","xnxqdm":"202601","zcj":"缓考","xf":2,"ksxzmc":"缓考"}]}""")
        }
        try {
            select(MoreTab.EXAMS); val page = records(MoreTab.EXAMS)
            await { settled(page) && field(page, "loading") == false && gradeRows(page).size == 4 }
            main {
                val actual = (field(page, "rows") as List<*>).filterNotNull()
                assertEquals("安排与成绩只展示一张卡", 5, actual.size)
                val merged = actual.single { field(it, "title") == "操作系统" }
                assertNotNull(field(merged, "exam")); assertNotNull(field(merged, "grade"))
                assertEquals(listOf("补考", "重修"), field(merged, "tags"))
                assertEquals("重修未传播到其他课程", 1, actual.count { (field(it, "tags") as List<*>).contains("重修") })
                val visibleItems = field(page, "visibleItems") as List<*>
                fun details(title: String): List<String> {
                    val row = actual.single { field(it, "title") == title }
                    val position = visibleItems.indexOfFirst { (it as? cn.wyu.timetable.ui.academic.AcademicListItem.Record)?.row == row }
                    assertTrue("记录应有对应的界面项", position >= 0)
                    return texts(dataAdapter(page).getView(position, null, list(page)))
                }
                assertTrue(details("操作系统").windowed(6).contains(listOf("座位", "08 号座", "绩点", "3.6", "学分", "3")))
                assertTrue(details("高等数学（下）").windowed(4).contains(listOf("绩点", "0", "学分", "4")))
                assertTrue(details("软件测试技术").windowed(4).contains(listOf("绩点", "—", "学分", "2")))
            }
            for (night in listOf(false, true)) {
                main { AppCore.prefs.themeMode = if (night) "dark" else "light"; activity.applyThemeInPlace(night); list(page).setSelectionFromTop(0, list(page).paddingTop) }
                await { (field(activity, "themeAnimator") as? android.animation.ValueAnimator)?.isRunning != true && !list(page).isLayoutRequested }
                instrumentation.waitForIdleSync()
                screenshot("merged-exams-${if (night) "dark" else "light"}")
                main { list(page).smoothScrollBy(dp(270), 0) }
                instrumentation.waitForIdleSync()
                screenshot("merged-results-${if (night) "dark" else "light"}")
                main {
                    descendants(list(page)).filterIsInstance<AcademicCardView>().forEach { card ->
                        assertTrue("卡片保持平面底色", card.background is android.graphics.drawable.GradientDrawable)
                        assertTrue("标题完整展示", (field(card, "title") as TextView).maxLines > 1)
                    }
                }
            }
        } finally { main { AppCore.exams.replace(semester, old) } }
    }

    @Test fun repeatedExamNamesAndPortalTypographyMergeWithoutDuplicateGradeCards() {
        seedReadCache()
        val semester = "202601"
        lateinit var old: List<cn.wyu.timetable.data.Exam>
        main {
            old = AppCore.exams.forSemester(semester)
            val date = LocalDate.now(ZoneId.of("Asia/Shanghai")).minusDays(4).toString()
            fun arrangement(id: String, name: String, raw: String = "") =
                cn.wyu.timetable.data.Exam(id, semester, name, "期末考试", date, "09:00", "11:00", "示例考场", raw = raw)
            AppCore.exams.replace(semester, listOf(
                arrangement("typography", "高等数学（下）"),
                arrangement("class-a", "同名课程", """{"kcrwdm":"class-a"}"""),
                arrangement("class-b", "同名课程", """{"kcrwdm":"class-b"}"""),
                arrangement("no-score", "尚未返回成绩的课程"),
                arrangement("pending-score", "待公布课程")))
            AcademicReadRepository(AppCore.db).put(fixtureOwner, "GRADES", """{"total":4,"rows":[
                {"kcmc":"高等数学 (下)","xnxqdm":"202601","zcj":85,"xf":3},
                {"kcmc":"同名课程","xnxqdm":"202601","kcrwdm":"class-a","zcj":74,"xf":3},
                {"kcmc":"同名课程","xnxqdm":"202601","kcrwdm":"class-b","zcj":88,"xf":3},
                {"kcmc":"待公布课程","xnxqdm":"202601","zcj":"","xf":3}]}""")
        }
        try {
            select(MoreTab.EXAMS); val page = records(MoreTab.EXAMS)
            await { settled(page) && field(page, "loading") == false && gradeRows(page).size == 4 }
            main {
                val rows = (field(page, "rows") as List<*>).filterNotNull()
                assertEquals("5场考试和4份成绩合并为5张卡片", 5, rows.size)
                val paired = rows.filter { field(it, "grade") != null }
                assertTrue("所有成绩都有对应考试，不再另外列卡片", paired.all { field(it, "exam") != null })
                val bind = page.javaClass.getDeclaredMethod("richCard", rows.first().javaClass).apply { isAccessible = true }
                val cards = rows.associate { (field(it, "exam") as cn.wyu.timetable.data.Exam).id to bind.invoke(page, it) as AcademicCardContent }
                assertEquals("85", cards.getValue("typography").hero)
                assertEquals("74", cards.getValue("class-a").hero)
                assertEquals("88", cards.getValue("class-b").hero)
                assertEquals("已结束", cards.getValue("no-score").badge)
                assertEquals("—", cards.getValue("no-score").hero)
                assertEquals("暂无成绩", cards.getValue("no-score").heroCaption)
                assertEquals("—", cards.getValue("pending-score").hero)
                assertEquals("暂无成绩", cards.getValue("pending-score").heroCaption)
            }
            for (night in listOf(false, true)) {
                main {
                    val mode = if (night) "dark" else "light"
                    AppCore.prefs.themeMode = mode
                    MainActivity::class.java.getDeclaredMethod("requestTheme", String::class.java).apply { isAccessible = true }.invoke(activity, mode)
                    list(page).setSelectionFromTop(0, list(page).paddingTop)
                }
                await { (field(activity, "themeAnimator") as? android.animation.ValueAnimator)?.isRunning != true && !list(page).isLayoutRequested }
                val committed = java.util.concurrent.CountDownLatch(1)
                main { page.viewTreeObserver.registerFrameCommitCallback { committed.countDown() }; page.invalidate() }
                assertTrue(committed.await(3, java.util.concurrent.TimeUnit.SECONDS))
                instrumentation.uiAutomation.waitForIdle(100, 3_000)
                screenshot("exam-grade-pairing-${if (night) "dark" else "light"}")
            }
        } finally { main { AppCore.exams.replace(semester, old) } }
    }

    @Test fun calculusOverallGradesJoinFinalsWhileMidtermsRemainSeparate() {
        seedReadCache()
        val semester = "202601"
        lateinit var old: List<cn.wyu.timetable.data.Exam>
        main {
            old = AppCore.exams.forSemester(semester)
            val examRows = JSONArray()
            for (part in 1..2) for (phase in listOf("期中", "期末")) {
                examRows.put(JSONObject().put("ksrwdm", "calculus-$part-$phase").put("kcrwdm", "calculus-$part")
                    .put("kcmc", "高等数学A($part)").put("kslbmc", "正常考试").put("ksaplxmc", "${phase}考试")
                    .put("ksrq", LocalDate.now(ZoneId.of("Asia/Shanghai")).minusDays(if (phase == "期中") 30 else 3).toString())
                    .put("kssj", "09:00--11:00").put("kscdmc", "示例考场"))
            }
            AppCore.exams.replace(semester, cn.wyu.timetable.net.ExamParser.decode(
                JSONObject().put("total", 4).put("rows", examRows).toString(), semester))
            AcademicReadRepository(AppCore.db).put(fixtureOwner, "GRADES", """{"total":2,"rows":[
                {"kcmc":"高等数学A（1）","xnxqdm":"202601","kcrwdm":"calculus-1","zcj":85,"xf":4},
                {"kcmc":"高等数学A(2)","xnxqdm":"202601","kcrwdm":"calculus-2","zcj":89,"xf":4}]}""")
        }
        try {
            select(MoreTab.EXAMS); val page = records(MoreTab.EXAMS)
            await { settled(page) && field(page, "loading") == false && gradeRows(page).size == 2 }
            main {
                val rows = (field(page, "rows") as List<*>).filterNotNull()
                assertEquals("4场考试和2份总评只展示4张卡片", 4, rows.size)
                val bind = page.javaClass.getDeclaredMethod("richCard", rows.first().javaClass).apply { isAccessible = true }
                for (row in rows) {
                    val exam = field(row, "exam") as cn.wyu.timetable.data.Exam
                    val grade = field(row, "grade") as? cn.wyu.timetable.net.GradeRecord
                    val card = bind.invoke(page, row) as AcademicCardContent
                    if (cn.wyu.timetable.data.ExamAssessment.of(exam) == cn.wyu.timetable.data.ExamAssessment.FINAL) {
                        assertNotNull(grade)
                        assertEquals(if (exam.name.contains("(1)")) "85" else "89", card.hero)
                        assertEquals("总评成绩", card.heroCaption)
                        assertEquals("已结束", card.badge)
                        assertTrue(card.tags.contains("已出成绩"))
                        assertFalse(card.tags.contains("期末"))
                    } else {
                        assertNull(grade)
                        assertEquals("—", card.hero)
                        assertEquals("暂无成绩", card.heroCaption)
                        assertFalse(card.tags.contains("期中"))
                        assertFalse(card.tags.contains("已出成绩"))
                    }
                }
            }
            for (night in listOf(false, true)) {
                main {
                    val mode = if (night) "dark" else "light"
                    AppCore.prefs.themeMode = mode
                    MainActivity::class.java.getDeclaredMethod("requestTheme", String::class.java).apply { isAccessible = true }.invoke(activity, mode)
                    list(page).setSelectionFromTop(0, list(page).paddingTop)
                }
                await { (field(activity, "themeAnimator") as? android.animation.ValueAnimator)?.isRunning != true && !list(page).isLayoutRequested }
                val committed = java.util.concurrent.CountDownLatch(1)
                main { page.viewTreeObserver.registerFrameCommitCallback { committed.countDown() }; page.invalidate() }
                assertTrue(committed.await(3, java.util.concurrent.TimeUnit.SECONDS))
                instrumentation.uiAutomation.waitForIdle(100, 3_000)
                screenshot("calculus-midterm-final-${if (night) "dark" else "light"}")
            }
        } finally { main { AppCore.exams.replace(semester, old) } }
    }

    @Test fun settingsSwitchesKeepNativeInputOutsideGlassActionWrappersAndToggleOnTouch() {
        main { (field(activity, "pill") as BottomPillBar).onTab!!(BottomPillBar.Tab.SETTINGS) }
        val settings = field(activity, "settingsPage") as SettingsPage
        await { settled(settings) }
        main {
            val switches = descendants(settings).filterIsInstance<GlassSwitch>()
            assertTrue(switches.size >= 5)
            switches.forEach { control ->
                val native = field(control, "input") as android.widget.Switch
                assertSame(control, native.parent)
                assertFalse(native.parent is GlassActionFrame)
                assertTrue("原生输入保持透明，不画出按钮底色", native.background !is android.graphics.drawable.GradientDrawable)
            }
        }
        // 在真实设置容器内展开系统通知，点击原来的输入层；隔离外部提醒副作用。
        main { descendants(settings).single { it.contentDescription == "系统通知，已收起" }.performClick() }
        val control = field(settings, "reminderEnabled") as GlassSwitch
        await { control.isShown && control.height > 0 }
        main { settings.scrollTo(0, 0); control.requestRectangleOnScreen(android.graphics.Rect(0, 0, control.width, control.height), true) }
        instrumentation.waitForIdleSync()
        var before = false
        main { before = control.isChecked; control.setOnCheckedChangeListener(null) }
        val target = android.graphics.Rect()
        main { assertTrue((field(control, "input") as View).getGlobalVisibleRect(target)) }
        val down = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, target.exactCenterX(), target.exactCenterY(), 0)
            instrumentation.sendPointerSync(event); event.recycle()
        }
        await { control.isChecked != before }
        screenshot("merged-settings-native-switch")
        main { control.isChecked = before }
    }

    private fun seedReadCache() = main {
        // 崩溃后只清理本测试的虚拟账号与样例，不触碰任何其他账号。
        if (AppCore.account.get()?.username == fixtureOwner) {
            AppCore.db.writableDatabase.delete("account", "username = ?", arrayOf(fixtureOwner))
            AppCore.db.writableDatabase.delete("academic_read_cache", "owner = ?", arrayOf(fixtureOwner))
            AppCore.db.writableDatabase.delete("exams", "id IN (?, ?)", arrayOf("merged-a", "merged-b"))
        }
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
        cache.put(fixtureOwner, "CREDITS", """{"total":2,"rows":[
            {"sbxfdm":"credit-fixture-a","xmmc":"","xmflmc":"科研实践","xmlxmc":"创新创业实践","xnxqmc":"2030-2031-1","sqxf":2.5,"rdxf":1.25,"shztmc":"审核通过","cjsj":"2030-09-06 12:30:00"},
            {"sbxfdm":"credit-fixture-b","xmmc":"跨学年综合实践项目与协作成果展示","xmflmc":"社会实践","xmlxmc":"其他拓展训练","xnxqmc":"2030-2031-2","sqxf":1,"rdxf":null,"shztmc":"审核中","cjsj":"2031-03-08 10:00:00"}]}""")
    }

    @Test fun firstVisitToCreditsAndFitnessShowsCacheDuringExamRefresh() =
        assertOtherTabCachesWhileRefreshing(MoreTab.EXAMS)

    @Test fun firstVisitToExamsAndCreditsShowsCacheDuringFitnessRefresh() =
        assertOtherTabCachesWhileRefreshing(MoreTab.FITNESS)

    @Test fun firstVisitToExamsAndFitnessShowsCacheDuringCreditRefresh() =
        assertOtherTabCachesWhileRefreshing(MoreTab.CREDITS)

    @Test fun refreshedCreditsAnimateWhileSelectedAndBindSilentlyWhileHidden() {
        seedReadCache()
        select(MoreTab.EXAMS)
        val exams = records(MoreTab.EXAMS)
        await { settled(exams) && field(exams, "loaded") == true && field(exams, "loading") == false }
        select(MoreTab.FITNESS)
        val fitness = records(MoreTab.FITNESS)
        await { settled(fitness) && field(fitness, "loaded") == true && field(fitness, "loading") == false }
        select(MoreTab.CREDITS)
        val page = records(MoreTab.CREDITS)
        val credits = AcademicReadRepository(AppCore.db)
        val summary = field(page, "summary") as DataValueText
        fun publish(title: String, amount: Int) = main {
            credits.put(fixtureOwner, "CREDITS",
                """{"total":1,"rows":[{"xmmc":"$title","rdxf":$amount,"shztmc":"审核通过"}]}""")
            AppCore.syncEngine.afterDataChange?.invoke(cn.wyu.timetable.sync.AcademicDataChange(recordKinds = setOf("CREDITS")))
        }
        await { settled(page) && list(page).alpha == 1f && summary.text.toString() == "累计学分  1.25" }
        val examsToken = field(exams, "token")
        val fitnessToken = field(fitness, "token")
        publish("前台学分记录", 2)
        await { summary.isTransitioning && "前台学分记录" in texts(page) && list(page).alpha == 1f }
        main {
            assertEquals("学分更新不触发考试读取", examsToken, field(exams, "token"))
            assertEquals("学分更新不触发体测读取", fitnessToken, field(fitness, "token"))
            (field(activity, "pill") as BottomPillBar).onTab!!(BottomPillBar.Tab.SETTINGS)
            assertFalse("离开后立即结束内容过渡", summary.isTransitioning)
            assertEquals(1f, list(page).alpha, 0f)
        }
        await { !more.isShown }
        publish("后台学分记录", 3)
        await { summary.text.toString() == "累计学分  3" && field(page, "loading") == false }
        val hiddenUpdateToken = field(page, "token")
        main {
            assertFalse("隐藏期间已经更新且未启动动画", summary.isTransitioning)
            (field(activity, "pill") as BottomPillBar).onTab!!(BottomPillBar.Tab.AGENDA)
            assertEquals("累计学分  3", summary.text.toString())
            assertEquals(1f, list(page).alpha, 0f)
        }
        await { settled(more) && settled(page) && "后台学分记录" in texts(page) && field(page, "loading") == false }
        main { assertEquals("切回时使用后台更新的结果，无需重读", hiddenUpdateToken, field(page, "token")) }
        publish("后台学分记录", 3)
        await { field(page, "loading") == false }
        main { assertFalse("同一份缓存不重播内容过渡", summary.isTransitioning) }
    }

    private fun assertOtherTabCachesWhileRefreshing(source: MoreTab) {
        seedReadCache()
        select(source)
        val sourcePage = records(source)
        await { settled(sourcePage) && field(sourcePage, "loading") == false }
        val cooldown = AppCore.engine.javaClass.getDeclaredField("cooldownUntil").apply { isAccessible = true }
        val previous = cooldown.getLong(AppCore.engine)
        val release = CountDownLatch(1)
        val entered = CountDownLatch(1)
        try {
            cooldown.setLong(AppCore.engine, System.currentTimeMillis() + 300_000)
            recordExecutor(sourcePage).execute {
                entered.countDown()
                release.await(30, TimeUnit.SECONDS)
            }
            assertTrue(entered.await(3, TimeUnit.SECONDS))
            main {
                descendants(sourcePage).single { it.contentDescription == "刷新${source.label}" }.performClick()
                assertTrue(AppCore.syncEngine.isRunning)
            }
            val cachedText = mapOf(MoreTab.EXAMS to "课程样例 ", MoreTab.FITNESS to "2026学年", MoreTab.CREDITS to "科研实践")
            for ((tab, title) in cachedText.filterKeys { it != source }) {
                main { assertNull("首次打开${tab.label}", recordsOrNull(tab)) }
                select(tab)
                val page = records(tab)
                await { settled(page) && texts(page).any { it.startsWith(title) } }
                main {
                    assertTrue("${source.label}仍在刷新", AppCore.syncEngine.isRunning)
                    assertFalse(descendants(page).single { it.contentDescription == "刷新${tab.label}" }.isEnabled)
                    if (tab == MoreTab.CREDITS) assertTrue("累计学分  1.25" in texts(page))
                }
            }
        } finally {
            release.countDown()
            try { await { !AppCore.syncEngine.isRunning && field(sourcePage, "loading") == false } }
            finally { cooldown.setLong(AppCore.engine, previous) }
        }
    }

    @Test fun creditsShowAllTermsWithoutSemesterFilterAndReflectCachedEdits() {
        seedReadCache(); select(MoreTab.CREDITS)
        val page = records(MoreTab.CREDITS)
        await { settled(page) && field(page, "loading") == false && dataAdapter(page).count == 2 }
        main {
            assertTrue("学分页没有学期筛选入口", descendants(page).none { it is AcademicFilterChip })
            assertTrue(texts(page).none { "学期" in it || "最近刷新" in it })
            assertTrue(texts(page).contains("科研实践"))
            assertTrue(texts(page).contains("1.25"))
            assertEquals("累计学分  1.25", (field(page, "summary") as TextView).text.toString())
            assertTrue("累计学分初始位于可见区域", (field(page, "summary") as View).getGlobalVisibleRect(android.graphics.Rect()))
            assertFalse(texts(page).contains("审核通过"))
            assertTrue(texts(page).none { it.startsWith("申报学分") || it == "认定学分" })
            val approved = descendants(page).filterIsInstance<AcademicCardView>().first()
            assertEquals(View.GONE, (field(approved, "badges") as View).visibility)
            AppCore.prefs.selectedSemester = "203002"
        }
        val loadedToken = field(page, "token")
        val loadedCard = dataAdapter(page).getItem(0)
        select(MoreTab.AGENDA); await { settled(more.agenda) && !page.isShown }
        select(MoreTab.CREDITS); await { settled(page) && field(page, "loading") == false }
        main {
            assertEquals("更改课表学期也不隐藏其他学期学分", 2, dataAdapter(page).count)
            assertEquals("切回学分页无需重读数据库", loadedToken, field(page, "token"))
            assertSame(loadedCard, dataAdapter(page).getItem(0))
            assertEquals("1.25", field(page, "cachedCreditTotal"))
            AcademicReadRepository(AppCore.db).put(fixtureOwner, "CREDITS", """{"total":1,"rows":[
                {"sbxfdm":"credit-fixture-b","xmmc":"已更新的实践项目","sqxf":1,"rdxf":0.5,"shztmc":"审核通过"}]}""")
            page.invalidateData()
        }
        await { dataAdapter(page).count == 1 && texts(page).contains("已更新的实践项目") }
        main {
            assertTrue(texts(page).contains("0.5")); assertFalse(texts(page).contains("科研实践"))
            assertEquals("累计学分  0.5", (field(page, "summary") as TextView).text.toString())
        }
    }

    @Test fun creditSortUsesTheExamMenuLayoutAndOrdersByCreditDateAndName() {
        seedReadCache(); select(MoreTab.EXAMS)
        val exams = records(MoreTab.EXAMS)
        await { settled(exams) && field(exams, "loading") == false }
        chooseSort(exams, "名称倒序")
        main {
            AcademicReadRepository(AppCore.db).put(fixtureOwner, "CREDITS", """{"total":4,"rows":[
                {"sbxfdm":"c","xmmc":"C 项目","rdxf":2.5,"shztmc":"审核通过","cjsj":"2031-03-08"},
                {"sbxfdm":"a","xmmc":"A 项目","rdxf":99,"shztmc":"审核中","cjsj":"2030-09-06"},
                {"sbxfdm":"d","xmmc":"D 项目","rdxf":10,"shztmc":"审核通过","cjsj":"2030-10-08"},
                {"sbxfdm":"b","xmmc":"B 项目","rdxf":0,"shztmc":"审核通过"}]}""")
        }
        select(MoreTab.CREDITS)
        val page = records(MoreTab.CREDITS)
        await { settled(page) && field(page, "loading") == false && dataAdapter(page).count == 4 }
        fun titles() = (0 until dataAdapter(page).count).map { field(dataAdapter(page).getItem(it)!!, "title") }
        main {
            assertEquals(listOf("A 项目", "D 项目", "C 项目", "B 项目"), titles())
            assertEquals("累计学分  12.5", (field(page, "summary") as TextView).text.toString())
            val sort = android.graphics.Rect()
            val refresh = android.graphics.Rect()
            assertTrue((field(page, "sort") as View).getGlobalVisibleRect(sort))
            assertTrue((field(page, "refresh") as View).getGlobalVisibleRect(refresh))
            assertTrue(sort.bottom < refresh.top)
            assertEquals(refresh.right, sort.right)
            assertEquals(refresh.width(), sort.width())
            descendants(page).single { it.contentDescription == "排序：时间从早到晚" }.performClick()
        }
        await { dialogs().isNotEmpty() && dialogs().last().window!!.decorView.hasWindowFocus() }
        main {
            val decor = dialogs().last().window!!.decorView
            assertEquals(listOf("排序", "时间从早到晚", "时间从晚到早", "学分从高到低",
                "学分从低到高", "名称正序", "名称倒序"), texts(decor))
            val selected = descendants(decor).filterIsInstance<TextView>().single { it.isSelected }
            assertEquals("时间从早到晚", selected.text.toString())
        }
        instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
        await { dialogs().isEmpty() }
        for ((label, names) in listOf(
            "学分从低到高" to listOf("B", "C", "D", "A"),
            "时间从早到晚" to listOf("A", "D", "C", "B"),
            "时间从晚到早" to listOf("C", "D", "A", "B"),
            "名称正序" to listOf("A", "B", "C", "D"),
            "名称倒序" to listOf("D", "C", "B", "A"),
            "学分从高到低" to listOf("D", "C", "B", "A")
        )) {
            chooseSort(page, label)
            main { assertEquals(names.map { "$it 项目" }, titles()) }
        }
        chooseSort(page, "学分从低到高")
        select(MoreTab.EXAMS); await { settled(exams) }
        main { assertTrue(descendants(exams).any { it.contentDescription == "排序：名称倒序" }) }
        select(MoreTab.CREDITS); await { settled(page) }
        main { assertEquals(listOf("B 项目", "C 项目", "D 项目", "A 项目"), titles()) }
    }

    @Test fun searchGlassSupportsBothThemesAndLargeText() {
        seedReadCache()
        main { AppCore.prefs.appFontPercent = 130 }
        select(MoreTab.CREDITS)
        val page = records(MoreTab.CREDITS)
        await { settled(page) && field(page, "loading") == false }
        val search = field(page, "searchBar") as View
        val input = descendants(search).filterIsInstance<EditText>().single()
        val inputFrame = input.parent as GlassFieldFrame
        val material = inputFrame.material
        val control = field(search, "searchControl") as DockRefreshButton
        val button = descendants(control).single { it.contentDescription == "开始检索" }
        val controls = field(search, "controls") as View
        main {
            assertTrue("圆形检索入口能直接开始输入", button.performClick())
            assertTrue(input.hasFocus())
            input.setText("跨学年")
            input.onEditorAction(EditorInfo.IME_ACTION_SEARCH)
        }
        await { dataAdapter(page).count == 1 &&
            ViewCompat.getRootWindowInsets(input)?.isVisible(WindowInsetsCompat.Type.ime()) != true }
        for (night in listOf(false, true)) {
            main {
                AppCore.prefs.themeMode = if (night) "dark" else "light"
                activity.applyThemeInPlace(night)
            }
            await { field(activity, "themeAnimator") == null && !search.isLayoutRequested &&
                ViewCompat.getRootWindowInsets(input)?.isVisible(WindowInsetsCompat.Type.ime()) != true }
            main {
                assertTrue("使用实际液态玻璃材质", material is com.qmdeve.liquidglass.widget.LiquidGlassView)
                assertTrue(material.foreground is LensReflection)
                assertTrue(button.foreground is LensReflection)
                assertEquals("输入框和按钮合计占一半", search.width / 2, controls.width)
                assertTrue("检索控件整体居中", kotlin.math.abs(controls.left - (search.width - controls.right)) <= 1)
                val bounds = android.graphics.Rect()
                val controlBounds = android.graphics.Rect()
                assertTrue(input.getGlobalVisibleRect(bounds))
                assertTrue(button.getGlobalVisibleRect(controlBounds))
                assertTrue("检索按钮独立排列在右边", controlBounds.left >= bounds.right)
                assertTrue("半宽仍留有文本编辑区", input.width - input.compoundPaddingLeft - input.compoundPaddingRight >= dp(42))
                val clear = descendants(search).single { it.contentDescription == "清空搜索" }
                assertTrue(clear.isShown)
                assertTrue(clear.height >= dp(48))
            }
            if (InstrumentationRegistry.getArguments().getString("preview") == "true") {
                instrumentation.sendStatus(0, android.os.Bundle().apply { putString("preview", if (night) "dark" else "light") })
                SystemClock.sleep(4000)
            }
        }
        main { input.showSoftInputOnFocus = false }
        for ((touchTarget, moving, direction) in listOf(Triple(input, inputFrame, -1), Triple(button, button, 1))) {
            val searchBounds = android.graphics.Rect()
            val bounds = android.graphics.Rect()
            main {
                assertTrue(search.getGlobalVisibleRect(searchBounds))
                assertTrue(touchTarget.getGlobalVisibleRect(bounds))
            }
            val down = SystemClock.uptimeMillis()
            val endX = bounds.exactCenterX() + direction * dp(42)
            fun touch(action: Int, x: Float) {
                val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, bounds.exactCenterY(), 0)
                instrumentation.sendPointerSync(event)
                event.recycle()
            }
            touch(MotionEvent.ACTION_DOWN, bounds.exactCenterX())
            try {
                touch(MotionEvent.ACTION_MOVE, endX)
                await { moving.translationX * direction > dp(1) }
                main {
                    val origin = IntArray(2)
                    moving.getLocationOnScreen(origin)
                    val left = origin[0]
                    val right = left + moving.width * moving.scaleX
                    assertTrue("拉到外侧时玻璃仍有完整绘制空间", left > searchBounds.left && right < searchBounds.right)
                }
                if (InstrumentationRegistry.getArguments().getString("preview") == "true") {
                    val label = if (direction < 0) "drag-field" else "drag-button"
                    instrumentation.sendStatus(0, android.os.Bundle().apply { putString("preview", label) })
                    SystemClock.sleep(1800)
                }
            } finally {
                touch(MotionEvent.ACTION_CANCEL, endX)
            }
            await { kotlin.math.abs(moving.translationX) < .2f && kotlin.math.abs(moving.scaleX - 1f) < .001f }
        }
    }

    @Test fun longPressOnlyScoreEditsAndRestoresLocalResult() {
        seedReadCache()
        main {
            AcademicReadRepository(AppCore.db).put(fixtureOwner, "GRADES",
                """{"total":1,"rows":[{"kcmc":"数据结构","xnxqdm":"202601","zcj":"","xf":"3"}]}""")
        }
        select(MoreTab.EXAMS)
        val page = records(MoreTab.EXAMS)
        await { settled(page) && field(page, "loading") == false }
        val rows = field(page, "visibleRows") as List<cn.wyu.timetable.data.AcademicRecordRow>
        val original = rows.first { it.title == "数据结构" }
        val edits = cn.wyu.timetable.data.GradeScoreEdits(AppCore.prefs)
        fun revealCard(): AcademicCardView {
            main {
                val position = (field(page, "visibleItems") as List<*>).indexOfFirst {
                    (it as? cn.wyu.timetable.ui.academic.AcademicListItem.Record)?.row?.title == "数据结构"
                }
                list(page).setSelectionFromTop(position + list(page).headerViewsCount, dp(70))
            }
            lateinit var card: AcademicCardView
            await { descendants(page).filterIsInstance<AcademicCardView>().firstOrNull {
                it.boundContent?.title == "数据结构"
            }?.also { card = it } != null }
            return card
        }
        try {
            val card = revealCard()
            main {
                assertEquals("—", card.boundContent!!.hero)
                assertEquals("暂无成绩", card.boundContent!!.heroCaption)
                assertFalse("标题文字不触发编辑", (field(card, "heroCaption") as View).performLongClick())
                assertTrue((field(card, "hero") as View).performLongClick())
            }
            await { dialogs().lastOrNull()?.let { "编辑分数" in texts(it.window!!.decorView) } == true }
            main {
                val decor = dialogs().last().window!!.decorView
                descendants(decor).filterIsInstance<EditText>().single().setText("105")
                descendants(decor).filterIsInstance<TextView>().single { it.text == "保存" }.performClick()
                assertTrue(dialogs().isNotEmpty())
                descendants(decor).filterIsInstance<EditText>().single().setText("95")
                descendants(decor).filterIsInstance<TextView>().single { it.text == "保存" }.performClick()
            }
            await { dialogs().isEmpty() && (field(page, "rows") as List<cn.wyu.timetable.data.AcademicRecordRow>)
                .any { it.title == "数据结构" && it.grade?.score == "95" } }
            val editedCard = revealCard()
            main {
                assertEquals("总评成绩", editedCard.boundContent!!.heroCaption)
                assertFalse((field(editedCard, "heroCaption") as View).performLongClick())
                (field(editedCard, "hero") as View).performLongClick()
            }
            await { dialogs().isNotEmpty() }
            main {
                descendants(dialogs().last().window!!.decorView).filterIsInstance<TextView>()
                    .single { it.text == "恢复教务成绩" }.performClick()
            }
            await { dialogs().isEmpty() && (field(page, "rows") as List<cn.wyu.timetable.data.AcademicRecordRow>)
                .any { it.title == "数据结构" && it.grade?.score == "" && !it.localScore } }
        } finally { main { edits.restore(fixtureOwner, original) } }
    }

    @Test fun academicSearchUsesVisibleFieldsAndKeepsEachTabQueryAndSort() {
        seedReadCache()
        val semester = "202601"
        fun verifyManualQuery(input: EditText, expected: String) {
            assertFalse(input.isImportantForAutofill)
            assertEquals(View.AUTOFILL_TYPE_NONE, input.autofillType)
            assertNull(input.autofillValue)
            input.autofill(android.view.autofill.AutofillValue.forText("自动填充样例"))
            assertEquals(expected, input.text.toString())
        }
        lateinit var previous: List<cn.wyu.timetable.data.Exam>
        main {
            previous = AppCore.exams.forSemester(semester)
            val today = LocalDate.now(ZoneId.of("Asia/Shanghai"))
            AppCore.exams.replace(semester, previous + listOf(
                cn.wyu.timetable.data.Exam("search-ended", semester, "SQL 数据库考试", "", today.minusDays(2).toString(), "09:00", "10:00", "实验楼 305"),
                cn.wyu.timetable.data.Exam("search-upcoming", semester, "待考不受检索影响", "", today.plusDays(3).toString(), "09:00", "10:00", "A101")))
        }
        try {
            select(MoreTab.EXAMS)
            val exams = records(MoreTab.EXAMS)
            await { settled(exams) && field(exams, "loading") == false }
            fun upcomingCards(): List<AcademicCardContent> {
                val render = exams.javaClass.getDeclaredMethod("richCard", cn.wyu.timetable.data.AcademicRecordRow::class.java)
                    .apply { isAccessible = true }
                return (field(exams, "visibleRows") as List<cn.wyu.timetable.data.AcademicRecordRow>)
                    .takeWhile { it.section != cn.wyu.timetable.data.ExamPresentation.Phase.COMPLETED }
                    .filter { it.section == null }.map { render.invoke(exams, it) as AcademicCardContent }
            }
            lateinit var initialUpcomingCards: List<AcademicCardContent>
            val initialSummary = (field(exams, "summary") as TextView).text.toString()
            val initialUpcoming = (field(exams, "visibleRows") as List<cn.wyu.timetable.data.AcademicRecordRow>)
                .takeWhile { it.section != cn.wyu.timetable.data.ExamPresentation.Phase.COMPLETED }
            val search = cn.wyu.timetable.ui.academic.AcademicListItem.Search
            main {
                initialUpcomingCards = upcomingCards()
                val entries = field(exams, "visibleItems") as List<*>
                assertTrue(entries.indexOf(search) > entries.indexOfFirst {
                    (it as? cn.wyu.timetable.ui.academic.AcademicListItem.Record)?.row?.title == "待考不受检索影响"
                })
                list(exams).setSelection(entries.indexOf(search) + list(exams).headerViewsCount)
                assertEquals(cn.wyu.timetable.data.GradeSort.SCORE_DESC, field(exams, "gradeSort"))
            }
            lateinit var query: EditText
            await { descendants(exams).filterIsInstance<EditText>().singleOrNull()?.let { query = it; it.isShown } == true }
            val bounds = android.graphics.Rect()
            main { assertTrue(query.getGlobalVisibleRect(bounds)) }
            val down = SystemClock.uptimeMillis()
            for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, bounds.centerX().toFloat(), bounds.centerY().toFloat(), 0).also {
                    instrumentation.sendPointerSync(it); it.recycle()
                }
            }
            fun keyboardVisible() = ViewCompat.getRootWindowInsets(query)?.isVisible(WindowInsetsCompat.Type.ime()) == true
            await { query.hasFocus() && keyboardVisible() }
            main {
                val connection = query.onCreateInputConnection(EditorInfo())
                assertNotNull("检索框必须接受输入法连接", connection)
                assertTrue(connection.commitText("SQL", 1))
            }
            await { query.text.toString() == "SQL" && (field(exams, "completedRows") as List<*>).size == 1 }
            main {
                verifyManualQuery(query, "SQL")
                assertTrue(query.hasFocus())
                assertEquals("检索不改变顶部待考与成绩统计", initialSummary, (field(exams, "summary") as TextView).text.toString())
                val visible = field(exams, "visibleRows") as List<cn.wyu.timetable.data.AcademicRecordRow>
                assertTrue(visible.any { it.title == "待考不受检索影响" })
                assertTrue(visible.any { it.title == "SQL 数据库考试" })
                query.setText("实验楼３０５")
            }
            await { (field(exams, "completedRows") as List<*>).size == 1 }
            main { query.setText("不会匹配的考试") }
            await { "无匹配考试" in texts(exams) }
            main {
                assertTrue((field(exams, "visibleRows") as List<cn.wyu.timetable.data.AcademicRecordRow>)
                    .any { it.title == "待考不受检索影响" })
                query.setText("软件工程")
            }
            val expandLabel = "本学期无匹配 · 搜索全部学期"
            await { expandLabel in texts(exams) }
            assertResultsTransition(exams) {
                main { descendants(exams).filterIsInstance<TextView>().single { it.text.toString() == expandLabel }.performClick() }
                await { field(exams, "searchAcrossSemesters") == true && (field(exams, "completedRows") as List<*>).isNotEmpty() }
            }
            main {
                assertEquals("跨学期检索不改写顶部统计", initialSummary, (field(exams, "summary") as TextView).text.toString())
                assertEquals("待考卡片标题、学期等全部文案保持不变", initialUpcomingCards, upcomingCards())
                assertEquals("待考等非检索区域的文本与内容保持不变", initialUpcoming,
                    (field(exams, "visibleRows") as List<cn.wyu.timetable.data.AcademicRecordRow>)
                        .takeWhile { it.section != cn.wyu.timetable.data.ExamPresentation.Phase.COMPLETED })
                query.setText("")
            }
            await { field(exams, "searchAcrossSemesters") == false }
            main {
                assertEquals("清空检索不改写待考统计", initialSummary, (field(exams, "summary") as TextView).text.toString())
                query.setText("实验楼３０５")
                query.onEditorAction(EditorInfo.IME_ACTION_SEARCH)
            }
            await { !keyboardVisible() && (field(exams, "completedRows") as List<*>).size == 1 }
            select(MoreTab.CREDITS)
            val credits = records(MoreTab.CREDITS)
            await { settled(credits) && dataAdapter(credits).count == 2 }
            val creditQuery = descendants(credits).filterIsInstance<EditText>().single()
            main {
                assertEquals(cn.wyu.timetable.data.GradeSort.TIME_ASC, field(credits, "gradeSort"))
                creditQuery.requestFocus()
                creditQuery.setText("跨学年")
            }
            await { dataAdapter(credits).count == 1 }
            main {
                verifyManualQuery(creditQuery, "跨学年")
                assertTrue(creditQuery.hasFocus())
                creditQuery.setText("不存在的项目")
            }
            await { "无匹配记录" in texts(credits) }
            assertResultsTransition(credits) {
                main { descendants(credits).single { it.contentDescription == "清空搜索" }.performClick() }
                await { dataAdapter(credits).count == 2 && creditQuery.text.isEmpty() }
            }
            var reorderFrames = 0
            val observe = android.view.ViewTreeObserver.OnPreDrawListener {
                val rows = list(credits)
                if ((0 until rows.childCount).any { kotlin.math.abs(rows.getChildAt(it).translationY) > .5f || rows.getChildAt(it).alpha < .99f }) reorderFrames++
                true
            }
            main { list(credits).viewTreeObserver.addOnPreDrawListener(observe) }
            try {
                chooseSort(credits, "时间从晚到早")
                await { (dataAdapter(credits).getItem(0) as cn.wyu.timetable.data.AcademicRecordRow).credit?.createdDate == "2031-03-08" }
                main { assertTrue("排序应有中间过渡帧", reorderFrames > 0) }
            } finally { main { list(credits).viewTreeObserver.removeOnPreDrawListener(observe) } }
            select(MoreTab.EXAMS)
            await { settled(exams) }
            main { assertEquals("实验楼３０５", query.text.toString()) }
        } finally { main { AppCore.exams.replace(semester, previous) } }
    }

    @Test fun examSearchSurvivesScrollingCrossSemesterResultsAndActivityRecreation() {
        seedReadCache()
        select(MoreTab.EXAMS)
        var page = records(MoreTab.EXAMS)
        await { settled(page) && field(page, "loading") == false }
        fun reveal() = main {
            val items = field(page, "visibleItems") as List<*>
            list(page).setSelection(items.indexOf(cn.wyu.timetable.ui.academic.AcademicListItem.Search) + list(page).headerViewsCount)
        }
        reveal()
        lateinit var query: EditText
        await { descendants(page).filterIsInstance<EditText>().singleOrNull()?.let { query = it; it.isShown } == true }
        main {
            val adapter = (list(page).adapter as android.widget.HeaderViewListAdapter).wrappedAdapter
            val items = field(page, "visibleItems") as List<*>
            val index = items.indexOf(cn.wyu.timetable.ui.academic.AcademicListItem.Search)
            assertEquals(android.widget.Adapter.IGNORE_ITEM_VIEW_TYPE, adapter.getItemViewType(index))
            query.requestFocus(); query.setText("课程样例")
        }
        await { (field(page, "completedRows") as List<*>).size == 60 }
        repeat(3) {
            main { list(page).setSelection(list(page).count - 1) }
            await { !query.isAttachedToWindow || !query.getGlobalVisibleRect(android.graphics.Rect()) }
            reveal()
            await { query.isAttachedToWindow && query.getGlobalVisibleRect(android.graphics.Rect()) }
            main {
                assertEquals("课程样例", query.text.toString())
                query.requestFocus()
                val connection = query.onCreateInputConnection(EditorInfo())
                assertNotNull(connection)
                connection.commitText("", 1)
            }
        }
        main { query.setText("软件工程") }
        val expand = "本学期无匹配 · 搜索全部学期"
        await { expand in texts(page) }
        main { descendants(page).filterIsInstance<TextView>().single { it.text == expand }.performClick() }
        await { field(page, "searchAcrossSemesters") == true && (field(page, "completedRows") as List<*>).size == 1 }
        main {
            query.requestFocus(); query.setSelection(0, 2)
            assertEquals("软件工程", query.text.toString())
        }
        val old = activity
        main { activity.recreate() }
        await {
            ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                .filterIsInstance<MainActivity>().firstOrNull { it !== old }?.let {
                    activity = it
                    (field(activity, "morePage") as? MorePage)?.let { restored -> more = restored; true } == true
                } == true
        }
        await { recordsOrNull(MoreTab.EXAMS)?.let { page = it; field(it, "loading") == false && settled(it) } == true }
        await { descendants(page).filterIsInstance<EditText>().singleOrNull()?.let { query = it; it.hasFocus() } == true }
        main {
            assertEquals("软件工程", query.text.toString())
            assertEquals(0, query.selectionStart); assertEquals(2, query.selectionEnd)
            assertEquals(true, field(page, "searchAcrossSemesters"))
            assertEquals(1, (field(page, "completedRows") as List<*>).size)
            query.setText("课程样例")
        }
        await { (field(page, "completedRows") as List<*>).size == 120 }
    }

    @Test fun creditCardsSupportThemesMissingRecognitionAndScrollingUnderTheDock() {
        seedReadCache()
        main {
            val cache = AcademicReadRepository(AppCore.db)
            val rows = JSONObject(cache.get(fixtureOwner, "CREDITS")!!.body).getJSONArray("rows")
            for (i in 0..9) rows.put(JSONObject().put("sbxfdm", "credit-extra-$i").put("xmmc", "完整显示的学分项目 $i")
                .put("sqxf", 1).put("rdxf", 0).put("shztmc", "未通过").put("bz", "本项目未获认定，以教务审核结果为准"))
            cache.put(fixtureOwner, "CREDITS", JSONObject().put("total", rows.length()).put("rows", rows).toString())
        }
        select(MoreTab.CREDITS); val page = records(MoreTab.CREDITS)
        await { settled(page) && dataAdapter(page).count == 12 && field(page, "loading") == false }
        for (night in listOf(false, true)) {
            main {
                val mode = if (night) "dark" else "light"
                AppCore.prefs.themeMode = mode
                MainActivity::class.java.getDeclaredMethod("requestTheme", String::class.java).apply { isAccessible = true }.invoke(activity, mode)
            }
            await { (field(activity, "themeAnimator") as? android.animation.ValueAnimator)?.isRunning != true && !list(page).isLayoutRequested }
            main {
                list(page).smoothScrollBy(0, 0)
                list(page).setSelectionFromTop(0, list(page).paddingTop)
            }
            await { !list(page).isLayoutRequested && list(page).firstVisiblePosition == 0 &&
                list(page).getChildAt(0)?.top == list(page).paddingTop }
            val committed = java.util.concurrent.CountDownLatch(1)
            main {
                page.viewTreeObserver.registerFrameCommitCallback { committed.countDown() }
                page.invalidate()
            }
            assertTrue("累计学分初始布局已提交渲染", committed.await(3, java.util.concurrent.TimeUnit.SECONDS))
            instrumentation.uiAutomation.waitForIdle(100, 3_000)
            screenshot("credits-${if (night) "dark" else "light"}")
            main { list(page).setSelectionFromTop(list(page).headerViewsCount + 1, list(page).paddingTop) }
            await { texts(page).contains("待认定") }
            main {
                assertTrue(texts(page).contains("审核中"))
                assertEquals("没有上方固定遮罩缩短阅读区域", 0, page.top)
                assertTrue(list(page).paddingTop >= dp(72))
                list(page).smoothScrollBy(dp(340), 0)
            }
            instrumentation.waitForIdleSync()
            screenshot("credits-under-dock-${if (night) "dark" else "light"}")
            main { assertTrue(list(page).firstVisiblePosition > list(page).headerViewsCount) }
        }
    }

    @Test fun creditCardsOnlyEmphasizeAmountsIncludedInTheTotal() {
        seedReadCache()
        main {
            AcademicReadRepository(AppCore.db).put(fixtureOwner, "CREDITS", """{"total":4,"rows":[
                {"sbxfdm":"pending","xmmc":"待审批项目","rdxf":2.5,"shztmc":"审核中"},
                {"sbxfdm":"rejected","xmmc":"未认定项目","rdxf":1.75,"shztmc":"未通过"},
                {"sbxfdm":"zero","xmmc":"零学分项目","rdxf":0,"shztmc":"审核通过"},
                {"sbxfdm":"unreported","xmmc":"学分缺失项目","shztmc":"审核通过"}]}""")
        }
        select(MoreTab.CREDITS)
        val page = records(MoreTab.CREDITS)
        await { settled(page) && field(page, "loading") == false && dataAdapter(page).count == 4 }
        main {
            assertTrue(texts(page).containsAll(listOf("审核中", "待认定", "未通过", "0", "学分", "学分未提供")))
            assertFalse(texts(page).any { it in listOf("2.5", "1.75", "审核通过") })
            assertEquals("累计学分  0", (field(page, "summary") as TextView).text.toString())
        }
        screenshot("credits-recognition-states")
    }

    @Test fun creditsEmptyStateAndLogoutClearPreviouslyDisplayedRecords() {
        seedReadCache(); select(MoreTab.CREDITS); val page = records(MoreTab.CREDITS)
        await { settled(page) && dataAdapter(page).count == 2 }
        main {
            AcademicReadRepository(AppCore.db).put(fixtureOwner, "CREDITS", """{"total":0,"rows":[]}""")
            page.invalidateData()
        }
        await { dataAdapter(page).count == 0 && texts(page).contains("暂无学分") }
        main { assertEquals("累计学分  0", (field(page, "summary") as TextView).text.toString()) }
        main {
            AcademicReadRepository(AppCore.db).put(fixtureOwner, "CREDITS", """{"total":1,"rows":[{"sbxfdm":"last-credit","xmmc":"退出前记录","rdxf":1}]}""")
            page.invalidateData()
        }
        await { dataAdapter(page).count == 1 }
        main { AppCore.db.writableDatabase.delete("account", "username = ?", arrayOf(fixtureOwner)); page.resume() }
        await { dataAdapter(page).count == 0 && texts(page).any { "请先在设置中登录" in it } }
        main { assertEquals("累计学分  —", (field(page, "summary") as TextView).text.toString()) }
    }

    @Test fun largeFontCreditsKeepTitlesValuesAndFourDockEntriesInsideTheWindow() {
        seedReadCache()
        main { AppCore.prefs.appFontPercent = PrefsRepository.MAX_FONT_PERCENT }
        val original = activity
        main { original.recreate() }
        await { ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).filterIsInstance<MainActivity>()
            .firstOrNull { it !== original }?.let { activity = it; true } == true }
        main { more = field(activity, "morePage") as MorePage; (field(activity, "pill") as BottomPillBar).onTab!!(BottomPillBar.Tab.AGENDA) }
        select(MoreTab.CREDITS); val page = records(MoreTab.CREDITS)
        await { settled(page) && dataAdapter(page).count == 2 && list(page).childCount > 1 }
        for (position in 0..1) {
            main { list(page).setSelectionFromTop(list(page).headerViewsCount + position, list(page).paddingTop) }
            instrumentation.waitForIdleSync()
            screenshot("credits-font${PrefsRepository.MAX_FONT_PERCENT}-${activity.resources.configuration.screenWidthDp}dp-$position")
            main {
                descendants(list(page)).filterIsInstance<AcademicCardView>().forEach { card ->
                    val title = field(card, "title") as TextView
                    assertEquals("标题不省略", 0, (0 until title.lineCount).sumOf { title.layout.getEllipsisCount(it) })
                    assertTrue("卡片不超出可用页面", card.width <= page.width)
                    for (child in descendants(card).filterIsInstance<TextView>()) {
                        // TextView 的单行居中文字可能带内部 scrollX；使用其绘制坐标再转换。
                        val rect = android.graphics.Rect().also(child::getDrawingRect)
                        card.offsetDescendantRectToMyCoords(child, rect)
                        assertTrue("文字不能溢出卡片：${child.text} $rect / ${card.width}x${card.height}", rect.left >= 0 && rect.right <= card.width && rect.bottom <= card.height)
                    }
                }
                val dock = descendants(more).filterIsInstance<MoreTabDock>().single()
                assertEquals(4, descendants(dock).filterIsInstance<TextView>().size)
                assertTrue(dock.left >= 0 && dock.right <= more.width)
            }
        }
        screenshot("credits-font${PrefsRepository.MAX_FONT_PERCENT}-${activity.resources.configuration.screenWidthDp}dp")
    }

    @Test fun failedCreditRefreshKeepsTheLastSnapshotAndUsesGlobalFeedback() {
        seedReadCache(); select(MoreTab.CREDITS); val page = records(MoreTab.CREDITS)
        await { settled(page) && dataAdapter(page).count == 2 && field(page, "loading") == false }
        val cooldown = AppCore.engine.javaClass.getDeclaredField("cooldownUntil").apply { isAccessible = true }
        val previous = cooldown.getLong(AppCore.engine)
        try {
            cooldown.setLong(AppCore.engine, System.currentTimeMillis() + 300_000)
            main { (field(page, "refresh") as ViewGroup).getChildAt(0).performClick() }
            val feedback = refreshFeedbackOf(page)
            await { field(page, "loading") == false && feedback.isShown &&
                feedback.contentDescription?.contains("显示上次结果") == true }
            main {
                assertEquals(2, dataAdapter(page).count)
                assertTrue(texts(feedback).contains("访问受限"))
                assertFalse("提示托管于主窗口，切换子页仍可见", generateSequence(feedback as View) { it.parent as? View }.any { it === page })
            }
        } finally { cooldown.setLong(AppCore.engine, previous) }
    }

    @Test fun creditTotalChangesFromUnknownToZeroWhenAnEmptySnapshotArrives() {
        seedReadCache()
        val cooldown = AppCore.engine.javaClass.getDeclaredField("cooldownUntil").apply { isAccessible = true }
        val previous = cooldown.getLong(AppCore.engine)
        try {
            main { AppCore.db.writableDatabase.delete("academic_read_cache", "owner = ? AND kind = ?", arrayOf(fixtureOwner, "CREDITS")) }
            cooldown.setLong(AppCore.engine, System.currentTimeMillis() + 300_000)
            select(MoreTab.CREDITS); val page = records(MoreTab.CREDITS)
            await { settled(page) && field(page, "loading") == false && texts(page).any { "拒绝请求" in it } }
            main { assertEquals("累计学分  —", (field(page, "summary") as TextView).text.toString()) }
            main {
                AcademicReadRepository(AppCore.db).put(fixtureOwner, "CREDITS", """{"total":0,"rows":[]}""")
                AppCore.syncEngine.afterDataChange?.invoke(cn.wyu.timetable.sync.AcademicDataChange(recordKinds = setOf("CREDITS")))
            }
            await { field(page, "loading") == false && "暂无学分" in texts(page) }
            main {
                assertEquals(0, dataAdapter(page).count)
                assertEquals("累计学分  0", (field(page, "summary") as TextView).text.toString())
            }
        } finally { cooldown.setLong(AppCore.engine, previous) }
    }

    private fun chooseGradeSemester(page: View, code: String) {
        main { descendants(page).single { it.contentDescription?.startsWith("考试学期筛选") == true }.performClick() }
        await { dialogs().isNotEmpty() }
        main {
            val text = if (code.isEmpty()) "全部学期" else SemesterDiscovery.synthesizeLabel(code)
            descendants(dialogs().last().window!!.decorView).filterIsInstance<TextView>().single { it.text == text }.performClick()
        }
        await { dialogs().isEmpty() }
        await { field(requireNotNull(field(page, "rowMotion")), "running") == null && list(page).alpha == 1f &&
            descendants(page).filterIsInstance<AcademicFilterChip>().none { it.isTextTransitioning } }
    }

    private fun assertResultsTransition(page: View, action: () -> Unit) {
        val motion = requireNotNull(field(page, "rowMotion"))
        var cardMoving = false
        val observer = android.view.ViewTreeObserver.OnPreDrawListener {
            val shifts = (field(motion, "active") as List<*>).filterNotNull()
            cardMoving = cardMoving || shifts.any { shift ->
                val card = field(shift, "view") as? AcademicCardView
                card != null && kotlin.math.abs(card.translationY) > .5f && card.alpha in .01f.. .99f
            }
            assertEquals("列表背景和页头保持原位", 1f, list(page).alpha, 0f)
            true
        }
        main { page.viewTreeObserver.addOnPreDrawListener(observer) }
        try {
            action()
            await { cardMoving && field(motion, "running") == null }
        } finally {
            main { page.viewTreeObserver.removeOnPreDrawListener(observer) }
        }
    }
    @Test fun graduationFitnessUpdatesPartialAndCompleteScoresAndClearsOnLogout() {
        seedReadCache()
        fun save(scores: List<Int>) = main {
            val rows = JSONArray()
            scores.forEachIndexed { index, score -> rows.put(JSONObject().put("xnmc", "${2024 + index}-${2025 + index}学年")
                .put("zcj", score).put("dj", "良好").put("fhl", 4200).put("bmi", 20.3)) }
            AcademicReadRepository(AppCore.db).put(fixtureOwner, "FITNESS", JSONObject().put("total", rows.length())
                .put("rows", rows).toString())
        }
        save(listOf(60, 90)); select(MoreTab.FITNESS); val page = records(MoreTab.FITNESS)
        await { settled(page) && field(page, "loading") == false && (field(page, "summary") as TextView).text.startsWith("已获折算分  25 分") }
        for (night in listOf(false, true)) {
            main {
                val mode = if (night) "dark" else "light"
                AppCore.prefs.themeMode = mode
                MainActivity::class.java.getDeclaredMethod("requestTheme", String::class.java).apply { isAccessible = true }.invoke(activity, mode)
                list(page).setSelectionFromTop(0, list(page).paddingTop)
            }
            await { (field(activity, "themeAnimator") as? android.animation.ValueAnimator)?.isRunning != true && !list(page).isLayoutRequested }
            main {
                val summary = field(page, "summary") as TextView
                assertEquals("已获折算分  25 分\n尚缺大三、大四成绩", summary.text.toString())
                val bounds = android.graphics.Rect()
                assertTrue(summary.getGlobalVisibleRect(bounds))
                assertTrue("大字号下累计区域不横向溢出", bounds.width() <= page.width - dp(40))
            }
            val committed = java.util.concurrent.CountDownLatch(1)
            main { page.viewTreeObserver.registerFrameCommitCallback { committed.countDown() }; page.invalidate() }
            assertTrue(committed.await(3, java.util.concurrent.TimeUnit.SECONDS))
            instrumentation.uiAutomation.waitForIdle(100, 3_000)
            screenshot("fitness-graduation-${if (night) "dark" else "light"}")
        }
        save(listOf(60, 70, 80, 90)); main { more.refreshRecord(MoreTab.FITNESS) }
        await { field(page, "loading") == false && (field(page, "summary") as TextView).text.toString() == "毕业体测分  80 分" }
        save(emptyList()); main { more.refreshRecord(MoreTab.FITNESS) }
        await { field(page, "loading") == false && (field(page, "summary") as TextView).text.toString() == "毕业体测分  —\n暂无体测成绩" }
        save(listOf(90)); main { more.refreshRecord(MoreTab.FITNESS) }
        await { field(page, "loading") == false && (field(page, "summary") as TextView).text.startsWith("已获折算分  15 分") }
        main { AppCore.db.writableDatabase.delete("account", "username = ?", arrayOf(fixtureOwner)); page.resume() }
        await { field(page, "loading") == false && (field(page, "summary") as TextView).text.toString() == "毕业体测分  —" }
    }

    @Test fun readingCardsKeepTheirInformationAndSemanticColorsInBothThemes() {
        seedReadCache()
        main {
            AcademicReadRepository(AppCore.db).put(fixtureOwner, "FITNESS", """{"total":1,"gender":"MALE","rows":[
                {"xnmc":"2024-2025学年","zcj":88,"dj":"良好","sg":172,"tz":65,"bmi":21.5,"fhl":4200,
                 "ldty":235,"wsqq":15,"yytxs":10,"wsm":7.2,"p1000":222,"p1000Score":85}],
                "columns":{"p1000":"1000米跑成绩","p1000Score":"1000米跑评分"}}""")
        }
        for (tab in listOf(MoreTab.EXAMS, MoreTab.FITNESS, MoreTab.CREDITS)) {
            select(tab); val page = records(tab)
            await { settled(page) && field(page, "loading") == false && list(page).childCount > 1 }
            if (tab == MoreTab.FITNESS) showFitnessCards(page)
            for (night in listOf(false, true)) {
                main {
                    val mode = if (night) "dark" else "light"
                    AppCore.prefs.themeMode = mode
                    MainActivity::class.java.getDeclaredMethod("requestTheme", String::class.java).apply { isAccessible = true }.invoke(activity, mode)
                    list(page).setSelectionFromTop(0, list(page).paddingTop)
                }
                await { (field(activity, "themeAnimator") as? android.animation.ValueAnimator)?.isRunning != true && !list(page).isLayoutRequested }
                main {
                    val cards = descendants(list(page)).filter { it is AcademicCardView || it is FitnessCardView }
                    assertTrue(cards.isNotEmpty())
                    for (card in cards) {
                        assertTrue("阅读卡片保留普通底色", card.background is android.graphics.drawable.GradientDrawable)
                        for (text in descendants(card).filterIsInstance<TextView>().filter { it.isShown }) {
                            val rect = android.graphics.Rect().also(text::getDrawingRect)
                            (card as ViewGroup).offsetDescendantRectToMyCoords(text, rect)
                            assertTrue("${tab.label}文字不能横向溢出：${text.text}", rect.left >= 0 && rect.right <= card.width)
                            assertTrue("${tab.label}文字不能纵向溢出：${text.text}", rect.top >= 0 && rect.bottom <= card.height)
                            assertEquals("信息不能省略", 0, (0 until text.lineCount).sumOf { text.layout.getEllipsisCount(it) })
                        }
                        val title = field(card, "title") as TextView
                        val result = field(card, if (card is FitnessCardView) "total" else "hero") as TextView
                        fun bounds(view: View) = android.graphics.Rect().also {
                            view.getDrawingRect(it); (card as ViewGroup).offsetDescendantRectToMyCoords(view, it)
                        }
                        assertFalse("名称和结果不能相互覆盖", android.graphics.Rect.intersects(bounds(title), bounds(result)))
                        val surface = androidx.core.graphics.ColorUtils.compositeColors(activity.getColor(R.color.surface), activity.getColor(R.color.app_bg))
                        assertTrue("主要结果在深浅主题均清晰", androidx.core.graphics.ColorUtils.calculateContrast(result.currentTextColor, surface) >= 4.5)
                        if (card is FitnessCardView) {
                            assertEquals("体测评级与总分使用同一语义颜色", result.currentTextColor, (field(card, "grade") as TextView).currentTextColor)
                            assertTrue(texts(card).contains("03'42″"))
                            assertTrue(texts(card).contains("室内项目")); assertTrue(texts(card).contains("室外项目"))
                        }
                    }
                }
                val committed = java.util.concurrent.CountDownLatch(1)
                main { page.viewTreeObserver.registerFrameCommitCallback { committed.countDown() }; page.invalidate() }
                assertTrue(committed.await(3, java.util.concurrent.TimeUnit.SECONDS))
                instrumentation.uiAutomation.waitForIdle(100, 3_000)
                screenshot("cards-${tab.name.lowercase()}-${if (night) "dark" else "light"}-${activity.resources.configuration.screenWidthDp}dp")
            }
        }
    }

    private fun screenshot(name: String) {
        val image = instrumentation.uiAutomation.takeScreenshot()!!
        java.io.File(activity.getExternalFilesDir(null), "$name.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }; image.recycle()
    }
    private fun select(tab: MoreTab) = main { descendants(more).filterIsInstance<TextView>().single { it.contentDescription == "更多：${tab.label}" }.performClick() }
    private fun records(tab: MoreTab): AcademicRecordPage { lateinit var page: AcademicRecordPage
        await { descendants(more).filterIsInstance<AcademicRecordPage>().firstOrNull { it.tab == tab }?.let { page = it; true } == true }; return page }
    private fun recordsOrNull(tab: MoreTab) = descendants(more).filterIsInstance<AcademicRecordPage>().firstOrNull { it.tab == tab }
    private fun recordExecutor(page: AcademicRecordPage) = field(page, "executor") as ExecutorService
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

    private fun showFitnessCards(page: AcademicRecordPage) {
        await { settled(page) && field(page, "loading") == false }
        main { if (field(page, "fitnessByProject") == true) (field(page, "fitnessMode") as View).performClick() }
        await { descendants(page).any { it is FitnessCardView } }
    }

    @Test fun semesterMarkersCoverAllExamAndCreditPeriodsWithoutMixingApplicationDates() {
        seedReadCache(); select(MoreTab.EXAMS)
        val exams = records(MoreTab.EXAMS)
        await { settled(exams) && field(exams, "loading") == false }
        chooseGradeSemester(exams, "")
        main {
            val cards = (0 until dataAdapter(exams).count).map { dataAdapter(exams).getView(it, null, list(exams)) }
                .filterIsInstance<AcademicCardView>()
            assertTrue(cards.isNotEmpty())
            assertTrue(cards.all { it.boundContent?.semester != null })
            assertEquals(setOf("202601", "202502"), cards.mapNotNull { it.boundContent?.semester?.code }.toSet())
            assertTrue(cards.all { it.boundContent!!.footer.none { c -> c == '年' } })
        }
        select(MoreTab.CREDITS); val credits = records(MoreTab.CREDITS)
        await { settled(credits) && field(credits, "loading") == false }
        main {
            val cards = (0 until dataAdapter(credits).count).map { dataAdapter(credits).getView(it, null, list(credits)) as AcademicCardView }
            assertEquals(setOf("203001", "203002"), cards.mapNotNull { it.boundContent?.semester?.code }.toSet())
            assertTrue(cards.none { it.boundContent!!.semester!!.inferred })
            assertTrue(cards.all { texts(it).any { text -> text == "第一学期" || text == "第二学期" } })
        }
    }

    private fun seedHistoryRecords(count: Int = 3) = main {
        val rows = JSONArray()
        repeat(count) { index ->
            val year = 2024 + index
            rows.put(JSONObject().put("xnmc", "$year-${year + 1}学年").put("date", "$year-11-01")
                .put("zcj", 80 + index).put("dj", "良好").put("fhl", 4200 + index * 100)
                .put("wsm", 7.8 - index * .1).put("sg", 172).put("tz", 65))
        }
        AcademicReadRepository(AppCore.db).put(fixtureOwner, "FITNESS", JSONObject().put("total", rows.length())
            .put("gender", "MALE").put("rows", rows).put("columns", JSONObject().put("date", "测试日期")).toString())
    }

    private fun showFitnessProject(page: AcademicRecordPage, name: String): cn.wyu.timetable.ui.academic.FitnessHistoryCardView {
        main {
            val items = field(page, "visibleItems") as List<*>
            val index = items.indexOfFirst { (it as? cn.wyu.timetable.ui.academic.AcademicListItem.FitnessProject)?.history?.name == name }
            assertTrue("项目需要出现在历史列表", index >= 0)
            list(page).setSelectionFromTop(index + list(page).headerViewsCount, list(page).paddingTop)
        }
        lateinit var card: cn.wyu.timetable.ui.academic.FitnessHistoryCardView
        await { descendants(page).filterIsInstance<cn.wyu.timetable.ui.academic.FitnessHistoryCardView>()
            .firstOrNull { it.boundContent?.name == name }?.let { card = it; true } == true }
        main {
            val body = field(card, "body") as cn.wyu.timetable.ui.academic.AcademicRevealFrame
            if (body.revealFraction == 0f) (field(card, "header") as View).performClick()
        }
        await { (field(card, "body") as cn.wyu.timetable.ui.academic.AcademicRevealFrame).let {
            !it.isTransitioning && it.revealFraction == 1f } }
        return card
    }

    @Test fun draggingFitnessReadingModeDrawsOutsideTheHeaderAndRestoresItsLayer() {
        seedReadCache(); select(MoreTab.FITNESS)
        val page = records(MoreTab.FITNESS)
        val action = field(page, "fitnessMode") as AcademicFilterChip
        await { settled(page) && action.width > 0 && field(page, "loading") == false }
        lateinit var header: View
        val area = android.graphics.Rect()
        var border = 0
        main {
            header = generateSequence<View>(action) { it.parent as? View }.first { it.parent === list(page) }
            val position = IntArray(2)
            header.getLocationOnScreen(position)
            border = position[0] + header.width
            assertTrue(action.getGlobalVisibleRect(area))
            action.overlay.add(android.graphics.drawable.ColorDrawable(android.graphics.Color.GREEN).apply {
                setBounds(0, 0, action.width, action.height)
            })
        }
        val down = SystemClock.uptimeMillis()
        fun send(type: Int, dx: Float = 0f) {
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), type,
                area.exactCenterX() + dx, area.exactCenterY(), 0)
            event.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
            instrumentation.sendPointerSync(event); event.recycle()
        }
        send(MotionEvent.ACTION_DOWN)
        try {
            await { action.isPressed }
            Thread.sleep(android.view.ViewConfiguration.getLongPressTimeout().toLong() + 40)
            send(MotionEvent.ACTION_MOVE, dp(160).toFloat())
            await { action.translationX >= dp(8) }
            var sampleY = 0
            main {
                val position = IntArray(2)
                action.getLocationOnScreen(position)
                sampleY = position[1] + action.height / 2
                assertTrue("按钮需要跨出标题区右边缘", position[0] + action.width * action.scaleX > border + dp(1))
            }
            var outside = 0
            for (frame in 0..7) {
                Thread.sleep(100)
                val bitmap = instrumentation.uiAutomation.takeScreenshot()
                try { outside = bitmap.getPixel(border + dp(1), sampleY) } finally { bitmap.recycle() }
                if (outside == android.graphics.Color.GREEN) break
            }
            assertEquals("体测阅读方式按钮拖出标题区后仍应完整绘制", android.graphics.Color.GREEN, outside)
            main { assertTrue("标题行在相邻卡片之上绘制", header.z > list(page).getChildAt(1).z) }
        } finally { send(MotionEvent.ACTION_CANCEL) }
        await { action.translationX == 0f && action.translationZ == 0f && header.translationZ == 0f }
        main { action.performClick() }
        await { field(page, "fitnessByProject") == false && descendants(page).any { it is FitnessCardView } }
    }

    @Test fun fitnessProjectHistoryKeepsGrowingAndRestoresTheExpandedProject() {
        seedReadCache(); seedHistoryRecords(); select(MoreTab.FITNESS)
        var page = records(MoreTab.FITNESS)
        await { settled(page) && field(page, "loading") == false }
        var card = showFitnessProject(page, "肺活量")
        var original = emptyList<cn.wyu.timetable.data.FitnessHistoryEntry>()
        main {
            original = card.boundContent!!.entries
            val header = field(card, "header") as View
            assertEquals("标题区不显示学期或成绩", listOf("肺活量"),
                descendants(header).filterIsInstance<TextView>().map { it.text.toString() }.toList())
            val titleGroup = (field(card, "title") as View).parent as View
            assertEquals("项目名和箭头作为整体居中", header.width / 2f,
                titleGroup.left + titleGroup.width / 2f, 1f)
            assertEquals(listOf("4200", "4300", "4400"), original.map { it.result?.value })
            assertFalse("历史按项目纵向阅读", descendants(page).any { it is android.widget.HorizontalScrollView })
        }
        seedHistoryRecords(12); main { page.invalidateData() }
        await { field(page, "loading") == false && descendants(page)
            .filterIsInstance<cn.wyu.timetable.ui.academic.FitnessHistoryCardView>()
            .any { it.boundContent?.name == "肺活量" && it.boundContent?.entries?.size == 12 } }
        card = showFitnessProject(page, "肺活量")
        main {
            assertEquals(original, card.boundContent!!.entries.take(original.size))
            assertEquals("5300", card.boundContent!!.entries.last().result!!.value)
            assertEquals(12, (field(card, "entries") as Map<*, *>).size)
        }
        val expanded = field(page, "expandedFitnessProject")
        showFitnessCards(page)
        main { (field(page, "fitnessMode") as View).performClick() }
        await { descendants(page).any { it is cn.wyu.timetable.ui.academic.FitnessHistoryCardView } }
        val previous = activity
        main { previous.recreate() }
        await { ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).filterIsInstance<MainActivity>()
            .firstOrNull { it !== previous }?.let { activity = it; true } == true }
        main { more = field(activity, "morePage") as MorePage }
        select(MoreTab.FITNESS); page = records(MoreTab.FITNESS)
        await { settled(page) && field(page, "loading") == false }
        main { assertEquals(expanded, field(page, "expandedFitnessProject")) }
        assertEquals(12, showFitnessProject(page, "肺活量").boundContent!!.entries.size)
    }

    @Test fun fitnessProjectHistoryFitsTwelvePeriodsAtLargeFontInBothThemes() {
        seedReadCache(); seedHistoryRecords(12)
        main { AppCore.prefs.appFontPercent = 130 }
        val original = activity
        main { original.recreate() }
        await { ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).filterIsInstance<MainActivity>()
            .firstOrNull { it !== original }?.let { activity = it; true } == true }
        main { more = field(activity, "morePage") as MorePage }
        select(MoreTab.FITNESS); val page = records(MoreTab.FITNESS)
        await { settled(page) && field(page, "loading") == false }
        val card = showFitnessProject(page, "肺活量")
        for (night in listOf(false, true)) {
            main {
                val mode = if (night) "dark" else "light"
                AppCore.prefs.themeMode = mode
                MainActivity::class.java.getDeclaredMethod("requestTheme", String::class.java).apply { isAccessible = true }.invoke(activity, mode)
            }
            await { (field(activity, "themeAnimator") as? android.animation.ValueAnimator)?.isRunning != true && !list(page).isLayoutRequested }
            main {
                assertTrue(card.width <= page.width)
                assertEquals(12, (field(card, "entries") as Map<*, *>).size)
                descendants(card).filterIsInstance<TextView>().filter { it.isShown }.forEach {
                    val rect = android.graphics.Rect().also(it::getDrawingRect)
                    card.offsetDescendantRectToMyCoords(it, rect)
                    assertTrue("历史文本不横向溢出：${it.text}", rect.left >= 0 && rect.right <= card.width)
                    assertEquals("历次成绩完整展示", 0, (0 until it.lineCount).sumOf { line -> it.layout.getEllipsisCount(line) })
                    assertTrue(it.layout.height <= it.height - it.paddingTop - it.paddingBottom)
                }
            }
            SystemClock.sleep(600)
        }
    }
}
