package cn.wyu.timetable.data

import android.content.Context
import cn.wyu.timetable.conflict.ProjectedCourse
import cn.wyu.timetable.net.WeekMath
import org.json.JSONArray
import java.time.LocalDate
import java.time.temporal.ChronoUnit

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

/** 校验日期调换并保存配对，课程原始记录由课表仓库维护。 */
internal class DaySwapEditor(private val courses: TimetableRepository, private val store: DaySwapStore) {
    enum class Rejection { SAME_DATE, OUTSIDE_SEMESTER, ALREADY_PAIRED, NO_COURSES }

    fun partner(date: LocalDate): String? = store.load().partner(date.toString())

    @Synchronized
    fun cancel(date: LocalDate) {
        store.save(store.load().remove(date.toString()))
    }

    @Synchronized
    fun swap(semester: String, referenceWeek: Int, source: LocalDate, target: LocalDate): Rejection? {
        if (source == target) return Rejection.SAME_DATE
        val week = courses.datesByWeek(semester).entries.firstOrNull { target in it.value }?.key
            ?: WeekMath.parseDate(courses.dateForWeekDay(semester, referenceWeek, 1))?.let { monday ->
                val targetMonday = target.minusDays((target.dayOfWeek.value - 1).toLong())
                referenceWeek + ChronoUnit.WEEKS.between(monday, targetMonday).toInt()
            }
        if (week == null || week !in 1..WeekMath.MAX_WEEK) return Rejection.OUTSIDE_SEMESTER
        val sourceDate = source.toString()
        val targetDate = target.toString()
        val plan = store.load().remove(sourceDate)
        if (plan.partner(targetDate) != null) return Rejection.ALREADY_PAIRED
        if (!courses.hasDisplayedCourseOnDates(semester, setOf(sourceDate, targetDate))) return Rejection.NO_COURSES

        store.save(checkNotNull(plan.add(sourceDate, targetDate)))
        return null
    }
}
