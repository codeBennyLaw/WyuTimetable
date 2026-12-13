package cn.wyu.timetable.data

import java.time.LocalDate

/** 考试列表的展示范围：待考和正在考试跨学期显示，检索只限制已结束记录。 */
internal class ExamListProjection private constructor(
    val groups: Map<ExamPresentation.Phase, List<AcademicRecordRow>>,
    val completed: List<AcademicRecordRow>,
    val hasMatchesInOtherSemesters: Boolean
) {
    fun rows(orderedCompleted: List<AcademicRecordRow>): List<AcademicRecordRow> = buildList {
        for (phase in ExamPresentation.Phase.entries) {
            if (phase == ExamPresentation.Phase.COMPLETED) continue
            val entries = groups[phase].orEmpty()
            if (entries.isEmpty()) continue
            add(AcademicRecordRow(phase.label, "${entries.size} 场", section = phase))
            addAll(entries.sortedWith(compareBy<AcademicRecordRow> { it.exam!!.date }
                .thenBy { it.exam!!.startTime }.thenBy { it.title }))
        }
        if (orderedCompleted.isNotEmpty()) {
            val unit = when {
                orderedCompleted.all { it.exam == null } -> "门"
                orderedCompleted.all { it.grade == null } -> "场"
                else -> "条"
            }
            add(AcademicRecordRow("已结束", "${orderedCompleted.size} $unit", section = ExamPresentation.Phase.COMPLETED))
            addAll(orderedCompleted)
        }
    }

    companion object {
        fun create(rows: List<AcademicRecordRow>, matches: List<AcademicRecordRow>, semester: String,
                   now: Long, today: LocalDate, completedSemester: String = semester): ExamListProjection {
            val matched = matches.toHashSet()
            val groups = mutableMapOf<ExamPresentation.Phase, MutableList<AcademicRecordRow>>()
            val completedExams = mutableListOf<AcademicRecordRow>()
            val gradeOnly = mutableListOf<AcademicRecordRow>()
            var otherMatches = false
            for (row in rows) {
                val inSemester = semester.isEmpty() || row.semester == semester
                val phase = if (row.exam == null) ExamPresentation.Phase.COMPLETED
                    else ExamPresentation.of(row.timing, now, today).phase
                if (row.exam != null && (inSemester || phase == ExamPresentation.Phase.UPCOMING || phase == ExamPresentation.Phase.ACTIVE)) {
                    groups.getOrPut(phase) { mutableListOf() }.add(row)
                }
                if (phase == ExamPresentation.Phase.COMPLETED && row in matched) {
                    if (completedSemester.isNotEmpty() && row.semester != completedSemester) otherMatches = true
                    else if (row.exam == null) gradeOnly.add(row) else completedExams.add(row)
                }
            }
            return ExamListProjection(groups, completedExams + gradeOnly, otherMatches)
        }
    }
}
