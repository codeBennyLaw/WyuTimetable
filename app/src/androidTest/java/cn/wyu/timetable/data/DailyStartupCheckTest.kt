package cn.wyu.timetable.data

import androidx.test.platform.app.InstrumentationRegistry
import cn.wyu.timetable.auth.SessionManager
import cn.wyu.timetable.net.HttpEngine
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
import java.util.concurrent.atomic.AtomicReference

class DailyStartupCheckTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val today = "2026-12-08"

    @Test fun claimedDateSurvivesReopeningAndIsScopedToAccount() {
        val database = "daily-scan-${UUID.randomUUID()}.db"
        try {
            TimetableDb(context, database).use { db ->
                val prefs = PrefsRepository(db)
                AccountRepository(db).save("fixture-a", "", null, null)
                assertTrue(StartupChangeScanner.claimDay(db, prefs, today, "fixture-a"))
                // 模拟申请后进程退出，本次检查没有提交任何远端结果。
            }
            TimetableDb(context, database).use { db ->
                val prefs = PrefsRepository(db)
                val account = AccountRepository(db)
                assertFalse(StartupChangeScanner.claimDay(db, prefs, today, "fixture-a"))
                account.save("fixture-b", "", null, null)
                assertFalse(StartupChangeScanner.claimDay(db, prefs, "2026-12-09", "fixture-a"))
                assertTrue(StartupChangeScanner.claimDay(db, prefs, today, "fixture-b"))
                account.clearSession()
                assertFalse(StartupChangeScanner.claimDay(db, prefs, "2026-12-09", "fixture-b"))
                account.save("fixture-a", "", null, null)
                assertFalse(StartupChangeScanner.claimDay(db, prefs, today, "fixture-a"))
                assertTrue(StartupChangeScanner.claimDay(db, prefs, "2026-12-09", "fixture-a"))
                prefs.putString(StartupChangeScanner.scheduleCheckedKey("fixture-c"), today)
                account.save("fixture-c", "", null, null)
                assertFalse(StartupChangeScanner.claimDay(db, prefs, today, "fixture-c"))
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
                val engine = SyncEngine(db, TimetableRepository(db, DaySwapStore(context, database)), ExamRepository(db),
                    prefs, SessionManager(account))
                try {
                    val idle = CountDownLatch(1)
                    engine.addObserver(object : SyncEngine.Listener {
                        override fun onRunningChanged(running: Boolean) { if (!running) idle.countDown() }
                    })
                    account.save("fixture-a", "", null, null)
                    checkNotNull(engine.acquireReadRefresh()).use {
                        assertFalse(engine.scanDailyChanges(today, "fixture-a", {}, ::unexpectedResult))
                        assertFalse(StartupChangeScanner.wasAttempted(db, today, "fixture-a"))
                    }
                    assertTrue(idle.await(5, TimeUnit.SECONDS))
                    assertTrue(StartupChangeScanner.claimDay(db, prefs, today, "fixture-a"))
                    assertTrue(engine.scanDailyChanges(today, "fixture-a", {}, ::unexpectedResult))
                    assertFalse(engine.isRunning)
                } finally {
                    engine.dispose()
                }
            }
        } finally {
            context.deleteDatabase(database)
        }
    }

    @Test fun scansFourSourcesInOrderAndKeepsFailureAttemptForTheDay() {
        val database = "daily-scan-${UUID.randomUUID()}.db"
        try {
            TimetableDb(context, database).use { db ->
                val prefs = PrefsRepository(db)
                val account = AccountRepository(db)
                account.save("fixture-a", "", null, null)
                val requests = mutableListOf<String>()
                val session = SessionManager(account, engineFor = { jar -> HttpEngine(jar) { url ->
                    requests += url.path
                    DailyPortalResponse(url, when {
                        url.path.endsWith("welcome.page") -> "userName: '测试账号'"
                        url.path.endsWith("getCalendarWeekDatas") -> """{"code":0,"data":[]}"""
                        url.path.contains("/xstccj") && url.path.endsWith("/datas") -> "{}"
                        url.path.endsWith("Datas") || url.path.endsWith("datas") || url.path.endsWith("paginateXsksrw") ->
                            """{"total":0,"rows":[]}"""
                        else -> ""
                    })
                } })
                val engine = SyncEngine(db, TimetableRepository(db, DaySwapStore(context, database)), ExamRepository(db),
                    prefs, session)
                try {
                    val phases = mutableListOf<DailyScanPhase>()
                    val idle = CountDownLatch(1)
                    val result = AtomicReference<DailyScanResult>()
                    engine.addObserver(object : SyncEngine.Listener {
                        override fun onRunningChanged(running: Boolean) { if (!running) idle.countDown() }
                    })
                    assertTrue(engine.scanDailyChanges(today, "fixture-a", { phases += it }, result::set))
                    assertTrue(idle.await(15, TimeUnit.SECONDS))
                    assertEquals(DailyScanPhase.entries, phases)
                    assertEquals("体测检测失败", result.get().warning)
                    assertTrue(result.get().partialFailure)
                    assertFalse(result.get().changes.hasChanges)
                    assertEquals(1, requests.count { it.endsWith("getCalendarWeekDatas") })
                    assertTrue(requests.any { it.contains("/xscxxf/") && it.endsWith("/datas") })
                    assertTrue(engine.scanDailyChanges(today, "fixture-a", {}, ::unexpectedResult))
                    assertFalse(engine.isRunning)
                } finally {
                    engine.dispose()
                }
            }
        } finally {
            context.deleteDatabase(database)
        }
    }

    private fun unexpectedResult(result: DailyScanResult): Unit = error("意外执行扫描 $result")

    private class DailyPortalResponse(url: URL, private val body: String) : HttpURLConnection(url) {
        override fun connect() = Unit
        override fun disconnect() = Unit
        override fun usingProxy() = false
        override fun getResponseCode() = 200
        override fun getHeaderFields() = emptyMap<String, List<String>>()
        override fun getInputStream() = ByteArrayInputStream(body.toByteArray())
        override fun getOutputStream() = ByteArrayOutputStream()
    }
}
