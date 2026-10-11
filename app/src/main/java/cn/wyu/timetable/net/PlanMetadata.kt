package cn.wyu.timetable.net

import org.json.JSONObject

/** 培养方案是课程定义，不代表本人是否已经选课或是否重修。 */
data class PlanMetadata(val category: String, val assessment: String) {
    companion object {
        fun decode(body: String, semester: String): Map<String, PlanMetadata> {
            val json = JSONObject(body)
            val status = json.optString("code")
            if (status in listOf("-401", "401"))
                throw HttpEngine.SessionExpired("登录会话已失效")
            if (status.isNotBlank() && status != "0" && status != "200")
                throw IllegalArgumentException("培养方案课程接口返回错误")
            val rows = json.optJSONArray("rows") ?: throw IllegalArgumentException("培养方案课程格式错误")
            val result = mutableMapOf<String, PlanMetadata>()
            val conflicts = mutableSetOf<String>()
            for (i in 0 until rows.length()) {
                val row = rows.optJSONObject(i) ?: throw IllegalArgumentException("培养方案课程行错误")
                if (row.optString("xnxqdm1") != semester) continue
                val code = row.optString("kcdm").trim()
                if (code.isEmpty()) continue
                val value = PlanMetadata(row.optString("kcdlmc").trim()
                    .ifBlank { row.optString("kcflmc").trim() }, row.optString("khfsmc").trim())
                if (code in result && result[code] != value) conflicts.add(code)
                else result[code] = value
            }
            conflicts.forEach(result::remove)
            return result
        }
    }
}

/** 只按教务课程代码匹配，不按课程名猜测。 */
fun BulkCourse.withPlan(metadata: Map<String, PlanMetadata>): BulkCourse {
    val code = runCatching { JSONObject(raw).optString("kcdm").trim() }.getOrDefault("")
    if (code.isEmpty()) return this
    val plan = metadata[code] ?: return this
    return copy(courseType = courseType.ifBlank { plan.category },
        assessmentMethod = assessmentMethod.ifBlank { plan.assessment })
}

/** 仅在同一轮刷新中复用培养方案原始响应，按目标学期独立解析。 */
internal class PlanMetadataSnapshot(private val load: () -> String) {
    private var body: String? = null

    @Synchronized
    fun forSemester(semester: String): Map<String, PlanMetadata> {
        val source = body ?: load()
        return PlanMetadata.decode(source, semester).also { body = source }
    }
}
