package cn.wyu.timetable.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.wyu.timetable.auth.SessionManager
import cn.wyu.timetable.net.HttpEngine
import cn.wyu.timetable.sync.CourseKeys
import cn.wyu.timetable.net.AcademicApiClient
import cn.wyu.timetable.sync.ColdStartScheduleCheck
import cn.wyu.timetable.sync.StartupChanges
import cn.wyu.timetable.sync.SyncEngine
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit.SECONDS
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.atomic.AtomicInteger

@RunWith(AndroidJUnit4::class)
class PortalRefreshEntryTest {
    @Test fun initialSyncRepairsPartialUpgradeAndResumesWithoutOverwritingImportedTerms() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "legacy-refresh-${UUID.randomUUID()}"
        val semester = "202501"
        val summer = "202303"
        val saved = "202401"
        val omitted = "202502"
        val current = "202601"
        val monday = LocalDate.parse("2025-09-08")
        val owner = "3124000000"
        try {
            TimetableDb(context, "$name.db").use { db ->
                val account = AccountRepository(db)
                val swaps = DaySwapStore(context, name)
                val courses = TimetableRepository(db, swaps)
                val prefs = PrefsRepository(db)
                val today = LocalDate.parse("2026-12-02")
                val portal = AtomicReference<Map<String, String>>(mapOf(semester to "{}"))
                val requested = mutableListOf<String>()
                val requestSemester = AtomicReference("")
                val optionsMarkup = """<select name="xnxqdm">
                    <option value="202302">2023-2024-2</option>
                    <option value="202501">2025-2026-1</option>
                    <option value="$summer">2024年夏季学期</option>
                    </select>""".trimIndent()
                val options = AtomicReference(optionsMarkup)
                val dates = JSONArray((1..7).map { day -> JSONObject().put("xqmc", day)
                    .put("rq", monday.plusDays(day - 1L).toString()) }).toString()
                val session = SessionManager(account, engineFor = { jar -> HttpEngine(jar) { url ->
                    Response(url, when (url.path.substringAfterLast('/')) {
                        "welcome.page" -> "userName: '样例'"
                        "week.page" -> {
                            requestSemester.set(url.query.substringAfter("xnxqdm=").substringBefore('&'))
                            options.get()
                        }
                        "getCalendarWeekDatas" -> {
                            val code = requestSemester.get()
                            requested += code
                            portal.get()[code] ?: """{"code":0,"data":[]}"""
                        }
                        "getDatesOfWeek" -> dates
                        "paginateXsksrw", "xsjxjhDatas", "kccjDatas" -> """{"total":0,"rows":[]}"""
                        else -> ""
                    })
                } })
                val engine = SyncEngine(db, courses, ExamRepository(db), prefs, session, refreshBackground = {})
                try {
                    val old = StoredCourse(semester = semester, week = 1, dayOfWeek = 1,
                        periodStart = 1, periodEnd = 1, periods = setOf(1), name = "历史来源课",
                        date = monday.toString(), location = "归属不明的本地编辑",
                        userState = StoredCourse.STATE_EDITED)
                    val legacyId = courses.insertUnownedLegacy(old)
                    val manualId = courses.insert(old.copy(name = "手动课", periodStart = 3, periodEnd = 3,
                        periods = setOf(3), origin = StoredCourse.ORIGIN_MANUAL))
                    swaps.save(checkNotNull(DaySwapPlan().add(monday.toString(), monday.plusWeeks(1).toString())))
                    assertFalse(engine.syncInitialTimetables(owner, today))
                    account.save(owner, "样例", null, null)
                    // 5.0.0 的已完成及同日尝试标记不能掩盖实际缺少的学期。
                    prefs.putString("initialTimetableSync:$owner", "1")
                    prefs.putString("initialTimetableAttempt:$owner", today.toString())
                    courses.upsertSemester(SemesterInfo(saved, "已导入的第一学期", true, 1, 123L))
                    val editedId = courses.insert(old.copy(semester = saved, name = "已编辑的第一学期课程"))
                    assertNull(courses.semesterLabel(semester))
                    assertTrue(courses.weekDates(semester, 1).isEmpty())
                    assertTrue(courses.apiRows(semester).isEmpty())

                    fun restore(manual: Boolean = false, day: LocalDate = today, onDone: (String) -> Unit = {}) {
                        val finished = CountDownLatch(1)
                        engine.listener = object : SyncEngine.Listener {
                            override fun onDone(semester: String, message: String) { onDone(message) }
                            override fun onRunningChanged(running: Boolean) { if (!running) finished.countDown() }
                        }
                        assertTrue(engine.syncInitialTimetables(owner, day, manual))
                        assertTrue("等待历史学期恢复", finished.await(30, SECONDS))
                    }
                    restore()
                    assertTrue(courses.apiRows(semester).isEmpty())
                    val missing = listOf(summer, "202402", semester, omitted, current)
                    assertEquals(missing, requested)
                    assertTrue(engine.timetableImportPending(owner, today))
                    assertFalse(engine.syncInitialTimetables(owner, today))

                    fun schedule(code: String, name: String): String {
                        val lesson = JSONObject().put("xnxqdm", code).put("kcrwdm", "fixture-task")
                            .put("jxbdm", "fixture-group").put("kcmc", name).put("xq", 1)
                            .put("ps", 1).put("pe", 1).put("zc", "1").put("jxcdmc", "教务教室")
                            .put("qssj", "08:15").put("jssj", "09:00")
                        return JSONObject().put("code", 0).put("data", JSONArray(listOf(lesson))).toString()
                    }
                    requested.clear()
                    portal.set(mapOf(semester to schedule(semester, old.name), summer to schedule(summer, "夏季课程"),
                        omitted to schedule(omitted, "下学期课程"), current to "{}"))
                    restore(manual = true)
                    assertEquals(missing, requested)
                    assertEquals(setOf(saved, summer, semester, omitted), courses.semestersWithData().map { it.code }.toSet())
                    assertEquals("2024年夏季学期", courses.semesterLabel(summer))
                    assertEquals("教务教室", courses.apiRows(semester).single().location)
                    assertNotNull(courses.semesterLabel(semester))
                    assertEquals(monday.toString(), courses.weekDates(semester, 1)[1])
                    assertTrue(courses.displayedWeekCoursesWithSwaps(semester, 2).any { it.name == old.name })
                    assertTrue(engine.timetableImportPending(owner, today))
                    requested.clear()
                    portal.set(mapOf(current to schedule(current, "本学期课程")))
                    prefs.putString("initialTimetableRetryAt:$owner", "0")
                    restore()
                    assertEquals(listOf("202402", current), requested)
                    assertEquals("本学期课程", courses.apiRows(current).single().name)
                    assertEquals(123L, courses.semesterLastSync(saved))
                    assertEquals("已编辑的第一学期课程", courses.find(editedId)?.name)
                    assertFalse(engine.timetableImportPending(owner, today))
                    assertFalse(engine.syncInitialTimetables(owner, today))
                    // 门户没有学期选择器时，已验证的候选学期仍应报告补齐完成。
                    options.set("<select name=\"xnxqdm\"></select>")
                    requested.clear()
                    val noMoreTerms = AtomicReference("")
                    restore(manual = true, onDone = noMoreTerms::set)
                    assertEquals(listOf("202402", "202403", "202503"), requested)
                    assertEquals("暂无更多课表", noMoreTerms.get())
                    assertFalse(engine.timetableImportPending(owner, today))
                    options.set(optionsMarkup)
                    // 某个常规学期曾合法返回空表，下一次每日检查仍能补到课表。
                    val tomorrow = today.plusDays(1)
                    assertTrue(engine.timetableImportPending(owner, tomorrow))
                    requested.clear()
                    portal.set(mapOf("202402" to schedule("202402", "稍后开放的课程")))
                    prefs.putString("initialTimetableRetryAt:$owner", "0")
                    restore(day = tomorrow)
                    assertEquals(listOf("202402"), requested)
                    assertEquals("稍后开放的课程", courses.apiRows("202402").single().name)
                    assertFalse(engine.timetableImportPending(owner, tomorrow.plusDays(1)))
                    assertNull(courses.find(legacyId))
                    db.readableDatabase.rawQuery("SELECT location FROM courses WHERE id = ? AND owner IS NULL",
                        arrayOf(legacyId.toString())).use {
                        assertTrue(it.moveToFirst())
                        assertEquals(old.location, it.getString(0))
                    }
                    account.save("fixture-B", "样例B", null, null)
                    assertFalse(engine.syncInitialTimetables(owner, today.plusDays(2)))
                    assertTrue(courses.apiRows(semester).isEmpty())
                    assertNull(courses.semesterLabel(semester))
                    assertNotNull(courses.find(manualId))
                    assertEquals(monday.plusWeeks(1).toString(), swaps.load().partner(monday.toString()))
                } finally { engine.dispose() }
            }
        } finally { context.deleteDatabase("$name.db"); context.deleteSharedPreferences(name) }
    }

    @Test fun bothRefreshEntrypointsKeepLocalStateAndRejectInvalidSnapshots() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "refresh-entry-${UUID.randomUUID()}"
        val monday = LocalDate.parse("2026-09-07")
        val nextMonday = monday.plusWeeks(1).toString()
        val semester = "202601"
        try {
            TimetableDb(context, "$name.db").use { db ->
                val account = AccountRepository(db)
                account.save("fixture", "样例", null, null)
                val swaps = DaySwapStore(context, name)
                val courses = TimetableRepository(db, swaps)
                val exams = ExamRepository(db)
                val prefs = PrefsRepository(db)
                val portal = AtomicReference("{}")
                val probeGate = AtomicReference<BlockedRequest?>()
                val taskGate = AtomicReference<BlockedRequest?>()
                val verifiedSession = AtomicReference<Pair<String, HttpEngine>>()
                val dates = JSONArray((1..7).map { day -> JSONObject().put("xqmc", day)
                    .put("rq", monday.plusDays(day - 1L).toString()) }).toString()
                val session = SessionManager(account, engineFor = { jar -> HttpEngine(jar) { url ->
                    if (url.path.endsWith("/welcome.page")) {
                        probeGate.getAndSet(null)?.let { gate -> return@HttpEngine gate.response(url) }
                    }
                    if (url.path.endsWith("/xskcrw/find.page")) {
                        taskGate.getAndSet(null)?.let { gate -> return@HttpEngine gate.response(url) }
                    }
                    val body = when (url.path.substringAfterLast('/')) {
                        "welcome.page" -> "userName: '样例'"
                        "getCalendarWeekDatas" -> portal.get()
                        "getDatesOfWeek" -> dates
                        "paginateXsksrw", "xsjxjhDatas", "kccjDatas" -> "{\"total\":0,\"rows\":[]}"
                        else -> ""
                    }
                    Response(url, body)
                } }, onSessionVerified = { username, engine -> verifiedSession.set(username to engine) })
                val backgroundRefreshes = AtomicInteger()
                val engine = SyncEngine(db, courses, exams, prefs, session,
                    refreshBackground = { backgroundRefreshes.incrementAndGet() })
                try {
                    fun slotTime(period: Int) = when (period) {
                        1 -> "08:15" to "09:00"
                        3 -> "10:10" to "10:55"
                        else -> "14:30" to "15:15"
                    }
                    fun row(name: String, day: Int, period: Int) = StoredCourse(semester = semester, week = 1,
                        dayOfWeek = day, periodStart = period, periodEnd = period, periods = setOf(period), name = name,
                        date = monday.plusDays(day - 1L).toString(), location = "原教室",
                        startTime = slotTime(period).first, endTime = slotTime(period).second,
                        identityKey = CourseKeys.identity(semester, 1, monday.plusDays(day - 1L).toString(), day, period, name))
                    val edited = courses.insert(row("编辑课", 1, 1).copy(location = "本地教室", userState = StoredCourse.STATE_EDITED))
                    val deleted = courses.insert(row("删除课", 2, 1).copy(userState = StoredCourse.STATE_DELETED))
                    val untouched = courses.insert(row("普通课", 1, 3))
                    val manual = courses.insert(row("自建课", 1, 5).copy(origin = StoredCourse.ORIGIN_MANUAL))
                    swaps.save(checkNotNull(DaySwapPlan().add(monday.toString(), nextMonday)))
                    val originalInputs = listOf("编辑课" to (1 to 1), "删除课" to (2 to 1), "普通课" to (1 to 3))
                    fun publish(room: String) {
                        portal.set(JSONObject().put("code", 0).put("data", JSONArray(originalInputs.mapIndexed { index, (name, slot) ->
                            JSONObject().put("xnxqdm", semester).put("kcrwdm", "task-$index").put("jxbdm", "class-$index")
                                .put("kcmc", name).put("xq", slot.first).put("ps", slot.second).put("pe", slot.second).put("zc", "1")
                                .put("jxcdmc", room).put("qssj", slotTime(slot.second).first).put("jssj", slotTime(slot.second).second)
                        })).toString())
                    }
                    fun run(success: Boolean, submit: () -> Boolean) {
                        val done = CountDownLatch(1)
                        var succeeded = false
                        var resultMessage = ""
                        engine.listener = object : SyncEngine.Listener {
                            override fun onDone(semester: String, message: String) { succeeded = true; resultMessage = message }
                            override fun onRunningChanged(running: Boolean) { if (!running) done.countDown() }
                        }
                        assertTrue(submit())
                        assertTrue("等待同步结束", done.await(30, SECONDS))
                        assertEquals(success, succeeded)
                        if (resultMessage.startsWith("同步完成")) assertEquals("同步完成，共 3 门课程", resultMessage)
                    }
                    fun assertLocal(room: String) {
                        assertEquals("本地教室", courses.find(edited)?.location)
                        assertEquals(StoredCourse.STATE_DELETED, courses.find(deleted)?.userState)
                        assertEquals(room, courses.find(untouched)?.location)
                        assertEquals("自建课", courses.find(manual)?.name)
                        assertEquals(3, courses.apiRows(semester).size)
                        assertTrue(courses.apiRows(semester).all { it.identityKey.startsWith("v2:") })
                        assertEquals(nextMonday, swaps.load().partner(monday.toString()))
                        assertEquals(nextMonday, courses.displayedDatedCourses().single { it.id == untouched }.date)
                    }
                    publish("第一次刷新教室")
                    run(true) { engine.syncSemester(semester, "样例", refreshExams = true) }
                    assertLocal("第一次刷新教室")
                    val firstChange = prefs.getString("scheduleContentChangedAt:fixture:$semester")
                    assertTrue(firstChange.isNotBlank())
                    courses.upsertSemester(SemesterInfo(semester, "样例", true, 3, 1L))
                    run(true) { engine.syncSemester(semester, "样例") }
                    assertTrue(courses.semesterLastSync(semester) > 1L)
                    assertEquals(firstChange, prefs.getString("scheduleContentChangedAt:fixture:$semester"))

                    val cached = courses.allRows(semester)
                    val calendar = courses.weekDates(semester, 1)
                    val lastChecked = courses.semesterLastSync(semester)
                    val refreshCount = backgroundRefreshes.get()
                    val gate = BlockedRequest()
                    val cancellation = cn.wyu.timetable.sync.RefreshCancellation()
                    val done = CountDownLatch(1)
                    val stopped = AtomicInteger()
                    engine.listener = object : SyncEngine.Listener {
                        override fun onManualRefreshCancelled(semester: String) { stopped.incrementAndGet() }
                        override fun onRunningChanged(running: Boolean) { if (!running) done.countDown() }
                    }
                    publish("取消后不应写入的教室")
                    taskGate.set(gate)
                    try {
                        assertTrue(engine.syncManualSemester(semester, "样例", cancellation))
                        assertTrue("基础课表返回后进入补全请求", gate.started.await(12, SECONDS))
                        assertEquals(cached, courses.allRows(semester))
                        assertTrue(cancellation.cancel())
                        assertTrue("主动断开在途连接", gate.disconnected.await(4, SECONDS))
                        assertTrue("取消后释放刷新互斥", done.await(4, SECONDS))
                        assertEquals(1, stopped.get())
                        assertEquals(cached, courses.allRows(semester))
                        assertEquals(calendar, courses.weekDates(semester, 1))
                        assertEquals(lastChecked, courses.semesterLastSync(semester))
                        assertEquals(firstChange, prefs.getString("scheduleContentChangedAt:fixture:$semester"))
                        assertEquals(refreshCount, backgroundRefreshes.get())
                    } finally { gate.disconnected.countDown() }
                    val stalledProbe = BlockedRequest()
                    val timedOut = CountDownLatch(1)
                    val failure = AtomicReference<String>()
                    engine.listener = object : SyncEngine.Listener {
                        override fun onFailed(message: String) { failure.set(message) }
                        override fun onRunningChanged(running: Boolean) { if (!running) timedOut.countDown() }
                    }
                    probeGate.set(stalledProbe)
                    try {
                        assertTrue(engine.syncManualSemester(semester, "样例",
                            cn.wyu.timetable.sync.RefreshCancellation(timeoutMillis = 1_500L)))
                        assertTrue("刷新开始检查会话", stalledProbe.started.await(3, SECONDS))
                        assertTrue("超时主动关闭阻塞的请求", stalledProbe.disconnected.await(4, SECONDS))
                        assertTrue("任务超时后释放刷新互斥", timedOut.await(4, SECONDS))
                        assertEquals("刷新超时", failure.get())
                        assertEquals(cached, courses.allRows(semester))
                        assertEquals(calendar, courses.weekDates(semester, 1))
                        assertEquals(lastChecked, courses.semesterLastSync(semester))
                    } finally { stalledProbe.disconnected.countDown() }
                    publish("取消后重试教室")
                    verifiedSession.set(null)
                    run(true) { engine.syncManualSemester(semester, "样例", cn.wyu.timetable.sync.RefreshCancellation()) }
                    assertEquals("fixture" to session.engine, verifiedSession.get())
                    assertLocal("取消后重试教室")

                    publish("每日确认教室")
                    val snapshot = checkNotNull(ColdStartScheduleCheck.compare(monday, "fixture", courses,
                        AcademicApiClient(session.engineForOwner("fixture"))) { db.requireOwner("fixture") })
                    val changes = StartupChanges(snapshot, null)
                    publish("确认后不应拉取的教室")
                    run(true) { engine.syncStartupChanges(changes, "2026-12-02") }
                    assertLocal("每日确认教室")
                    assertTrue("界面无回调时也应更新系统入口", backgroundRefreshes.get() >= 2)
                    for (bad in listOf("{\"code\":0,\"data\":[]}", "{\"code\":0,\"data\":[{}]}")) {
                        portal.set(bad)
                        run(false) { engine.syncSemester(semester, "样例") }
                        run(false) { engine.syncStartupChanges(changes, "2026-12-03") }
                        assertLocal("每日确认教室")
                        assertEquals("2026-12-02", prefs.getString("scheduleChecked:fixture"))
                    }
                } finally { engine.dispose() }
            }
        } finally { context.deleteDatabase("$name.db"); context.deleteSharedPreferences(name) }
    }

    private class BlockedRequest {
        val started = CountDownLatch(1)
        val disconnected = CountDownLatch(1)

        fun response(url: URL): HttpURLConnection = object : Response(url, "") {
            override fun getResponseCode(): Int {
                started.countDown()
                val deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(12)
                while (disconnected.count > 0 && System.nanoTime() < deadline) {
                    try { disconnected.await(200, java.util.concurrent.TimeUnit.MILLISECONDS) }
                    catch (_: InterruptedException) { /* 模拟只能靠关闭连接解除阻塞的读取。 */ }
                }
                return 200
            }
            override fun disconnect() { disconnected.countDown() }
        }
    }

    private open class Response(url: URL, private val body: String) : HttpURLConnection(url) {
        override fun connect() = Unit
        override fun disconnect() = Unit
        override fun usingProxy() = false
        override fun getResponseCode() = 200
        override fun getHeaderFields() = emptyMap<String, List<String>>()
        override fun getInputStream() = ByteArrayInputStream(body.toByteArray())
        override fun getOutputStream() = ByteArrayOutputStream()
    }
}
