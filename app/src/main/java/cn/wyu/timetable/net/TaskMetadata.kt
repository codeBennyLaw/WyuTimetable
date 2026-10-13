package cn.wyu.timetable.net

import org.json.JSONObject

/** 上课任务是本人的选课数据；同名课程可能属于不同的教学班。 */
data class TaskMetadata(
    val category: String,
    val assessment: String,
    val isRetake: Boolean?,
    val isAttendanceExempt: Boolean? = null
) {
    companion object {
        /** 同一学期内必须同时匹配课程任务号及教学班号。 */
        fun decode(body: String, semester: String): Map<Pair<String, String>, TaskMetadata> {
            val json = JSONObject(body)
            val status = json.optString("code")
            if (status in listOf("-401", "401"))
                throw HttpEngine.SessionExpired("登录会话已失效")
            if (status.isNotBlank() && status != "0" && status != "200")
                throw IllegalArgumentException("上课任务接口返回错误")
            val rows = json.optJSONArray("rows") ?: throw IllegalArgumentException("上课任务格式错误")
            val result = mutableMapOf<Pair<String, String>, TaskMetadata>()
            val conflicts = mutableSetOf<Pair<String, String>>()
            for (index in 0 until rows.length()) {
                val row = rows.optJSONObject(index) ?: throw IllegalArgumentException("上课任务行格式错误")
                if (row.has("xnxqdm") && row.optString("xnxqdm") != semester)
                    throw IllegalArgumentException("上课任务学期与请求不一致")
                fun field(name: String) = if (row.isNull(name)) "" else row.optString(name).trim()
                val task = field("kcrwdm")
                val group = field("jxbdm")
                if (task.isEmpty() || group.isEmpty()) continue
                val key = task to group
                val selection = field("xzfsmc")
                val retake = when {
                    selection.contains("重修") -> true
                    selection.isNotBlank() -> false
                    else -> null
                }
                val value = TaskMetadata(
                    field("kcdlmc").ifBlank { field("kcflmc") },
                    field("khfsmc"), retake,
                    when (field("ismt")) { "1" -> true; "0" -> false; else -> null }
                )
                if (key in result && result[key] != value) conflicts += key
                else if (key !in conflicts) result[key] = value
            }
            conflicts.forEach(result::remove)
            return result
        }
    }
}

fun BulkCourse.withTask(metadata: Map<Pair<String, String>, TaskMetadata>): BulkCourse {
    val row = runCatching { JSONObject(raw) }.getOrNull() ?: return this
    val task = row.optString("kcrwdm").trim()
    val group = row.optString("jxbdm").trim()
    if (task.isEmpty() || group.isEmpty()) return this
    val value = metadata[task to group] ?: return this
    return copy(courseType = value.category.ifBlank { courseType },
        assessmentMethod = value.assessment.ifBlank { assessmentMethod },
        isRetake = value.isRetake ?: isRetake,
        isAttendanceExempt = value.isAttendanceExempt ?: isAttendanceExempt)
}
