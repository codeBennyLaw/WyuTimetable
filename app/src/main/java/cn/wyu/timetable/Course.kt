package cn.wyu.timetable

import org.json.JSONArray
import org.json.JSONObject

data class Course(
    val dayOfWeek: Int,
    val periodStart: Int,
    val periodEnd: Int,
    val name: String,
    val teacher: String = "",
    val location: String = "",
    val rawText: String = "",
    val periods: Set<Int> = emptySet(),
    val semester: String = "",
    val week: Int = 0,
    val date: String = "",
    val startTime: String = "",
    val endTime: String = "",
    val sourceId: Long = 0,
    val conflictGroup: String = "",
    val conflictCount: Int = 0,
    val courseType: String = "",
    val courseSequence: String = "",
    val isRetake: Boolean = false,
    val assessmentMethod: String = ""
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("dayOfWeek", dayOfWeek)
        put("periodStart", periodStart)
        put("periodEnd", periodEnd)
        put("name", name)
        put("courseType", courseType)
        put("courseSequence", courseSequence)
        put("isRetake", isRetake)
        put("assessmentMethod", assessmentMethod)
        put("teacher", teacher)
        put("location", location)
        put("rawText", rawText)
        put("periods", JSONArray(periods.sorted()))
        put("semester", semester)
        put("week", week)
        put("date", date)
        put("startTime", startTime)
        put("endTime", endTime)
        put("sourceId", sourceId)
        put("conflictGroup", conflictGroup)
        put("conflictCount", conflictCount)
    }

    companion object {
        fun fromJson(value: JSONObject): Course {
            fun intSet(key: String): Set<Int> = value.optJSONArray(key)?.let { array ->
                (0 until array.length()).map { array.optInt(it) }.filter { it > 0 }.toSet()
            } ?: emptySet()
            return Course(
                dayOfWeek = value.optInt("dayOfWeek"),
                periodStart = value.optInt("periodStart"),
                periodEnd = value.optInt("periodEnd"),
                name = value.optString("name"),
                teacher = value.optString("teacher"),
                location = value.optString("location"),
                rawText = value.optString("rawText"),
                periods = intSet("periods"),
                semester = value.optString("semester"),
                week = value.optInt("week"),
                date = value.optString("date"),
                startTime = value.optString("startTime"),
                endTime = value.optString("endTime"),
                sourceId = value.optLong("sourceId"),
                conflictGroup = value.optString("conflictGroup"),
                conflictCount = value.optInt("conflictCount"),
                courseType = value.optString("courseType"),
                courseSequence = value.optString("courseSequence"),
                isRetake = value.optBoolean("isRetake"),
                assessmentMethod = value.optString("assessmentMethod")
            )
        }
    }
}
