package cn.wyu.timetable.data

import androidx.test.platform.app.InstrumentationRegistry
import cn.wyu.timetable.auth.SessionManager
import cn.wyu.timetable.net.HttpEngine
import cn.wyu.timetable.net.PortalIssue
import cn.wyu.timetable.sync.DailyScanPhase
import cn.wyu.timetable.sync.DailyScanResult
import cn.wyu.timetable.sync.StartupChangeScanner
import cn.wyu.timetable.sync.SyncEngine
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

class DailyStartupCheckTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val today = "2026-12-08"

    @Test fun oldAttemptAndIndividualSourceMarkersDoNotCountAsCompletion() {
        val database = "daily-scan-${UUID.randomUUID()}.db"
        try {
            TimetableDb(context, database).use { db ->
                val prefs = PrefsRepository(db)
                assertTrue(prefs.dailyQueryEnabled)
                prefs.dailyQueryEnabled = false
                AccountRepository(db).save("fixture-a", "", null, null)
                prefs.putString("dailyScanAttempted:fixture-a", today)
                prefs.putString(StartupChangeScanner.scheduleCheckedKey("fixture-a"), today)
            }
            TimetableDb(context, database).use { db ->
                val prefs = PrefsRepository(db)
                assertFalse(prefs.dailyQueryEnabled)
                assertFalse(StartupChangeScanner.hasCompleted(prefs, today, "fixture-a"))
            }
        } finally {
            context.deleteDatabase(database)
        }
    }

    @Test fun occupiedSyncDoesNotConsumeTodaysScan() {
        val database = "daily-scan-${UUID.randomUUID()}.db"
        try {
            TimetableDb(context, database).use { db ->
                val prefs = PrefsRepository(db)
                val account = AccountRepository(db)
                val session = SessionManager(account)
                val engine = SyncEngine(db, TimetableRepository(db, DaySwapStore(context, database)), ExamRepository(db),
                    prefs, session)
                try {
                    val idle = CountDownLatch(1)
                    engine.addObserver(object : SyncEngine.Listener {
                        override fun onRunningChanged(running: Boolean) { if (!running) idle.countDown() }
                    })
                    account.save("fixture-a", "", null, null)
                    checkNotNull(engine.acquireReadRefresh()).use {
                        assertFalse(engine.scanDailyChanges(today, "fixture-a", session.engine, { true }, {}, ::unexpectedResult))
                        assertFalse(engine.hasCompletedDailyScan(today, "fixture-a"))
                    }
                    assertTrue(idle.await(5, TimeUnit.SECONDS))
                    assertFalse(engine.hasCompletedDailyScan(today, "fixture-a"))
                    assertFalse(engine.isRunning)
                } finally {
                    engine.dispose()
                }
            }
        } finally {
            context.deleteDatabase(database)
        }
    }

    @Test fun failureCanRetryAndCompletionSurvivesSameDayReloginAndReopen() {
        val database = "daily-scan-${UUID.randomUUID()}.db"
        try {
            TimetableDb(context, database).use { db ->
                val prefs = PrefsRepository(db)
                val account = AccountRepository(db)
                account.save("fixture-a", "", null, null)
                val requests = mutableListOf<String>()
                val verified = AtomicBoolean(false)
                val expireDuringSchedule = AtomicBoolean(false)
                val expireAtGrades = AtomicBoolean(false)
                val fitnessBody = AtomicReference("{}")
                val session = SessionManager(account, engineFor = { jar -> HttpEngine(jar) { url ->
                    requests += url.path
                    if (url.path.endsWith("getCalendarWeekDatas") && expireDuringSchedule.get()) {
                        verified.set(false)
                    }
                    if (url.path.endsWith("/xskccj/main.page") && expireAtGrades.get()) {
                        return@HttpEngine DailyPortalResponse(url, "", 401)
                    }
                    DailyPortalResponse(url, when {
                        url.path.endsWith("welcome.page") -> "userName: '测试账号'"
                        url.path.endsWith("getCalendarWeekDatas") -> """{"code":0,"data":[]}"""
                        url.path.contains("/xstccj") && url.path.endsWith("/datas") -> fitnessBody.get()
                        url.path.endsWith("Datas") || url.path.endsWith("datas") || url.path.endsWith("paginateXsksrw") ->
                            """{"total":0,"rows":[]}"""
                        else -> ""
                    })
                } })
                val engine = SyncEngine(db, TimetableRepository(db, DaySwapStore(context, database)), ExamRepository(db),
                    prefs, session)
                try {
                    val phases = mutableListOf<DailyScanPhase>()
                    val idle = AtomicReference(CountDownLatch(1))
                    val result = AtomicReference<DailyScanResult>()
                    engine.addObserver(object : SyncEngine.Listener {
                        override fun onRunningChanged(running: Boolean) { if (!running) idle.get().countDown() }
                    })
                    fun scan(expectedPhases: List<DailyScanPhase>? = DailyScanPhase.entries) {
                        phases.clear()
                        idle.set(CountDownLatch(1))
                        assertTrue(engine.scanDailyChanges(today, "fixture-a", session.engine, verified::get,
                            { phases += it }, result::set))
                        assertTrue(idle.get().await(15, TimeUnit.SECONDS))
                        if (expectedPhases != null) assertEquals(expectedPhases, phases)
                    }
                    assertTrue(engine.scanDailyChanges(today, "fixture-a", session.engine, verified::get,
                        { error("未校验会话不应上报进度") }, ::unexpectedResult))
                    assertFalse(engine.isRunning)
                    assertTrue(requests.isEmpty())
                    verified.set(true)
                    prefs.dailyQueryEnabled = false
                    assertTrue(engine.scanDailyChanges(today, "fixture-a", session.engine, verified::get,
                        { error("每日变更检查关闭时不应上报进度") }, ::unexpectedResult))
                    assertFalse(engine.isRunning)
                    assertTrue(requests.isEmpty())
                    assertFalse(engine.hasCompletedDailyScan(today, "fixture-a"))
                    prefs.dailyQueryEnabled = true
                    expireDuringSchedule.set(true)
                    scan(expectedPhases = null)
                    assertNull(result.get())
                    assertTrue(phases.all { it == DailyScanPhase.SCHEDULE })
                    assertFalse(requests.any { it.contains("/xstccj") })
                    assertFalse(engine.hasCompletedDailyScan(today, "fixture-a"))
                    verified.set(true)
                    expireDuringSchedule.set(false)
                    expireAtGrades.set(true)
                    scan(listOf(DailyScanPhase.SCHEDULE, DailyScanPhase.EXAMS))
                    assertEquals(PortalIssue.EXPIRED, result.get().error)
                    assertFalse(requests.any { it.contains("/xstccj") || it.contains("/xscxxf") })
                    assertFalse(engine.hasCompletedDailyScan(today, "fixture-a"))
                    expireAtGrades.set(false)
                    scan()
                    assertEquals("体测检测失败", result.get().warning)
                    assertTrue(result.get().partialFailure)
                    assertFalse(result.get().changes.hasChanges)
                    assertFalse(engine.hasCompletedDailyScan(today, "fixture-a"))
                    fitnessBody.set("""{"total":0,"rows":[]}""")
                    scan()
                    assertNull(result.get().warning)
                    assertTrue(engine.hasCompletedDailyScan(today, "fixture-a"))
                    assertEquals(1, requests.count { it.endsWith("getCalendarWeekDatas") })
                    assertEquals(2, requests.count { it.contains("/xstccj") && it.endsWith("/datas") })
                    assertTrue(requests.any { it.contains("/xscxxf/") && it.endsWith("/datas") })
                    val count = requests.size
                    account.clearSession()
                    account.save("fixture-a", "", null, null)
                    assertTrue(engine.scanDailyChanges(today, "fixture-a", session.engine, verified::get, {}, ::unexpectedResult))
                    assertFalse(engine.isRunning)
                    assertEquals(count, requests.size)
                } finally {
                    engine.dispose()
                }
            }
            TimetableDb(context, database).use { db ->
                val prefs = PrefsRepository(db)
                assertTrue(StartupChangeScanner.hasCompleted(prefs, today, "fixture-a"))
                assertFalse(StartupChangeScanner.hasCompleted(prefs, today, "fixture-b"))
                assertFalse(StartupChangeScanner.hasCompleted(prefs, "2026-12-09", "fixture-a"))
            }
        } finally {
            context.deleteDatabase(database)
        }
    }

    private fun unexpectedResult(result: DailyScanResult?): Unit = error("意外执行扫描 $result")

    private class DailyPortalResponse(url: URL, private val body: String, private val status: Int = 200) : HttpURLConnection(url) {
        override fun connect() = Unit
        override fun disconnect() = Unit
        override fun usingProxy() = false
        override fun getResponseCode() = status
        override fun getHeaderFields() = emptyMap<String, List<String>>()
        override fun getInputStream() = ByteArrayInputStream(body.toByteArray())
        override fun getOutputStream() = ByteArrayOutputStream()
    }
}
