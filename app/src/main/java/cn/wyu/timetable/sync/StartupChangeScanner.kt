package cn.wyu.timetable.sync

import android.util.Log
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.auth.SessionManager
import cn.wyu.timetable.data.AcademicReadRepository
import cn.wyu.timetable.data.Exam
import cn.wyu.timetable.data.ExamRepository
import cn.wyu.timetable.data.PrefsRepository
import cn.wyu.timetable.data.TimetableDb
import cn.wyu.timetable.data.TimetableRepository
import cn.wyu.timetable.net.AcademicApiClient
import cn.wyu.timetable.net.AcademicContent
import cn.wyu.timetable.net.AcademicReadClient
import cn.wyu.timetable.net.HttpEngine
import cn.wyu.timetable.net.PortalIssue
import cn.wyu.timetable.net.WeekMath
import java.time.LocalDate
import java.util.concurrent.TimeUnit

/** 在后台对照教务与本地数据，汇总为一份待确认的变更。 */
internal object StartupChangeScanner {
    private fun attemptKey(owner: String) = "dailyScanAttempted:$owner"

    fun wasAttempted(db: TimetableDb, today: String, owner: String): Boolean {
        val saved = db.preferenceCache.snapshot()
        if (saved[attemptKey(owner)] == today) return true
        // 覆盖安装时沿用旧版同一账号已经写入的当日检测进度。
        return saved[scheduleCheckedKey(owner)] == today ||
            saved[examCheckedKey(owner, WeekMath.defaultSemesterCode(LocalDate.parse(today)))] == today ||
            listOf("GRADES", "FITNESS", "CREDITS").any { saved["academicChecked:$it:$owner"] == today }
    }

    // 领取同步名额后才记录当天尝试，进程重启也能读到已提交的标记。
    fun claimDay(db: TimetableDb, prefs: PrefsRepository, today: String, owner: String): Boolean =
        db.withTransaction {
            if (db.currentOwner() != owner || wasAttempted(db, today, owner)) return@withTransaction false
            prefs.putString(attemptKey(owner), today)
            true
        }

    fun scan(today: String, owner: String, db: TimetableDb, prefs: PrefsRepository, courses: TimetableRepository,
        exams: ExamRepository, session: SessionManager, onProgress: (DailyScanPhase) -> Unit): DailyScanResult =
        HttpEngine.withRequestDeadline(System.nanoTime() + TimeUnit.SECONDS.toNanos(120)) {
            onProgress(DailyScanPhase.SCHEDULE)
            if (!session.ensureSession(silent = true)) {
                return@withRequestDeadline DailyScanResult(StartupChanges(null, null), error = PortalIssue.EXPIRED)
            }
            val engine = session.engineForOwner(owner)
            val portal = AcademicApiClient(engine)
            val records = AcademicReadClient(engine)
            val failed = linkedMapOf<DailyScanPhase, PortalIssue?>()
            fun recordFailure(phase: DailyScanPhase, error: Throwable) {
                val issue = PortalIssue.from(error)
                if (phase !in failed || failed[phase] == null) failed[phase] = issue
            }
            fun <T> checkSource(phase: DailyScanPhase, default: T, check: () -> T): T {
                db.requireOwner(owner)
                return try {
                    check()
                } catch (error: HttpEngine.SessionExpired) {
                    throw error
                } catch (error: Exception) {
                    recordFailure(phase, error)
                    Log.w("WyuTimetable", "Daily academic check failed for ${phase.name}", error)
                    default
                }
            }

            fun checkRecord(kind: String, phase: DailyScanPhase) = checkSource(phase, null) {
                AcademicDataSync.compare(kind, today, owner, db, prefs, records)
            }
            val schedule = checkSource(DailyScanPhase.SCHEDULE, null) {
                checkScheduleChanges(today, owner, prefs) {
                    ColdStartScheduleCheck.compare(LocalDate.parse(today), owner, courses, portal) { db.requireOwner(owner) }
                }
            }
            onProgress(DailyScanPhase.EXAMS)
            val grades = checkRecord("GRADES", DailyScanPhase.EXAMS)
            val newCodes = grades?.let { gradeSemesters(it.body) }.orEmpty()
            val examChanges = checkSource(DailyScanPhase.EXAMS, emptyList()) {
                checkExamChanges(today, owner, newCodes, db, prefs, courses, exams, portal) { recordFailure(DailyScanPhase.EXAMS, it) }
            }
            onProgress(DailyScanPhase.FITNESS)
            val fitness = checkRecord("FITNESS", DailyScanPhase.FITNESS)
            onProgress(DailyScanPhase.CREDITS)
            val credits = checkRecord("CREDITS", DailyScanPhase.CREDITS)
            val changes = StartupChanges(schedule, examChanges.firstOrNull(), listOfNotNull(grades, fitness, credits), examChanges.drop(1))
            DailyScanResult(changes, failed)
        }

    private fun gradeSemesters(body: String): List<String> =
        runCatching { AcademicContent.grades(body).map { it.semester } }.getOrDefault(emptyList())

    private fun checkExamChanges(today: String, owner: String, extraCodes: List<String>, db: TimetableDb,
        prefs: PrefsRepository, courses: TimetableRepository, exams: ExamRepository, portal: AcademicApiClient,
        onFailure: (Throwable) -> Unit): List<ExamChangeSnapshot> {
        val grades = AcademicReadRepository(db).get(owner, "GRADES")
            ?.let { gradeSemesters(it.body) }.orEmpty()
        val codes = (extraCodes + grades + exams.all().map { it.semester } + courses.semesters().map { it.code } +
            WeekMath.defaultSemesterCode(LocalDate.parse(today))).filter { it.matches(Regex("20\\d{4}")) }.distinct().sortedDescending()
        return scanExams(codes, owner, today, prefs, exams::forSemester, portal::fetchExams, db::currentOwner, onFailure)
    }

    internal fun scanExams(
        semesters: List<String>, owner: String, today: String, prefs: PrefsRepository,
        local: (String) -> List<Exam>, remote: (String) -> List<Exam>,
        currentOwner: () -> String? = { AppCore.account.get()?.username },
        onFailure: (Throwable) -> Unit = {}
    ): List<ExamChangeSnapshot> = semesters.mapNotNull { semester ->
        if (currentOwner() != owner || prefs.getString(examCheckedKey(owner, semester)) == today) null
        else {
            runCatching {
                val saved = local(semester)
                val latest = remote(semester)
                if (currentOwner() != owner) return@runCatching null
                val changes = ExamChanges.between(saved, latest)
                val fingerprint = ExamChanges.fingerprint(latest)
                if (!changes.hasChanges || prefs.getString(ignoredExamKey(owner, semester)) == fingerprint) {
                    prefs.putString(examCheckedKey(owner, semester), today)
                    null
                } else ExamChangeSnapshot(semester, fingerprint, latest, changes, ExamChanges.fingerprint(saved), owner)
            }.onFailure {
                if (it is HttpEngine.SessionExpired) throw it
                onFailure(it)
                Log.w("WyuTimetable", "Exam check failed for semester $semester", it)
            }.getOrNull()
        }
    }

    internal fun examCheckedKey(owner: String, semester: String) = "examChecked:$owner:$semester"

    internal fun ignoredExamKey(owner: String?, semester: String) =
        if (owner == null) "ignoredExams:$semester" else "ignoredExams:$owner:$semester"
    internal fun scheduleCheckedKey(owner: String?) = if (owner == null) "scheduleCheckedDate" else "scheduleChecked:$owner"
    internal fun ignoredScheduleKey(owner: String?, semester: String) =
        if (owner == null) "ignoredSchedule:$semester" else "ignoredSchedule:$owner:$semester"

    private fun checkScheduleChanges(today: String, owner: String, prefs: PrefsRepository,
        compare: () -> ScheduleChangeSnapshot?): ScheduleChangeSnapshot? {
        val key = scheduleCheckedKey(owner)
        if (prefs.getString(key) == today) return null
        val snapshot = compare()
        if (snapshot == null || !snapshot.hasChanges ||
            prefs.getString(ignoredScheduleKey(owner, snapshot.semester)) == snapshot.fingerprint) {
            prefs.putString(key, today)
            return null
        }
        return snapshot
    }

    fun ignore(changes: StartupChanges, today: String) {
        val owner = AppCore.account.get()?.username
        changes.schedule?.takeIf { it.owner == null || it.owner == owner }?.let {
            AppCore.prefs.putString(ignoredScheduleKey(it.owner, it.semester), it.fingerprint)
            AppCore.prefs.putString(scheduleCheckedKey(it.owner), today)
        }
        changes.examSnapshots.forEach {
            if (it.owner == null || it.owner == owner) {
                AppCore.prefs.putString(ignoredExamKey(it.owner, it.semester), it.fingerprint)
                owner?.let { name -> AppCore.prefs.putString(examCheckedKey(name, it.semester), today) }
            }
        }
        changes.academic.forEach {
            AppCore.prefs.putString("ignoredAcademic:${it.kind}:${it.owner}", it.fingerprint)
            AppCore.prefs.putString("academicChecked:${it.kind}:${it.owner}", today)
        }
    }
}
