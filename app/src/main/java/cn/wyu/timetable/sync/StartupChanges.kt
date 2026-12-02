package cn.wyu.timetable.sync

import cn.wyu.timetable.data.Exam

/** 保留本轮考试对照的完整快照，确认前不落库。 */
internal data class ExamChangeSnapshot(
    val semester: String,
    val fingerprint: String,
    val exams: List<Exam>,
    val changes: ExamChanges,
    val baselineFingerprint: String? = null,
    val owner: String? = null
)

internal data class StartupChanges(
    val schedule: ScheduleChangeSnapshot?,
    val exams: ExamChangeSnapshot?,
    val academic: List<AcademicChangeSnapshot> = emptyList(),
    val additionalExams: List<ExamChangeSnapshot> = emptyList()
) {
    val examSnapshots get() = listOfNotNull(exams) + additionalExams
    val hasChanges: Boolean get() = schedule != null || exams != null || academic.isNotEmpty() || additionalExams.isNotEmpty()

    /** 同学期的课程刷新已包含考试，不再用较早的考试快照重复覆盖。 */
    fun update(
        refreshSchedule: (ScheduleChangeSnapshot) -> Boolean,
        saveExams: (ExamChangeSnapshot) -> Unit,
        saveAcademic: (List<AcademicChangeSnapshot>) -> Unit = { require(it.isEmpty()) }
    ): Boolean {
        if (schedule != null && !refreshSchedule(schedule)) return false
        examSnapshots.filterNot { it.semester == schedule?.semester }.forEach(saveExams)
        saveAcademic(academic)
        return true
    }
}

/** 两个检查可以任意顺序完成；失败、跳过、无变化均以 null 完成，整轮只交付一次。 */
internal class StartupChangeBatch(includeAcademic: Boolean = false) {
    private var scheduleFinished = false
    private var examsFinished = false
    private var delivered = false
    private var schedule: ScheduleChangeSnapshot? = null
    private var exams: ExamChangeSnapshot? = null
    private var additionalExams = emptyList<ExamChangeSnapshot>()
    private var academic = emptyList<AcademicChangeSnapshot>()
    private var academicFinished = !includeAcademic

    @Synchronized fun completeSchedule(result: ScheduleChangeSnapshot?): StartupChanges? {
        if (scheduleFinished) return null
        scheduleFinished = true
        schedule = result?.takeIf { it.hasChanges }
        return completed()
    }

    @Synchronized fun completeExams(result: ExamChangeSnapshot?): StartupChanges? = completeExamSnapshots(listOfNotNull(result))

    @Synchronized fun completeExamSnapshots(results: List<ExamChangeSnapshot>): StartupChanges? {
        if (examsFinished) return null
        examsFinished = true
        val changed = results.filter { it.changes.hasChanges }
        exams = changed.firstOrNull(); additionalExams = changed.drop(1)
        return completed()
    }

    @Synchronized fun completeAcademic(results: List<AcademicChangeSnapshot>): StartupChanges? {
        if (academicFinished) return null
        academicFinished = true
        academic = results.filter { it.lines.isNotEmpty() }
        return completed()
    }

    private fun completed(): StartupChanges? {
        if (!scheduleFinished || !examsFinished || !academicFinished || delivered) return null
        delivered = true
        return StartupChanges(schedule, exams, academic, additionalExams)
    }
}

internal enum class ScanStatus { SUCCESS, FAILED, BUSY }

/** 同一账号同一天只记成功的检查，失败和同步占用留给下次触发。 */
internal class DailyStartupCheck {
    private data class Day(val date: String, val owner: String)
    private var completedDate: String? = null
    private val completedOwners = mutableSetOf<String>()
    private var running: Day? = null

    fun begin(date: String, owner: String = ""): Boolean {
        val day = Day(date, owner)
        if (running != null || completedDate == date && owner in completedOwners) return false
        running = day
        return true
    }

    fun complete(date: String, owner: String = "", status: ScanStatus = ScanStatus.SUCCESS) {
        val day = Day(date, owner)
        if (running != day) return
        running = null
        if (status == ScanStatus.SUCCESS) {
            if (completedDate != date) completedOwners.clear()
            completedDate = date
            completedOwners += owner
        }
    }
}
