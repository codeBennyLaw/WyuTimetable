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
    val conflictCount: Int = 0
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("dayOfWeek", dayOfWeek)
        put("periodStart", periodStart)
        put("periodEnd", periodEnd)
        put("name", name)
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
                value.optInt("dayOfWeek"), value.optInt("periodStart"),
                value.optInt("periodEnd"), value.optString("name"),
                value.optString("teacher"), value.optString("location"),
                value.optString("rawText"), intSet("periods"),
                value.optString("semester"), value.optInt("week"), value.optString("date"),
                value.optString("startTime"), value.optString("endTime"),
                value.optLong("sourceId"), value.optString("conflictGroup"), value.optInt("conflictCount")
            )
        }
    }
}
