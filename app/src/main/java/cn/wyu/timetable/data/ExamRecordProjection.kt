package cn.wyu.timetable.data

import cn.wyu.timetable.net.GradeRecord
import org.json.JSONObject

/** 只将能确定为同一学期、同一课程的一对考试与成绩合并；多场考试不重复挂同一份成绩。 */
internal object ExamRecordProjection {
    data class CourseHint(val semester: String, val name: String, val taskId: String, val retake: Boolean)
    data class Record(val exam: Exam?, val grade: GradeRecord?, val tags: List<String>) {
        val semester get() = exam?.semester ?: requireNotNull(grade).semester
        val name get() = exam?.name ?: requireNotNull(grade).name
    }
    private fun key(semester: String, name: String) = semester to name.replace(Regex("\\s+"), "").lowercase()

    fun merge(exams: List<Exam>, grades: List<GradeRecord>, examTags: Map<String, String>,
        hints: List<CourseHint> = emptyList(), manualTags: Map<String, List<String>> = emptyMap()): List<Record> {
        val metadata = exams.associate { it.id to runCatching { JSONObject(it.raw) }.getOrNull() }
        fun field(exam: Exam, name: String) = metadata[exam.id]?.optString(name).orEmpty().takeUnless { it == "null" }.orEmpty()
        fun task(exam: Exam) = field(exam, "kcrwdm")
        val portal = exams.filterNot { it.id.startsWith("manual:") }.groupBy { key(it.semester, it.name) }
        val gradeGroups = grades.groupBy { key(it.semester, it.name) }
        val courseGroups = hints.groupBy { key(it.semester, it.name) }
        val used = mutableSetOf<GradeRecord>()
        fun tags(exam: Exam?, grade: GradeRecord?): List<String> {
            if (exam?.id?.startsWith("manual:") == true) return manualTags[exam.id].orEmpty().filter { it != "考试" }
            val semester = exam?.semester ?: requireNotNull(grade).semester
            val name = exam?.name ?: requireNotNull(grade).name
            val taskId = grade?.taskId?.ifBlank { exam?.let(::task).orEmpty() } ?: exam?.let(::task).orEmpty()
            val candidates = courseGroups[key(semester, name)].orEmpty().let { all ->
                if (taskId.isNotBlank() && all.any { it.taskId.isNotBlank() }) all.filter { it.taskId == taskId } else all
            }
            // 不凭“不及格”或跨学期同名课程推断重修；同名多教学班的标记不一致时不传播。
            val retake = grade?.isRetake == true || candidates.map { it.retake }.distinct().singleOrNull() == true ||
                exam?.let { e -> listOf(e.kind, field(e, "ksxzmc"), field(e, "xzfsmc"))
                    .any { it.contains("重修") } } == true
            val state = grade?.examTag?.takeIf { it.isNotBlank() } ?: exam?.let { examTags[it.id] ?: it.intrinsicTag }.orEmpty()
            return listOfNotNull(state.takeIf { it.isNotBlank() }, "重修".takeIf { retake })
        }
        val result = exams.map { exam ->
            val groupKey = key(exam.semester, exam.name)
            val candidate = gradeGroups[groupKey]?.singleOrNull()?.takeIf { grade ->
                !exam.id.startsWith("manual:") && portal[groupKey]?.size == 1 &&
                    (task(exam).isBlank() || grade.taskId.isBlank() || task(exam) == grade.taskId) &&
                    (field(exam, "kcdm").isBlank() || grade.courseCode.isBlank() || field(exam, "kcdm") == grade.courseCode) &&
                    (grade.examTag.isBlank() || (examTags[exam.id] ?: exam.intrinsicTag).isNullOrBlank() ||
                        grade.examTag == (examTags[exam.id] ?: exam.intrinsicTag))
            }
            candidate?.let(used::add)
            Record(exam, candidate, tags(exam, candidate))
        }.toMutableList()
        grades.filterNot { it in used }.forEach { result += Record(null, it, tags(null, it)) }
        return result
    }
}
