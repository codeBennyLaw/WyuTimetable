package cn.wyu.timetable.data

import android.content.Context
import cn.wyu.timetable.conflict.ProjectedCourse
import org.json.JSONArray
import java.time.LocalDate

/** User-selected date pairs, independent of the portal's course rows. */
class DaySwapPlan(val pairs: List<Pair<String, String>> = emptyList()) {
    fun partner(date: String): String? = pairs.firstNotNullOfOrNull { (a, b) ->
        when (date) { a -> b; b -> a; else -> null }
    }

    fun remove(date: String): DaySwapPlan = DaySwapPlan(pairs.filterNot { date == it.first || date == it.second })

    fun project(course: StoredCourse): StoredCourse = partner(course.date)?.let { date ->
        course.copy(date = date, dayOfWeek = LocalDate.parse(date).dayOfWeek.value, isSwapped = true)
    } ?: course

    fun projectWeek(
        rows: List<ProjectedCourse>, week: Int, dates: Set<String>,
        originalDate: (StoredCourse) -> String
    ): List<ProjectedCourse> = rows.distinctBy { it.course.id }.mapNotNull { displayed ->
        val row = displayed.course
        if (row.week == 0 && row.date.isBlank()) return@mapNotNull displayed
        val source = row.date.ifBlank { originalDate(row) }
        val target = partner(source)
        if (target == null && row.week != week && row.week != 0) return@mapNotNull null
        val effective = target ?: source
        if (effective !in dates) return@mapNotNull null
        displayed.copy(course = row.copy(date = effective,
            dayOfWeek = LocalDate.parse(effective).dayOfWeek.value, isSwapped = target != null))
    }

    fun add(first: String, second: String): DaySwapPlan? {
        if (first == second || runCatching { LocalDate.parse(first); LocalDate.parse(second) }.isFailure ||
            partner(first) != null || partner(second) != null) return null
        return DaySwapPlan(pairs + (first to second))
    }
}

class DaySwapStore(context: Context, name: String = "day_swaps") {
    private val prefs = context.applicationContext.getSharedPreferences(name, Context.MODE_PRIVATE)

    fun load(): DaySwapPlan {
        val array = runCatching { JSONArray(prefs.getString("pairs", "[]")) }.getOrNull() ?: return DaySwapPlan()
        var plan = DaySwapPlan()
        for (i in 0 until array.length()) {
            val pair = array.optJSONArray(i) ?: continue
            plan = plan.add(pair.optString(0), pair.optString(1)) ?: plan
        }
        return plan
    }

    fun save(plan: DaySwapPlan) {
        val array = JSONArray()
        plan.pairs.forEach { (a, b) -> array.put(JSONArray().put(a).put(b)) }
        check(prefs.edit().putString("pairs", array.toString()).commit()) { "调课数据保存失败" }
    }
}
