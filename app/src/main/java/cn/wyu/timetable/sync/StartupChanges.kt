package cn.wyu.timetable.sync

import cn.wyu.timetable.net.PortalIssue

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

    /** 课程与考试分别应用扫描时展示的快照。 */
    fun update(
        refreshSchedule: (ScheduleChangeSnapshot) -> Boolean,
        saveExams: (ExamChangeSnapshot) -> Unit,
        saveAcademic: (List<AcademicChangeSnapshot>) -> Unit = { require(it.isEmpty()) }
    ): Boolean {
        if (schedule != null && !refreshSchedule(schedule)) return false
        examSnapshots.forEach(saveExams)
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

internal enum class DailyScanPhase(val label: String) {
    SCHEDULE("课表"), EXAMS("考试"), FITNESS("体测"), CREDITS("学分");

    val progressText: String get() = "${ordinal + 1}/${entries.size} 检测$label"
}

internal data class DailyScanResult(val changes: StartupChanges, val failed: Map<DailyScanPhase, PortalIssue?> = emptyMap(),
    val error: PortalIssue? = null) {
    val partialFailure: Boolean
        get() = failed.isNotEmpty() && (failed.size < DailyScanPhase.entries.size || changes.hasChanges)

    private val commonIssue: PortalIssue? get() = failed.values.distinct().singleOrNull()
    val isWarning: Boolean get() = partialFailure || error?.isWarning == true || commonIssue?.isWarning == true

    val warning: String? get() {
        error?.let { return it.label }
        if (failed.isEmpty()) return null
        if (failed.size == 1) {
            val (phase, issue) = failed.entries.single()
            return when (issue) {
                PortalIssue.TIMEOUT, PortalIssue.REFRESH_TIMEOUT -> "${phase.label}检测超时"
                PortalIssue.RESPONSE -> "${phase.label}响应异常"
                null -> "${phase.label}检测失败"
                else -> issue.label
            }
        }
        return commonIssue?.label ?: if (partialFailure) "部分检测失败" else "检测失败"
    }
}
