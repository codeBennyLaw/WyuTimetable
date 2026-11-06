package cn.wyu.timetable.sync

import cn.wyu.timetable.net.BulkCourse
import org.json.JSONObject

/** 整学期接口可能将不同周的教师、场地合并；只补查这些记录涉及的周。 */
object SemesterLessonResolver {
    fun resolve(bulk: List<BulkCourse>, fetchWeek: (Int) -> List<BulkCourse>): List<BulkCourse> {
        val targets = sortedMapOf<Int, MutableSet<String>>()
        bulk.filter(::needsWeeklyDetails).forEach { course ->
            val variant = CourseKeys.portalVariant(course.raw)
            require(variant.isNotEmpty()) { "课表缺少教学班标识，已保留本地数据" }
            course.weeks.forEach { targets.getOrPut(it) { mutableSetOf() } += variant }
        }
        if (targets.isEmpty()) return bulk

        // 全部补查成功后再返回，网络或结构错误不能将一部分旧课表覆盖掉。
        val resolved = targets.flatMap { (week, variants) ->
            val rows = fetchWeek(week)
            require(rows.all { it.weeks == setOf(week) && CourseKeys.portalVariant(it.raw).isNotEmpty() }) {
                "分周课表与请求不一致，已保留本地数据"
            }
            rows.filter { CourseKeys.portalVariant(it.raw) in variants }
        }
        val remaining = bulk.flatMap { course ->
            val variant = CourseKeys.portalVariant(course.raw)
            if (course.weeks.none { variant in targets[it].orEmpty() }) listOf(course)
            else course.weeks.filterNot { variant in targets[it].orEmpty() }.map { week ->
                // 拆周前取出课序号，不能让缩短后的周集合改变序号的对应关系。
                course.copy(weeks = setOf(week), courseSequence = course.sequenceForWeek(week))
            }
        }
        // 按教学班和源周整体替换，也涵盖该周调节次、调星期或取消的情况。
        return remaining + resolved
    }

    private fun needsWeeklyDetails(course: BulkCourse): Boolean {
        if (course.weeks.size < 2) return false
        fun multiple(value: String) = value.split(Regex("[,，、;；/]")).filter { it.isNotBlank() }.distinct().size > 1
        if (multiple(course.teacher) || multiple(course.location)) return true
        val row = runCatching { JSONObject(course.raw) }.getOrNull() ?: return false
        return multiple(row.optString("jxcdmc", "")) ||
            row.optString("jxcdmc2", "").split(',').map { it.replace(Regex("-\\d+$"), "") }
                .filter { it.isNotBlank() }.distinct().size > 1
    }
}
