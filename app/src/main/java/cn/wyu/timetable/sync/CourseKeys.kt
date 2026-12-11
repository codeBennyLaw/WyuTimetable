package cn.wyu.timetable.sync

import cn.wyu.timetable.data.StoredCourse
import org.json.JSONArray
import org.json.JSONObject
import cn.wyu.timetable.toDigestHex
import java.security.MessageDigest

/** 同步覆盖和旧数据迁移使用的稳定键。 */
object CourseKeys {
    fun identity(
        semester: String,
        week: Int,
        date: String,
        dayOfWeek: Int,
        periodStart: Int,
        name: String
    ): String = listOf(semester, week, date, dayOfWeek, periodStart, name).joinToString("|")

    private fun portal(raw: String): JSONObject? = runCatching { JSONObject(raw) }.getOrNull()

    private fun JSONObject.text(key: String): String =
        if (isNull(key)) "" else optString(key).trim()

/** 课程任务和教学班用于区分同名课程。 */
    fun portalVariant(raw: String): String {
        val row = portal(raw) ?: return ""
        val course = row.text("kcrwdm")
        val group = row.text("jxbdm")
        return if (course.isEmpty() || group.isEmpty()) ""
        else JSONArray(listOf(course, group)).toString()
    }

    fun portalCourse(raw: String): String = portal(raw)?.text("kcrwdm").orEmpty()

    fun courseCountKey(raw: String, name: String): String =
        portalCourse(raw).takeIf { it.isNotEmpty() }?.let { "portal:$it" } ?: "name:$name"

/** v2 不包含派生日期和可编辑字段。 */
    fun sourceIdentity(
        semester: String, week: Int, dayOfWeek: Int, periodStart: Int, name: String, raw: String
    ): String {
        val variant = portalVariant(raw)
        val source = if (variant.isEmpty()) "name:$name" else "portal:$variant"
        return "v2:" + JSONArray(listOf(semester, week, dayOfWeek, periodStart, source)).toString()
    }

/** 读取旧数据原始坐标，不使用用户编辑字段。 */
    private fun legacyParts(row: StoredCourse): List<String>? =
        row.identityKey.split('|', limit = 6).takeIf {
            it.size == 6 && it[0] == row.semester &&
                it[1].toIntOrNull() != null && it[3].toIntOrNull() != null && it[4].toIntOrNull() != null
        }

    fun upgradedIdentity(row: StoredCourse): String {
        if (row.identityKey.startsWith("v2:")) return row.identityKey
        val parts = legacyParts(row) ?: return row.identityKey
        return sourceIdentity(parts[0], parts[1].toInt(), parts[3].toInt(), parts[4].toInt(), parts[5], row.raw)
    }

/** 旧数据缺少稳定 ID 时的迁移备用键。 */
    fun legacyAlias(row: StoredCourse): String {
        val parts = legacyParts(row)
        val values = if (parts != null) listOf(parts[0], parts[1], parts[3], parts[4], parts[5])
        else listOf(row.semester, row.week.toString(), row.dayOfWeek.toString(), row.periodStart.toString(), row.name)
        return JSONArray(values).toString()
    }

    fun contentHash(
        periodEnd: Int,
        teacher: String,
        location: String,
        startTime: String,
        endTime: String,
        periodsCsv: String,
        courseType: String = "",
        isRetake: Boolean = false,
        assessmentMethod: String = ""
    ): String = sha1(listOf(periodEnd, teacher, location, startTime, endTime, periodsCsv, courseType, isRetake, assessmentMethod).joinToString("|"))

    fun sha1(value: String): String =
        MessageDigest.getInstance("SHA-1").digest(value.toByteArray(Charsets.UTF_8))
            .toDigestHex()
}
