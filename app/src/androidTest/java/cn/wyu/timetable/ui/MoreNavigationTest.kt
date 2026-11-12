package cn.wyu.timetable.ui

import android.app.Dialog
import android.content.Intent
import android.graphics.Bitmap
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.ListView
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.MainActivity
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
        }
        activity = instrumentation.startActivitySync(Intent(instrumentation.targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
        main {
            (field(activity, "pill") as BottomPillBar).onTab!!(BottomPillBar.Tab.AGENDA)
            more = field(activity, "morePage") as MorePage
        }
        await { settled(more) }
    }

    @After fun tearDown() = main {
        if (::activity.isInitialized) { GlassDialog.dismissAll(activity); activity.finish() }
        if (ownsAccount) {
            AppCore.db.writableDatabase.delete("account", "username = ?", arrayOf(fixtureOwner))
            AppCore.db.writableDatabase.delete("academic_read_cache", "owner = ?", arrayOf(fixtureOwner))
        }
        saved.forEach { (key, value) -> AppCore.prefs.putString(key, value) }
    }

    @Test fun topDockFitsFiveAccessibleTargetsAndIsVisuallySmallerThanTheBottomDock() {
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
        }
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
        await { list(page).adapter.count == 122 && settled(page) }
        main { assertTrue(texts(page).contains("0")); assertTrue(texts(page).contains("优秀")); assertTrue(list(page).childCount < 20) }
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
        await { list(page).adapter.count == 122 }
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
            assertTrue(texts(page).any { "肺活量" in it && "4200" in it })
            assertFalse(descendants(page).any { it.contentDescription?.contains("学期筛选") == true })
        }
        screenshot("more400-fitness")
    }

    @Test fun recreationOnSettingsRestoresTheHiddenMoreTabAndAgendaDateWhenOpenedLater() {
        seedReadCache()
        val preview = LocalDate.of(2030, 4, 18)
        main { more.openAgenda(preview) }
        select(MoreTab.GRADES)
        val page = records(MoreTab.GRADES)
        await { list(page).adapter.count == 122 && settled(page) }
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
        await { list(page).adapter.count == 122 }
        main { AppCore.db.writableDatabase.delete("account", "username = ?", arrayOf(fixtureOwner)); page.resume() }
        await { list(page).adapter.count == 0 && texts(page).any { it.contains("请先在设置中登录") } }
    }

    private fun seedReadCache() = main {
        assumeTrue("仅在无真实账号的独立模拟器中放入模拟记录", AppCore.account.get() == null)
        AppCore.account.save(fixtureOwner, "界面样例", null, null); ownsAccount = true
        val rows = JSONArray()
        rows.put(JSONObject().put("kcmc", "数据结构").put("zcj", 0).put("xnxqdm", "202601").put("xf", "3"))
        rows.put(JSONObject().put("kcmc", "软件工程").put("zcj", "优秀").put("xnxqdm", "202502").put("xf", "2"))
        for (i in 0 until 120) rows.put(JSONObject().put("kcmc", "课程样例 ${i + 1}").put("zcj", 80 + i % 20)
            .put("xnxqdm", if (i % 2 == 0) "202601" else "202502").put("xf", "2"))
        val cache = AcademicReadRepository(AppCore.db)
        cache.put(fixtureOwner, "GRADES", JSONObject().put("rows", rows).put("total", rows.length()).toString())
        cache.put(fixtureOwner, "FITNESS", """{"total":1,"rows":[{"xnmc":"2026学年","zcj":88,"fhl":4200,"bmi":20.3}],"columns":{}}""")
    }

    private fun chooseGradeSemester(page: View, code: String) {
        main { descendants(page).filterIsInstance<TextView>().single { it.contentDescription?.startsWith("成绩学期筛选") == true }.performClick() }
        await { dialogs().isNotEmpty() }
        main {
            val text = if (code.isEmpty()) "全部学期" else SemesterDiscovery.synthesizeLabel(code)
            descendants(dialogs().last().window!!.decorView).filterIsInstance<TextView>().single { it.text == text }.performClick()
        }
        await { dialogs().isEmpty() }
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
