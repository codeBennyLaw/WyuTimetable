package cn.wyu.timetable.data

import org.json.JSONObject

/** 只认门户明确给出的考试阶段，不从考试先后顺序或数字代码推断期末。 */
internal enum class ExamAssessment(val label: String) {
    UNKNOWN(""), MIDTERM("期中"), FINAL("期末"), CONFLICTING("");

    companion object {
        fun of(exam: Exam): ExamAssessment {
            val raw = runCatching { JSONObject(exam.raw) }.getOrNull()
            val values = listOf(exam.kind) + listOf("ksaplxmc", "kslbmc", "kslxmc", "ksxsmc", "ksxzmc", "ksmc")
                .map { raw?.optString(it).orEmpty() }
            val midterm = values.any { it.contains("期中") }
            val final = values.any { it.contains("期末") }
            return when {
                midterm && final -> CONFLICTING
                midterm -> MIDTERM
                final -> FINAL
                else -> UNKNOWN
            }
        }
    }
}
