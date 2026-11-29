package cn.wyu.timetable.sync

import android.util.Log
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.data.AcademicReadRepository
import cn.wyu.timetable.net.AcademicContent
import cn.wyu.timetable.net.WeekMath
import java.time.LocalDate

/** 在后台对照教务与本地数据，汇总为一份待确认的变更。 */
internal object StartupChangeScanner {
    fun scan(today: String, onResult: (StartupChanges) -> Unit) {
        val batch = StartupChangeBatch(includeAcademic = true)
        Thread({
            val result = runCatching { checkScheduleChanges(today) }
                .onFailure { Log.w("WyuTimetable", "Cold-start schedule check failed", it) }.getOrNull()
            batch.completeSchedule(result)?.let { onResult(it) }
        }, "schedule-compare").start()
        Thread({
            val records = runCatching { AcademicDataSync.compare(today) }.getOrDefault(emptyList())
            batch.completeAcademic(records)?.let { onResult(it) }
            val newCodes = records.filter { it.kind == "GRADES" }.flatMap { snapshot ->
                gradeSemesters(snapshot.body)
            }
            val exams = runCatching { checkExamChanges(today, newCodes) }
                .onFailure { Log.w("WyuTimetable", "Exam check failed", it) }.getOrDefault(emptyList())
            batch.completeExamSnapshots(exams)?.let { onResult(it) }
        }, "academic-compare").start()
    }

    private fun gradeSemesters(body: String): List<String> =
        runCatching { AcademicContent.grades(body).map { it.semester } }.getOrDefault(emptyList())

    private fun checkExamChanges(today: String, extraCodes: List<String>): List<ExamChangeSnapshot> {
        if (AppCore.prefs.getString("examCheckedDate") == today) return emptyList()
        val account = AppCore.account.get() ?: return emptyList()
        if (!account.hasPassword || !AppCore.session.ensureSession(silent = true)) return emptyList()
        val grades = AcademicReadRepository(AppCore.db).get(account.username, "GRADES")
            ?.let { gradeSemesters(it.body) }.orEmpty()
        val codes = (extraCodes + grades + AppCore.exams.all().map { it.semester } + AppCore.courses.semesters().map { it.code } +
            WeekMath.defaultSemesterCode(LocalDate.parse(today))).filter { it.matches(Regex("20\\d{4}")) }.distinct().sortedDescending()
        var succeeded = true
        val result = codes.mapNotNull { semester ->
            runCatching {
                check(AppCore.account.get()?.username == account.username) { "账号已变化" }
                val saved = AppCore.exams.forSemester(semester)
                val remote = AppCore.apiClient().fetchExams(semester)
                val changes = ExamChanges.between(saved, remote)
                val fingerprint = ExamChanges.fingerprint(remote)
                if (!changes.hasChanges || AppCore.prefs.getString("ignoredExams:$semester") == fingerprint) null
                else ExamChangeSnapshot(semester, fingerprint, remote, changes, ExamChanges.fingerprint(saved), account.username)
            }.onFailure { succeeded = false }.getOrNull()
        }
        if (succeeded && result.isEmpty() && AppCore.account.get()?.username == account.username) AppCore.prefs.putString("examCheckedDate", today)
        return result
    }

    private fun checkScheduleChanges(today: String): ScheduleChangeSnapshot? {
        if (AppCore.prefs.getString("scheduleCheckedDate") == today) return null
        val snapshot = ColdStartScheduleCheck.compare() ?: return null
        if (!snapshot.hasChanges || AppCore.prefs.getString("ignoredSchedule:${snapshot.semester}") == snapshot.fingerprint) {
            AppCore.prefs.putString("scheduleCheckedDate", today)
            return null
        }
        return snapshot
    }

    fun ignore(changes: StartupChanges, today: String) {
        changes.schedule?.let {
            AppCore.prefs.putString("ignoredSchedule:${it.semester}", it.fingerprint)
            AppCore.prefs.putString("scheduleCheckedDate", today)
        }
        changes.examSnapshots.forEach {
            AppCore.prefs.putString("ignoredExams:${it.semester}", it.fingerprint)
            AppCore.prefs.putString("examCheckedDate", today)
        }
        changes.academic.forEach {
            AppCore.prefs.putString("ignoredAcademic:${it.kind}:${it.owner}", it.fingerprint)
            AppCore.prefs.putString("academicChecked:${it.kind}:${it.owner}", today)
        }
    }
}
