package cn.wyu.timetable.sync

import android.util.Log
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.data.AcademicReadRepository
import cn.wyu.timetable.data.Exam
import cn.wyu.timetable.data.PrefsRepository
import cn.wyu.timetable.net.AcademicContent
import cn.wyu.timetable.net.HttpEngine
import cn.wyu.timetable.net.WeekMath
import java.time.LocalDate
import java.util.concurrent.TimeUnit

/** 在后台对照教务与本地数据，汇总为一份待确认的变更。 */
internal object StartupChangeScanner {
    fun scan(today: String, owner: String, onResult: (StartupChanges, ScanStatus) -> Unit) {
        Thread({
            val empty = StartupChanges(null, null)
            if (AppCore.syncEngine.isRunning) {
                onResult(empty, ScanStatus.BUSY)
                return@Thread
            }
            val before = AppCore.account.get()
            if (before?.username != owner) {
                onResult(empty, ScanStatus.SUCCESS)
                return@Thread
            }
            val date = LocalDate.parse(today)
            if (AppCore.syncEngine.syncInitialTimetables(owner, date)) {
                onResult(empty, ScanStatus.BUSY)
                return@Thread
            }
            val pending = AppCore.syncEngine.timetableImportPending(owner, date)
            if (!before.hasPassword) {
                onResult(empty, if (pending) ScanStatus.FAILED else ScanStatus.SUCCESS)
                return@Thread
            }
            HttpEngine.withRequestDeadline(System.nanoTime() + TimeUnit.SECONDS.toNanos(120)) {
                val ready = runCatching { AppCore.session.ensureSession(silent = true) }.getOrDefault(false)
                if (!ready) {
                    onResult(empty, ScanStatus.FAILED)
                    return@withRequestDeadline
                }
                // 普通检查成功时，仍允许下次回到前台继续未完成的学期导入。
                var status = if (pending) ScanStatus.FAILED else ScanStatus.SUCCESS
                fun failed() { if (status == ScanStatus.SUCCESS) status = ScanStatus.FAILED }
                fun <T> checkSource(default: T, check: () -> T): T {
                    if (AppCore.syncEngine.isRunning) {
                        status = ScanStatus.BUSY
                        return default
                    }
                    return runCatching { AppCore.db.requireOwner(owner); check() }
                        .onFailure { failed(); Log.w("WyuTimetable", "Daily academic check failed", it) }
                        .getOrDefault(default)
                }
                val schedule = checkSource<ScheduleChangeSnapshot?>(null) { checkScheduleChanges(today, owner) }
                val records = checkSource(emptyList()) { AcademicDataSync.compare(today, ::failed) }
                val newCodes = records.filter { it.kind == "GRADES" }.flatMap { gradeSemesters(it.body) }
                val exams = checkSource(emptyList()) { checkExamChanges(today, owner, newCodes, ::failed) }
                onResult(StartupChanges(schedule, exams.firstOrNull(), records, exams.drop(1)), status)
            }
        }, "daily-academic-compare").start()
    }

    private fun gradeSemesters(body: String): List<String> =
        runCatching { AcademicContent.grades(body).map { it.semester } }.getOrDefault(emptyList())

    private fun checkExamChanges(today: String, owner: String, extraCodes: List<String>,
        onFailure: () -> Unit): List<ExamChangeSnapshot> {
        val grades = AcademicReadRepository(AppCore.db).get(owner, "GRADES")
            ?.let { gradeSemesters(it.body) }.orEmpty()
        val codes = (extraCodes + grades + AppCore.exams.all().map { it.semester } + AppCore.courses.semesters().map { it.code } +
            WeekMath.defaultSemesterCode(LocalDate.parse(today))).filter { it.matches(Regex("20\\d{4}")) }.distinct().sortedDescending()
        val pending = codes.filter { AppCore.prefs.getString(examCheckedKey(owner, it)) != today }
        if (pending.isEmpty()) return emptyList()
        val client = cn.wyu.timetable.net.AcademicApiClient(AppCore.session.engineForOwner(owner))
        return scanExams(pending, owner, today, AppCore.prefs, AppCore.exams::forSemester, client::fetchExams, onFailure = onFailure)
    }

    internal fun scanExams(
        semesters: List<String>, owner: String, today: String, prefs: PrefsRepository,
        local: (String) -> List<Exam>, remote: (String) -> List<Exam>,
        currentOwner: () -> String? = { AppCore.account.get()?.username },
        onFailure: () -> Unit = {}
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
            }.onFailure { onFailure(); Log.w("WyuTimetable", "Exam check failed for semester $semester", it) }.getOrNull()
        }
    }

    internal fun examCheckedKey(owner: String, semester: String) = "examChecked:$owner:$semester"

    internal fun ignoredExamKey(owner: String?, semester: String) =
        if (owner == null) "ignoredExams:$semester" else "ignoredExams:$owner:$semester"
    internal fun scheduleCheckedKey(owner: String?) = if (owner == null) "scheduleCheckedDate" else "scheduleChecked:$owner"
    internal fun ignoredScheduleKey(owner: String?, semester: String) =
        if (owner == null) "ignoredSchedule:$semester" else "ignoredSchedule:$owner:$semester"

    private fun checkScheduleChanges(today: String, owner: String): ScheduleChangeSnapshot? {
        val key = scheduleCheckedKey(owner)
        if (AppCore.prefs.getString(key) == today) return null
        val snapshot = ColdStartScheduleCheck.compare(LocalDate.parse(today), owner)
        if (snapshot == null || !snapshot.hasChanges ||
            AppCore.prefs.getString(ignoredScheduleKey(owner, snapshot.semester)) == snapshot.fingerprint) {
            AppCore.prefs.putString(key, today)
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
