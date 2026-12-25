package cn.wyu.timetable.data

import cn.wyu.timetable.net.GradeRecord
import org.json.JSONObject
import java.text.Normalizer
import java.util.Locale

/** 只将能确定为同一学期、同一课程的一对考试与成绩合并；多场考试不重复挂同一份成绩。 */
internal object ExamRecordProjection {
    data class CourseHint(val semester: String, val name: String, val taskId: String, val retake: Boolean)
    data class Record(val exam: Exam?, val grade: GradeRecord?, val tags: List<String>) {
        val semester get() = exam?.semester ?: requireNotNull(grade).semester
        val name get() = exam?.name ?: requireNotNull(grade).name
    }
    private fun key(semester: String, name: String) = semester.trim() to Normalizer.normalize(name, Normalizer.Form.NFKC)
        .filterNot { it.isWhitespace() || Character.isSpaceChar(it) }.lowercase(Locale.ROOT)

    fun merge(exams: List<Exam>, grades: List<GradeRecord>, examTags: Map<String, String>,
        hints: List<CourseHint> = emptyList(), manualTags: Map<String, List<String>> = emptyMap()): List<Record> {
        val metadata = exams.associate { it.id to runCatching { JSONObject(it.raw) }.getOrNull() }
        fun field(exam: Exam, name: String) = metadata[exam.id]?.optString(name).orEmpty().takeUnless { it == "null" }.orEmpty()
        fun task(exam: Exam) = field(exam, "kcrwdm")
        val courseGroups = hints.groupBy { key(it.semester, it.name) }
        val used = mutableSetOf<Int>()
        val byName = grades.indices.groupBy { key(grades[it].semester, grades[it].name) }
        val byTask = grades.indices.filter { grades[it].taskId.isNotBlank() }
            .groupBy { grades[it].semester.trim() to grades[it].taskId.trim() }
        val byCode = grades.indices.filter { grades[it].courseCode.isNotBlank() }
            .groupBy { grades[it].semester.trim() to grades[it].courseCode.trim() }
        fun conflict(left: String, right: String) = left.isNotBlank() && right.isNotBlank() && left.trim() != right.trim()
        data class Match(val exam: Int, val grade: Int, val strength: Int)
        val matches = exams.flatMapIndexed { index, exam ->
            if (exam.id.startsWith("manual:")) return@flatMapIndexed emptyList()
            // 成绩接口提供的是总评 zcj，不能把总评挂在期中考试上。
            // 同一课程有期中、期末时，只让期末参与总评匹配，消除重复卡片而不重复显示分数。
            if (ExamAssessment.of(exam) in setOf(ExamAssessment.MIDTERM, ExamAssessment.CONFLICTING))
                return@flatMapIndexed emptyList()
            val semester = exam.semester.trim()
            val task = task(exam).trim()
            val code = field(exam, "kcdm").trim()
            val state = examTags[exam.id] ?: exam.intrinsicTag.orEmpty()
            // 缓考安排在补考场次时，成绩接口也可能沿用该场次的名称。
            val deferredInMakeup = state == "缓考" && exam.intrinsicTag == "补考"
            val candidates = (byName[key(semester, exam.name)].orEmpty() + byTask[semester to task].orEmpty() +
                byCode[semester to code].orEmpty()).distinct()
            candidates.mapNotNull { gradeIndex ->
                val grade = grades[gradeIndex]
                val sameState = !conflict(state, grade.examTag) || (deferredInMakeup && grade.examTag == "补考")
                if (conflict(task, grade.taskId) || conflict(code, grade.courseCode) || !sameState) null
                else Match(index, gradeIndex, when {
                    task.isNotBlank() && task == grade.taskId.trim() -> 3
                    code.isNotBlank() && code == grade.courseCode.trim() -> 2
                    else -> 1
                })
            }
        }
        // 只接受双方都唯一的最强匹配，不能因遍历顺序或先匹配一条就把剩余歧义强行消除。
        fun strongest(group: List<Match>): List<Match> {
            val strength = group.maxOf(Match::strength)
            return group.filter { it.strength == strength }
        }
        val examChoices = matches.groupBy(Match::exam).mapValues { strongest(it.value) }
        val gradeChoices = matches.groupBy(Match::grade).mapValues { strongest(it.value) }
        val paired = examChoices.mapNotNull { (index, choices) ->
            choices.singleOrNull()?.takeIf { gradeChoices[it.grade]?.singleOrNull() == it }?.let { index to it.grade }
        }.toMap()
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
            val state = exam?.let { examTags[it.id] ?: it.intrinsicTag } ?: grade?.examTag.orEmpty()
            return listOfNotNull(state.takeIf { it.isNotBlank() }, "重修".takeIf { retake })
        }
        val result = exams.mapIndexed { index, exam ->
            val candidate = paired[index]?.let { used.add(it); grades[it] }
            Record(exam, candidate, tags(exam, candidate))
        }.toMutableList()
        grades.forEachIndexed { index, grade -> if (index !in used) result += Record(null, grade, tags(null, grade)) }
        return result
    }
}
