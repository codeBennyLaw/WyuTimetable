package cn.wyu.timetable.net

import org.json.JSONObject

/** 成绩接口只返回已经登记的课程；严格按学期和任务号补全课表。 */
data class GradeMetadata(val courseType: String, val assessmentMethod: String, val isRetake: Boolean) {
    companion object {
        fun decode(body: String, semester: String): Map<String, GradeMetadata> {
            val json = JSONObject(body)
            val code = json.optString("code")
            if (code == "-401" || code == "401") throw HttpEngine.SessionExpired("登录会话已失效")
            if (code.isNotBlank() && code != "0" && code != "200")
                throw IllegalArgumentException("成绩接口返回错误")
            val rows = json.optJSONArray("rows") ?: throw IllegalArgumentException("成绩接口格式错误")
            val result = mutableMapOf<String, GradeMetadata>()
            for (index in 0 until rows.length()) {
                val row = rows.optJSONObject(index) ?: throw IllegalArgumentException("成绩行格式错误")
                if (row.optString("xnxqdm") != semester) continue
                val task = row.optString("kcrwdm").trim()
                if (task.isEmpty()) continue // 同名课程不一定属于同一教学班。
                val type = row.optString("kcdlmc").trim().ifBlank { row.optString("kcflmc").trim() }
                val assessment = row.optString("khfsmc").trim().ifBlank { row.optString("khfs").trim() }
                    .takeIf { it.isNotBlank() && it.any(Char::isLetter) }.orEmpty()
                val retake = sequenceOf("ksxzmc", "xzfsmc", "cxxzmc")
                    .any { row.optString(it).contains("重修") }
                result[task] = GradeMetadata(type, assessment, retake)
            }
            return result
        }
    }
}

/** 不使用课程名推断；空字段不会冲掉课表原有值。 */
fun BulkCourse.withGrade(metadata: Map<String, GradeMetadata>): BulkCourse {
    val task = runCatching { JSONObject(raw).optString("kcrwdm").trim() }.getOrDefault("")
    if (task.isEmpty()) return this
    val grade = metadata[task] ?: return this
    return copy(courseType = grade.courseType.ifBlank { courseType },
        assessmentMethod = grade.assessmentMethod.ifBlank { assessmentMethod },
        isRetake = isRetake || grade.isRetake)
}
