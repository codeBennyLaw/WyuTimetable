package cn.wyu.timetable.sync

import android.os.Handler
import android.os.Looper
import android.util.Log
import cn.wyu.timetable.net.AcademicApiClient
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.data.SemesterInfo
import cn.wyu.timetable.data.StoredCourse
import cn.wyu.timetable.data.VisibleCourseCount
import cn.wyu.timetable.net.withGrade
import cn.wyu.timetable.net.withPlan
import cn.wyu.timetable.net.withTask
import cn.wyu.timetable.net.SemesterDiscovery
import cn.wyu.timetable.net.WeekMath
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import cn.wyu.timetable.net.HttpEngine
import cn.wyu.timetable.net.PortalIssue

internal data class AcademicDataChange(
    val timetableSemesters: Set<String> = emptySet(),
    val examSemesters: Set<String> = emptySet(),
    val recordKinds: Set<String> = emptySet(),
    val examCourseHintsChanged: Boolean = false,
    val semesterMetadataChanged: Boolean = false,
    val affectedDates: Set<String>? = null
)

/** 后台同步学期课表，并按周保存和合并。 */
class SyncEngine internal constructor(
    private val db: cn.wyu.timetable.data.TimetableDb = AppCore.db,
    private val courses: cn.wyu.timetable.data.TimetableRepository = AppCore.courses,
    private val exams: cn.wyu.timetable.data.ExamRepository = AppCore.exams,
    private val prefs: cn.wyu.timetable.data.PrefsRepository = AppCore.prefs,
    private val session: cn.wyu.timetable.auth.SessionManager = AppCore.session,
    private val refreshBackground: () -> Unit = ::refreshSystemSurfaces
) {

    interface Listener {
        /** 报告当前同步阶段。 */
        fun onProgress(stage: String) {}
        fun onDone(semester: String, message: String) {}
        fun onFailed(message: String) {}
        fun onManualRefreshCancelled(semester: String) {}
        fun onReLoginNeeded(username: String) {}
        fun onRunningChanged(running: Boolean) {}
        fun onBatchDone(summary: SemesterSyncSummary) {}
    }

    /** 监听回调在主线程执行，完成钩子在同步线程执行。 */
    @Volatile var listener: Listener? = null
    private val observers = java.util.concurrent.CopyOnWriteArraySet<Listener>()
    fun addObserver(observer: Listener) { observers += observer }
    fun removeObserver(observer: Listener) { observers -= observer }
    private fun notifyListeners(action: (Listener) -> Unit) {
        (listOfNotNull(listener) + observers).distinct().forEach { callback ->
            runCatching { action(callback) }.onFailure { Log.w("WyuTimetable", "同步界面回调失败", it) }
        }
    }

    /** 通知实际落库的数据，基础课表与后续补全可以分别交付。 */
    @Volatile internal var afterDataChange: ((AcademicDataChange) -> Unit)? = null

    /** 单学期完成回调。 */
    @Volatile var afterSync: ((String) -> Unit)? = null

    /** 批量完成回调，包含成功提交的学期编码。 */
    @Volatile var afterBatchSync: ((List<String>) -> Unit)? = null

    internal fun detachUi(data: ((AcademicDataChange) -> Unit)?, single: ((String) -> Unit)?, batch: ((List<String>) -> Unit)?) {
        if (afterDataChange === data) afterDataChange = null
        if (afterSync === single) afterSync = null
        if (afterBatchSync === batch) afterBatchSync = null
    }

    private val executor = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val admission = SyncAdmission()

    val isRunning: Boolean get() = admission.isRunning

    internal fun dispose() { executor.shutdown() }

    private fun notifyRefreshStarted() {
        val notify = Runnable { notifyListeners { it.onRunningChanged(isRunning) } }
        if (Looper.myLooper() == main.looper) notify.run() else main.post(notify)
    }

    private fun postProgress(stage: String) {
        main.post { notifyListeners { it.onProgress(stage) } }
    }

    /** 阅读页的网络刷新与课表共用闸门；任务退出时释放，不依赖页面仍然挂载。 */
    internal fun acquireReadRefresh(): AutoCloseable? {
        if (!admission.acquire()) return null
        notifyRefreshStarted()
        val closed = java.util.concurrent.atomic.AtomicBoolean(false)
        return AutoCloseable {
            if (closed.compareAndSet(false, true)) finish()
        }
    }

    /** 占用统一同步入口，避免每日比较与手动刷新交叉修改教务快照。 */
    internal fun scanDailyChanges(today: String, owner: String, engine: HttpEngine,
        isVerified: () -> Boolean, onProgress: (DailyScanPhase) -> Unit,
        onResult: (DailyScanResult?) -> Unit): Boolean {
        if (hasCompletedDailyScan(today, owner)) return true
        fun isCurrent() = session.engine === engine && isVerified()
        if (!isCurrent()) return true
        return enqueue(onError = { error ->
            if (error is java.util.concurrent.CancellationException || !isCurrent() || db.currentOwner() != owner) onResult(null)
            else {
                Log.w("WyuTimetable", "Daily academic check failed", error)
                onResult(DailyScanResult(StartupChanges(null, null), error = PortalIssue.from(error) ?: PortalIssue.DETECTION_FAILED))
            }
        }) {
            if (!isCurrent() || db.currentOwner() != owner || hasCompletedDailyScan(today, owner)) {
                finish { onResult(null) }
                return@enqueue
            }
            val result = StartupChangeScanner.scan(today, owner, db, prefs, courses, exams, engine, checkSession = {
                if (!isCurrent()) throw java.util.concurrent.CancellationException()
            }) { phase ->
                main.post { if (isCurrent()) onProgress(phase) }
            }
            finish { onResult(result.takeIf { isCurrent() }) }
        }
    }

    internal fun hasCompletedDailyScan(today: String, owner: String) =
        StartupChangeScanner.hasCompleted(prefs, today, owner)

    /** 登录时按学期写入课表，再串行更新考试、成绩、体测和学分。 */
    internal fun syncLoginInformation(expectedOwner: String): Boolean = enqueue {
        val today = LocalDate.now(ZoneId.of("Asia/Shanghai"))
        val current = SemesterDiscovery.candidateCodes(today).first()
        val failures = mutableListOf<String>()
        val result = syncLoginTimetables(expectedOwner, today, reportProgress = true)
        if (result.sessionExpired) throw HttpEngine.SessionExpired("登录已失效")
        if (!result.complete) failures += "课表"
        postProgress("正在获取考试、成绩与体测…")
        failures += HttpEngine.withRequestDeadline(System.nanoTime() + TimeUnit.SECONDS.toNanos(90)) {
            AcademicDataSync.refreshAfterLogin(expectedOwner, ::publishChange)
        }
        db.requireOwner(expectedOwner)
        val message = if (failures.isEmpty()) "课表、考试、成绩与体测已更新" else "部分信息已更新；${failures.joinToString("、")}获取失败，可在对应页面重试"
        finish { notifyListeners { it.onDone(current, message) } }
    }

    internal fun timetableImportPending(owner: String, today: LocalDate): Boolean {
        val checked = prefs.getString(timetableCoverageKey(owner))
        return checked != today.toString() && checked != SemesterDiscovery.candidateCodes(today).first()
    }

    /** 升级或导入中断后复查缺少的学期，手动补齐可直接跳过冷却。 */
    internal fun syncInitialTimetables(owner: String, today: LocalDate, manual: Boolean = false): Boolean {
        if (owner.isBlank() || db.currentOwner() != owner) return false
        val retryAt = prefs.getString(timetableRetryAtKey(owner)).toLongOrNull() ?: 0L
        if (!manual && (!timetableImportPending(owner, today) || retryAt > System.currentTimeMillis())) return false
        return enqueue {
            try {
                val result = syncLoginTimetables(owner, today, reportProgress = manual)
                finish {
                    if (!manual || db.currentOwner() != owner) return@finish
                    when {
                        result.sessionExpired -> notifyListeners { it.onReLoginNeeded(owner) }
                        !result.complete -> notifyListeners { it.onFailed("部分学期待补齐，请稍后重试") }
                        result.imported == 0 -> notifyListeners { it.onDone("", "暂无更多课表") }
                        else -> notifyListeners { it.onDone("", "已补齐 ${result.imported} 个学期") }
                    }
                }
            } catch (_: HttpEngine.SessionExpired) {
                finish { if (manual && db.currentOwner() == owner) notifyListeners { it.onReLoginNeeded(owner) } }
            } catch (error: Exception) {
                Log.w("WyuTimetable", "Timetable import failed", error)
                finish {
                    if (manual && db.currentOwner() == owner) {
                        notifyListeners { it.onFailed(PortalIssue.message(error) ?: "课表同步失败") }
                    }
                }
            }
        }
    }

    private data class TimetableImportResult(val complete: Boolean, val sessionExpired: Boolean, val imported: Int)

    private fun timetableCoverageKey(owner: String) = "initialTimetableCoverage:$owner"
    private fun timetableRetryAtKey(owner: String) = "initialTimetableRetryAt:$owner"

    private fun syncLoginTimetables(owner: String, today: LocalDate, reportProgress: Boolean = false): TimetableImportResult {
        db.requireOwner(owner)
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(120)
        try {
            return HttpEngine.withRequestDeadline(deadline) {
                if (!session.ensureSession(silent = true)) throw HttpEngine.SessionExpired("登录已失效")
                val active = session.engineForOwner(owner)
                importTimetableTerms(owner, today, reportProgress, active, deadline)
            }
        } finally {
            db.withTransaction {
                if (db.currentOwner() == owner) {
                    prefs.putString(timetableRetryAtKey(owner), (System.currentTimeMillis() + 60_000L).toString())
                }
            }
        }
    }

    private fun importTimetableTerms(owner: String, today: LocalDate, reportProgress: Boolean,
                                    active: HttpEngine, deadline: Long): TimetableImportResult {
        val client = AcademicApiClient(active)
        val current = SemesterDiscovery.candidateCodes(today).first()
        val options = try {
            SemesterDiscovery.parseOptions(client.fetchTimetablePageHtml(current))
        } catch (error: HttpEngine.SessionExpired) {
            throw error
        } catch (error: Exception) {
            Log.w("WyuTimetable", "Unable to read timetable semester options", error)
            emptyList()
        }
        val (cached, done) = db.withTransaction {
            db.requireOwner(owner)
            // 学期刷新时间与课程同一事务落库，可恢复已经写入的 5.0.0 课表。
            courses.legacySemesterCodes().toSet() to courses.syncedSemesterCodes()
        }
        val targets = SemesterDiscovery.loginTimetableOptions(owner, today, options, cached)
            .filterNot { it.code in done }.map { SemesterSyncTarget(it.code, it.label) }
        val imported = mutableListOf<String>()
        val empty = mutableListOf<String>()
        val summary = SemesterSyncQueue.run(targets,
            onProgress = { index, total, _ -> if (reportProgress) postProgress("正在同步课表 $index/$total") },
            isSessionExpired = { it is HttpEngine.SessionExpired || db.currentOwner() != owner },
            canContinue = { System.nanoTime() < deadline }) { target ->
            val result = run(target.code, target.label, owner, clientFor = { client },
                authenticated = active, skipEmpty = true, progress = {})
            if (result != null) imported += target.code else empty += target.code
        }
        val complete = options.isNotEmpty() && !summary.sessionExpired && summary.failures.isEmpty() && summary.skipped == 0
        // 已开始的常规学期即使返回空表，也留到下一次每日检查重新探测。
        val first = (done + imported).minOrNull() ?: current
        val coverage = when {
            !complete -> ""
            empty.any { it >= first && it <= current && !it.endsWith("03") } -> today.toString()
            else -> current
        }
        db.withTransaction {
            db.requireOwner(owner)
            if (session.engine === active) {
                prefs.putString(timetableCoverageKey(owner), coverage)
            }
        }
        if (imported.isNotEmpty() && db.currentOwner() == owner && session.engine === active) notifyHook {
            val hook = afterBatchSync
            if (hook != null) hook(imported) else afterSync?.invoke(imported.first())
        }
        return TimetableImportResult(complete, summary.sessionExpired, imported.size)
    }

    /** 每日比对统一确认，串行应用；确认后产生的更新不能覆盖为较早的快照。 */
    internal fun syncStartupChanges(changes: StartupChanges, today: String): Boolean = enqueue {
        val expectedOwner = db.currentOwner().takeIf(String::isNotBlank) ?: error("请先登录教务系统")
        val affected = linkedSetOf<String>()
        var fullRefresh = false
        db.withTransaction {
            db.requireOwner(expectedOwner)
            AcademicDataSync.requireCurrent(changes.academic, db)
            changes.examSnapshots.forEach { snapshot ->
                check(snapshot.owner == null || snapshot.owner == expectedOwner) { "账号已变化" }
                check(snapshot.baselineFingerprint == null || snapshot.baselineFingerprint == ExamChanges.fingerprint(exams.forSemester(snapshot.semester))) {
                    "考试已在其他刷新中更新，请重新检查"
                }
            }
            changes.update(refreshSchedule = { snapshot ->
                check(snapshot.owner == expectedOwner) { "账号已变化" }
                val captured = checkNotNull(snapshot.captured) { "课表检查结果已失效，请重新检查" }
                val code = snapshot.semester
                val rows = courses.allRows(code)
                val current = sourceRows(rows)
                val previousMonday = courses.weekDates(code, 1)[1]
                check(previousMonday == captured.baselineMonday && current.associateBy { it.id } == captured.baseline.associateBy { it.id }) {
                    "课表已在其他操作中更新，请重新检查"
                }
                seedWeekDates(code, captured.calendar.firstMonday, maxOf(WeekMath.MAX_WEEK, captured.lastWeek))
                val merged = mergeRows(rows, current, carryCourseMetadata(current, captured.rows))
                val before = ScheduleSnapshot(rows)
                val after = if (merged === rows) before else ScheduleSnapshot(merged)
                val dates = agendaDates(before, after, previousMonday != captured.calendar.firstMonday.toString())
                if (dates == null) fullRefresh = true else affected += dates
                recordTimetableSync(code, courses.semesterLabel(code) ?: snapshot.label, expectedOwner, true, after.visibleCount)
                prefs.putString(StartupChangeScanner.scheduleCheckedKey(expectedOwner), today)
                prefs.putString(StartupChangeScanner.ignoredScheduleKey(expectedOwner, code), "")
                true
            }, saveExams = { snapshot ->
                affected += exams.replaceWithDates(snapshot.semester, snapshot.exams)
                prefs.putString(StartupChangeScanner.examCheckedKey(expectedOwner, snapshot.semester), today)
                prefs.putString(StartupChangeScanner.ignoredExamKey(expectedOwner, snapshot.semester), "")
            }, saveAcademic = { AcademicDataSync.apply(it, today, db) })
        }
        publishChange(AcademicDataChange(timetableSemesters = setOfNotNull(changes.schedule?.semester),
            examSemesters = changes.examSnapshots.map { it.semester }.toSet(),
            recordKinds = changes.academic.map { it.kind }.toSet(), examCourseHintsChanged = changes.schedule != null,
            semesterMetadataChanged = changes.schedule != null, affectedDates = affected.takeUnless { fullRefresh }))
        notifyHook { afterBatchSync?.invoke(changes.schedule?.let { listOf(it.semester) }.orEmpty()) }
        finish { notifyListeners { it.onDone(changes.schedule?.semester.orEmpty(), "教务信息已更新") } }
    }


    /** 可在主线程调用，返回 false 表示已有刷新任务。 */
    fun syncSemester(code: String, label: String,
        refreshExams: Boolean = false): Boolean = startSemester(code, label, refreshExams, null)

    internal fun syncManualSemester(code: String, label: String, cancellation: RefreshCancellation): Boolean =
        startSemester(code, label, refreshExams = false, cancellation)

    private fun startSemester(code: String, label: String, refreshExams: Boolean,
                              cancellation: RefreshCancellation?): Boolean = enqueue {
        try {
            val owner = db.currentOwner()
            val sync = { checkNotNull(run(code, label, owner, cancellation = cancellation, progress = ::postProgress)) }
            val message = if (cancellation == null) sync() else cancellation.run(sync)
            if (refreshExams) refreshSemesterExams(code, owner)
            // 完成钩子在同步线程读取最新数据库，轻量通知再切回主线程。
            notifyHook { afterSync?.invoke(code) }
            finish {
                notifyListeners { it.onDone(code, message) }
            }
        } catch (_: java.util.concurrent.CancellationException) {
            finish { notifyListeners { it.onManualRefreshCancelled(code) } }
        } catch (_: HttpEngine.SessionExpired) {
            val username = db.currentOwner().takeIf(String::isNotBlank).orEmpty()
            finish { notifyListeners { it.onReLoginNeeded(username) } }
        } catch (error: Exception) {
            finish { notifyListeners { it.onFailed(PortalIssue.message(error) ?: "同步失败") } }
        }
    }

    /** 只同步指定学期，网络和数据库操作共用一个工作线程。 */
    fun syncAllSemesters(semesters: List<SemesterInfo>,
        refreshExams: Boolean = false): Boolean {
        val targets = semesters.map { SemesterSyncTarget(it.code, it.label) }.distinctBy { it.code }
        if (targets.isEmpty()) return false
        return enqueue {
            val owner = db.currentOwner()
            var batchClient: Pair<HttpEngine, AcademicApiClient>? = null
            var prefix = ""
            val summary = SemesterSyncQueue.run(
                targets,
                onProgress = { index, total, target ->
                    prefix = "正在刷新 $index/$total · ${target.displayLabel}："
                },
                isSessionExpired = { it is HttpEngine.SessionExpired }
            ) { target ->
                val message = run(target.code, target.label, owner, clientFor = { active ->
                    batchClient?.takeIf { it.first === active }?.second
                        ?: AcademicApiClient(active).also { batchClient = active to it }
                }) { stage ->
                    postProgress(prefix + stage)
                }
                if (refreshExams) refreshSemesterExams(target.code, owner)
                message
            }
            val username = if (summary.sessionExpired) db.currentOwner().takeIf(String::isNotBlank).orEmpty() else ""
            if (summary.succeeded.isNotEmpty()) notifyHook {
                val hook = afterBatchSync
                if (hook != null) hook(summary.succeeded)
                else afterSync?.invoke(summary.succeeded.first())
            }
            finish {
                if (summary.sessionExpired) notifyListeners { it.onReLoginNeeded(username) }
                notifyListeners { it.onBatchDone(summary) }
            }
        }
    }

    private fun enqueue(onError: (Exception) -> Unit = { error ->
        notifyListeners { it.onFailed(PortalIssue.message(error) ?: "同步失败") }
    }, work: () -> Unit): Boolean {
        if (!admission.acquire()) return false
        notifyRefreshStarted()
        try {
            executor.execute {
                try {
                    work()
                } catch (error: Exception) {
                    finish { onError(error) }
                }
            }
        } catch (error: Exception) {
            finish { onError(error) }
        }
        return true
    }

    private fun finish(deliver: () -> Unit = {}) {
        main.post {
            try {
                deliver()
            } finally {
                admission.release()
                notifyListeners { it.onRunningChanged(false) }
            }
        }
    }

    private fun notifyHook(deliver: () -> Unit) {
        try {
            deliver()
        } catch (error: Exception) {
            Log.w("WyuTimetable", "Post-sync UI refresh failed", error)
        }
    }

    private fun publishChange(change: AcademicDataChange) = notifyHook {
        val hook = afterDataChange
        if (hook != null) hook(change)
        else if (change.timetableSemesters.isNotEmpty() || change.examSemesters.isNotEmpty()) refreshBackground()
    }

    private fun refreshSemesterExams(code: String, owner: String) {
        val active = session.engineForOwner(owner)
        val remote = AcademicApiClient(active).fetchExams(code)
        val dates = db.withTransaction {
            db.requireOwner(owner)
            check(session.engine === active) { "登录会话已变化" }
            exams.replaceWithDates(code, remote)
        }
        if (dates.isNotEmpty()) publishChange(AcademicDataChange(examSemesters = setOf(code), affectedDates = dates))
    }

    private class ScheduleSnapshot(private val rows: List<StoredCourse>) {
        internal data class Entry(val date: String, val fields: List<String>)
        val entries = rows.map { row ->
            Entry(row.date, listOf(row.origin, row.userState, row.identityKey, row.week.toString(),
                row.dayOfWeek.toString(), row.periodStart.toString(), row.periodEnd.toString(),
                row.periodsCsv(), row.name, row.teacher, row.location, row.date,
                row.startTime, row.endTime, row.courseType, row.isRetake.toString(), row.assessmentMethod,
                row.isAttendanceExempt.toString()))
        }.sortedBy { it.fields.joinToString("\u0001") }

        val visibleCount by lazy(LazyThreadSafetyMode.NONE) { VisibleCourseCount.count(rows) }

        private val dates by lazy(LazyThreadSafetyMode.NONE) { entries.groupBy(Entry::date) }
        fun changedDates(other: ScheduleSnapshot): Set<String> = (dates.keys + other.dates.keys).filterTo(linkedSetOf()) {
            dates[it] != other.dates[it]
        }

        fun impactsConflictGroup(dates: Set<String>): Boolean {
            val visible = rows.filter { it.userState != StoredCourse.STATE_DELETED }
            val peers = visible.groupBy { it.week to it.dayOfWeek }
            val timeless = visible.filter { it.week == 0 && it.date.isBlank() }.groupBy { it.dayOfWeek }
            return visible.asSequence().filter { it.date in dates }.any { row ->
                (peers[row.week to row.dayOfWeek].orEmpty() + timeless[row.dayOfWeek].orEmpty()).any {
                    it.id != row.id && cn.wyu.timetable.conflict.SemesterConflictProjection.overlap(row, it)
                }
            }
        }

        val examHints by lazy(LazyThreadSafetyMode.NONE) {
            rows.asSequence().filter { it.userState != StoredCourse.STATE_DELETED }
                .map { Triple(it.name, it.raw, it.isRetake) }.distinct()
                .map { (name, raw, retake) -> Triple(name, CourseKeys.portalCourse(raw), retake) }.toSet()
        }
    }

    private data class RefreshResult(val before: ScheduleSnapshot, val after: ScheduleSnapshot, val calendarChanged: Boolean,
                                     val semesterLabelChanged: Boolean)

    private fun sourceRows(rows: List<StoredCourse>) = rows.filter { it.origin == StoredCourse.ORIGIN_API }

    private fun agendaDates(before: ScheduleSnapshot, after: ScheduleSnapshot,
                            calendarChanged: Boolean = false): Set<String>? {
        val changed = before.changedDates(after)
        if (!calendarChanged && changed.isEmpty()) return emptySet()
        // 跨周冲突组的首选项可能变化，需要让整个日程窗口重新投影。
        if (calendarChanged || "" in changed || before.impactsConflictGroup(changed) || after.impactsConflictGroup(changed)) return null
        return courses.swappedDates(changed)
    }

    private fun run(code: String, label: String, owner: String,
        clientFor: (HttpEngine) -> AcademicApiClient = ::AcademicApiClient,
        authenticated: HttpEngine? = null, skipEmpty: Boolean = false,
        cancellation: RefreshCancellation? = null, progress: (String) -> Unit): String? {
        val active = authenticated ?: run {
            if (!session.ensureSession()) throw HttpEngine.SessionExpired("登录已失效")
            session.engineForOwner(owner)
        }
        val client = clientFor(active)
        fun requireCurrentSession() {
            db.requireOwner(owner)
            if (session.engine !== active) throw HttpEngine.SessionExpired("登录会话已变化")
        }
        requireCurrentSession()
        progress("正在拉取整学期课表…")
        val bulk = client.fetchSemesterBulk(code)
        if (skipEmpty && bulk.isEmpty()) return null
        require(bulk.isNotEmpty() && bulk.all { it.weeks.isNotEmpty() }) { "服务器返回空课表，已保留本地数据" }
        progress("正在获取学期周次…")
        // 批量课表已经打开过 week.page，日期接口直接复用上下文，避免重复 GET。
        val firstDates = client.fetchWeekDates(code, 1,
            "https://jxgl.wyu.edu.cn/new/student/xsgrkb/week.page?xnxqdm=$code&zc=1")
        val calendar = requireNotNull(WeekMath.portalCalendar(firstDates)) {
            "学期日期不完整，已保留本地数据"
        }
        // 计算基础课表，旧记录中的元数据可在合并时复用。
        progress("正在核对分周教师与教室…")
        val lessons = client.resolveSemesterLessons(code, bulk, calendar)
        val base = PortalCourseExpansion.expand(code, lessons, calendar)
        lateinit var firstPass: List<StoredCourse>
        fun saveSchedule(enrich: ((List<StoredCourse>) -> List<StoredCourse>)? = null): RefreshResult = db.withTransaction {
            cancellation?.checkActive()
            requireCurrentSession()
            val rows = courses.allRows(code)
            val before = ScheduleSnapshot(rows)
            val previousDates = courses.weekDates(code, 1)
            val calendarChanged = previousDates.size != 7 || previousDates[1] != calendar.firstMonday.toString()
            val labelChanged = courses.semesterLabel(code) != label || courses.semesterLastSync(code) == 0L
            seedWeekDates(code, calendar.firstMonday, maxOf(WeekMath.MAX_WEEK, bulk.maxOf { it.weeks.max() }))
            val existing = sourceRows(rows)
            firstPass = carryCourseMetadata(existing, base)
            val merged = mergeRows(rows, existing, enrich?.invoke(firstPass) ?: firstPass)
            val after = if (merged === rows) before else ScheduleSnapshot(merged)
            recordTimetableSync(code, label, owner, before.entries != after.entries, after.visibleCount)
            RefreshResult(before, after, calendarChanged, labelChanged).also { cancellation?.seal() }
        }

        fun publishSchedule(result: RefreshResult) {
            if (result.before.entries == result.after.entries && !result.calendarChanged && !result.semesterLabelChanged) return
            publishChange(AcademicDataChange(timetableSemesters = setOf(code),
                examCourseHintsChanged = result.before.examHints != result.after.examHints,
                affectedDates = agendaDates(result.before, result.after, result.calendarChanged).takeUnless { result.semesterLabelChanged }))
        }

        fun fetchEnrichment(): (List<StoredCourse>) -> List<StoredCourse> {
            // 上课任务带本人实际的选中方式，优先用它判断是否重修。
            progress("正在获取上课任务…")
            val tasks = try {
                client.fetchTaskMetadata(code)
            } catch (expired: HttpEngine.SessionExpired) {
                throw expired
            } catch (error: Exception) {
                cancellation?.checkActive()
                Log.w("WyuTimetable", "Course tasks unavailable", error)
                emptyMap()
            }
            // 培养方案只提供课程定义，缺少或请求失败不影响课表同步。
            progress("正在获取课程大类与考核方式…")
            val plan = try {
                client.fetchPlanMetadata(code)
            } catch (expired: HttpEngine.SessionExpired) {
                throw expired
            } catch (error: Exception) {
                cancellation?.checkActive()
                Log.w("WyuTimetable", "Plan metadata unavailable", error)
                emptyMap()
            }
            // 成绩接口只包含已经登记的课程，失败不影响课表。
            progress("正在补全课程信息…")
            val grades = try {
                client.fetchGradeMetadata(code)
            } catch (expired: HttpEngine.SessionExpired) {
                throw expired
            } catch (error: Exception) {
                cancellation?.checkActive()
                Log.w("WyuTimetable", "Grade metadata unavailable", error)
                emptyMap()
            }
            cancellation?.checkActive()
            return { baseline ->
                val firstByIdentity = baseline.associateBy { it.identityKey }
                lessons.flatMap { lesson ->
                    lesson.weeks.map { week ->
                        val key = CourseKeys.sourceIdentity(code, week, lesson.dayOfWeek, lesson.periodStart, lesson.name, lesson.raw)
                        val previous = firstByIdentity.getValue(key)
                        val details = lesson.copy(courseType = previous.courseType,
                            assessmentMethod = previous.assessmentMethod, isRetake = previous.isRetake,
                            isAttendanceExempt = previous.isAttendanceExempt)
                        val metadata = details.withPlan(plan).withGrade(grades).withTask(tasks)
                        previous.copy(courseType = metadata.courseType, assessmentMethod = metadata.assessmentMethod,
                            isRetake = metadata.isRetake, isAttendanceExempt = metadata.isAttendanceExempt)
                    }
                }
            }
        }
        if (cancellation != null) {
            val enrich = fetchEnrichment()
            progress("正在写入课表…")
            val result = saveSchedule(enrich)
            publishSchedule(result)
            publishChange(AcademicDataChange(semesterMetadataChanged = true))
            return "同步完成，共 ${result.after.visibleCount} 门课程"
        }

        val initial = saveSchedule()
        if (initial.before.entries != initial.after.entries || initial.calendarChanged || initial.semesterLabelChanged) {
            publishChange(AcademicDataChange(timetableSemesters = setOf(code),
                examCourseHintsChanged = initial.before.examHints != initial.after.examHints,
                semesterMetadataChanged = initial.semesterLabelChanged,
                affectedDates = agendaDates(initial.before, initial.after, initial.calendarChanged)
                    .takeUnless { initial.semesterLabelChanged }))
        }
        progress("课表已显示，正在补全课程信息…")
        val firstByIdentity = firstPass.associateBy { it.identityKey }
        val metadataChanges = fetchEnrichment()(firstPass).filter { fresh ->
            val previous = firstByIdentity.getValue(fresh.identityKey)
            previous.courseType != fresh.courseType || previous.assessmentMethod != fresh.assessmentMethod ||
                previous.isRetake != fresh.isRetake || previous.isAttendanceExempt != fresh.isAttendanceExempt
        }.associateBy { it.identityKey }
        progress("正在写入课表…")
        val metadata = if (metadataChanges.isEmpty()) null else db.withTransaction {
            requireCurrentSession()
            // 补全请求期间可能有独立的本地写入，在新事务中读取当前版本。
            val rows = courses.allRows(code)
            val before = ScheduleSnapshot(rows)
            val updated = rows.map { row ->
                val fresh = metadataChanges[row.identityKey]
                if (fresh == null || row.origin != StoredCourse.ORIGIN_API || row.userState != StoredCourse.STATE_UNTOUCHED)
                    row
                else row.withCourseMetadata(fresh).also { if (it != row) courses.updateSourceMetadata(it) }
            }
            val after = ScheduleSnapshot(updated)
            if (before.entries != after.entries) recordTimetableSync(code, label, owner, true, before.visibleCount)
            before to after
        }
        metadata?.let { (before, after) ->
            if (before.entries != after.entries) {
                publishChange(AcademicDataChange(timetableSemesters = setOf(code),
                    examCourseHintsChanged = before.examHints != after.examHints,
                    affectedDates = agendaDates(before, after)))
            }
        }
        // 成功但无课程变化也通知设置页重读时间，不触发课表重绘和后台排程。
        publishChange(AcademicDataChange(semesterMetadataChanged = true))
        return "同步完成，共 ${(metadata?.first ?: initial.after).visibleCount} 门课程"
    }

    private fun recordTimetableSync(code: String, label: String, owner: String, changed: Boolean, count: Int) {
        val time = System.currentTimeMillis()
        if (changed) prefs.putString("scheduleContentChangedAt:$owner:$code", time.toString())
        courses.upsertSemester(SemesterInfo(code, label, true, count, time))
    }

    private fun mergeRows(rows: List<StoredCourse>, existing: List<StoredCourse>, incoming: List<StoredCourse>): List<StoredCourse> {
        require(incoming.isNotEmpty()) { "服务器返回空课表，已保留本地数据" }
        val plan = SyncMerger.merge(existing, incoming)
        if (plan.insert.isEmpty() && plan.update.isEmpty() && plan.deleteIds.isEmpty()) return rows
        val inserted = courses.insertAll(plan.insert)
        plan.update.forEach { courses.update(it) }
        plan.deleteIds.forEach { courses.deleteById(it) }
        val updated = plan.update.associateBy(StoredCourse::id)
        val removed = plan.deleteIds.toSet()
        return rows.asSequence().filterNot { it.id in removed }.map { updated[it.id] ?: it }.toList() + inserted
    }

    private fun carryCourseMetadata(saved: List<StoredCourse>, rows: List<StoredCourse>): List<StoredCourse> {
        val existing = saved.filter { it.userState == StoredCourse.STATE_UNTOUCHED }.associateBy(CourseKeys::upgradedIdentity)
        return rows.map { row ->
            val previous = existing[row.identityKey] ?: return@map row
            row.withCourseMetadata(row.copy(courseType = row.courseType.ifBlank { previous.courseType },
                assessmentMethod = row.assessmentMethod.ifBlank { previous.assessmentMethod },
                isRetake = row.isRetake || previous.isRetake,
                isAttendanceExempt = row.isAttendanceExempt ?: previous.isAttendanceExempt))
        }
    }

    private fun StoredCourse.withCourseMetadata(meta: StoredCourse): StoredCourse = copy(
        courseType = meta.courseType, assessmentMethod = meta.assessmentMethod, isRetake = meta.isRetake,
        isAttendanceExempt = meta.isAttendanceExempt,
        contentHash = CourseKeys.contentHash(periodEnd, teacher, location, startTime, endTime, periodsCsv(),
            meta.courseType, meta.isRetake, meta.assessmentMethod))

    /** 用第一周日期加七天推算后续周。 */
    private fun seedWeekDates(semester: String, anchor: LocalDate, maxWeek: Int) {
        val repo = courses
        db.withTransaction { _ ->
            for (week in 1..maxWeek) {
                val monday = anchor.plusDays(((week - 1) * 7).toLong())
                repo.saveWeekDates(
                    semester, week,
                    (1..7).map { day -> day to monday.plusDays((day - 1).toLong()).toString() }
                )
            }
        }
    }

}


private fun refreshSystemSurfaces() {
    val context = AppCore.context
    runCatching { cn.wyu.timetable.ReminderScheduler.rebuildFromLocalData(context) }
    runCatching { cn.wyu.timetable.reminder.LiveNotificationManager.refresh(context) }
    runCatching { cn.wyu.timetable.widget.WidgetUpdater.updateAll(context) }
}
