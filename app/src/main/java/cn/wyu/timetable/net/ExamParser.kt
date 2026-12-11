package cn.wyu.timetable.net

import cn.wyu.timetable.data.Exam
import org.json.JSONObject
import cn.wyu.timetable.toDigestHex
import java.security.MessageDigest
import java.time.LocalDate
import java.time.LocalTime

/** Upstream documents only rows/total; reject unknown rows instead of deleting saved exams. */
object ExamParser {
    fun decode(body: String, semester: String, firstMonday: LocalDate? = null): List<Exam> {
        val json = JSONObject(body)
        if (json.optString("code") in listOf("401", "-401")) throw HttpEngine.SessionExpired("登录会话已失效")
        if (json.has("code") && json.optString("code") !in listOf("0", "200"))
            throw IllegalArgumentException("考试接口返回错误，已保留本地数据")
        val rows = json.optJSONArray("rows") ?: throw IllegalArgumentException("考试响应格式未知，已保留本地数据")
        val total = json.optInt("total", -1)
        if (total < 0 || total != rows.length()) throw IllegalArgumentException("考试数据未完整返回，已保留本地数据")
        return (0 until rows.length()).map { index ->
            val row = rows.optJSONObject(index) ?: throw IllegalArgumentException("考试记录格式错误")
            val name = row.first("kcmc", "kskcmc", "courseName")
            val explicitDate = row.first("ksrq", "ksrqmc", "examDate", "ksr", "rq").take(10)
            val date = if (explicitDate.isNotBlank()) explicitDate else {
                val week = row.first("zc").toIntOrNull()
                val day = row.first("xq").toIntOrNull()
                if (firstMonday == null || week !in 1..30 || day !in 1..7) ""
                else firstMonday.plusWeeks((week!! - 1).toLong()).plusDays((day!! - 1).toLong()).toString()
            }
            val range = row.first("kssj").split("--", limit = 2)
            val start = parseTime(range.firstOrNull().orEmpty())
            val end = parseTime(range.getOrNull(1).orEmpty())
                ?: parseTime(row.first("jssj", "endTime"))
            if (name.isBlank() || runCatching { LocalDate.parse(date) }.isFailure ||
                start == null || end == null || end <= start)
                throw IllegalArgumentException("考试时间或课程名称格式未知，已保留本地数据")
            val identity = row.first("ksrwdm", "ksrwId", "id", "wid").ifBlank {
                listOf(name, date, start, end, row.first("kslbmc", "kslbdm"),
                    row.first("kscdmc", "ksdd")).joinToString("|")
            }
            val id = MessageDigest.getInstance("SHA-256")
                .digest("$semester|$identity".toByteArray(Charsets.UTF_8))
                .toDigestHex()
            val kind = row.first("kslbmc", "kslbdm", "kslxmc", "ksxsmc", "ksaplxmc", "ksaplx")
            val deferred = row.keys().asSequence().any { key ->
                val normalizedKey = key.lowercase().replace("_", "").replace("-", "")
                val value = row.optString(key).trim().lowercase()
                val deferredKey = normalizedKey in setOf("sfhk", "ishk", "hk", "deferred", "defer") ||
                    normalizedKey.contains("sfhk") || normalizedKey.contains("ishk") ||
                    normalizedKey.contains("defer") || normalizedKey.contains("缓考") || normalizedKey.contains("hk")
                deferredKey && value !in setOf("", "0", "false", "no", "否", "x", "✕", "×")
            } || kind.contains("缓考") || row.toString().contains("缓考")
            Exam(id, semester, name, if (deferred && !kind.contains("缓考")) "$kind·缓考" else kind, date,
                start.toString(), end.toString(), row.first("kscdmc", "ksdd", "location"),
                row.first("zwh", "seat"), row.toString())
        }.also { exams ->
            if (exams.map { it.id }.toSet().size != exams.size)
                throw IllegalArgumentException("考试记录标识重复，已保留本地数据")
        }
    }

    private fun JSONObject.first(vararg keys: String): String = keys.asSequence()
        .map { optString(it).trim() }.firstOrNull { it.isNotBlank() && it != "null" }.orEmpty()

    private fun parseTime(value: String): LocalTime? = Regex("(\\d{1,2})[:：](\\d{2})")
        .find(value)?.let { runCatching { LocalTime.of(it.groupValues[1].toInt(), it.groupValues[2].toInt()) }.getOrNull() }
}
