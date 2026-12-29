package cn.wyu.timetable.conflict

import cn.wyu.timetable.data.StoredCourse
import cn.wyu.timetable.toDigestHex
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/** 可循环的教学时段，不依赖行号、日期、地点和时间修改。 */
data class ConflictGroup(val key: String, val candidates: List<String>)

data class ProjectedCourse(
    val course: StoredCourse,
    val groupKey: String = "",
    val candidateCount: Int = 0
)

/** 无 Android 依赖的学期冲突快照，不在读取时保存回退选择。 */
class SemesterConflictProjection(
    input: List<StoredCourse>,
    private val preferences: Map<String, String> = emptyMap(),
    stableVariant: (StoredCourse) -> String = { "" },
    includedWeeks: Set<Int>? = null
) {
    private val rows = input.filter { row ->
        row.userState != StoredCourse.STATE_DELETED &&
            (includedWeeks == null || row.week in includedWeeks || row.week == 0 && row.date.isBlank())
    }
    private val timelessRows = rows.filter { it.week == 0 && it.date.isBlank() }
    private val datedRowsByWeek = rows.filterNot { it.week == 0 && it.date.isBlank() }.groupBy { it.week }
    private val projectedWeeks = ConcurrentHashMap<Int, List<ProjectedCourse>>()
    private val allCourses by lazy { datedRowsByWeek.keys.ifEmpty { setOf(0) }.flatMap(::week).distinctBy { it.course } }
    private val candidateByRow = rows.associateWith { row -> candidateKey(row, stableVariant(row)) }
    private val groupByCandidate: Map<String, ConflictGroup>
    val groups: List<ConflictGroup>
    val hasConflicts: Boolean get() = groups.isNotEmpty()

    fun groupKey(row: StoredCourse): String = candidateByRow[row]?.let { groupByCandidate[it]?.key }.orEmpty()

    init {
        val parents = mutableMapOf<String, String>()
        fun root(key: String): String {
            var current = key
            while (parents.getValue(current) != current) current = parents.getValue(current)
            return current
        }
        // 只有无日期的周次 0 才是跨周课程；学期首个周日前移后可有具体日期的第 0 周课次。
        // 旧实现把同一天整个学期的课程两两比较，首屏会随周数平方增长。
        fun compare(day: List<StoredCourse>) {
            for (i in day.indices) for (j in i + 1 until day.size) {
                val a = day[i]
                val b = day[j]
                val ka = candidateByRow.getValue(a)
                val kb = candidateByRow.getValue(b)
                if (ka == kb || !overlap(a, b)) continue
                parents.putIfAbsent(ka, ka)
                parents.putIfAbsent(kb, kb)
                val ra = root(ka)
                val rb = root(kb)
                if (ra != rb) parents[maxOf(ra, rb)] = minOf(ra, rb)
            }
        }
        rows.groupBy { it.semester to it.dayOfWeek }.values.forEach { day ->
            val timeless = day.filter { it.week == 0 && it.date.isBlank() }
            val dated = day.filterNot { it.week == 0 && it.date.isBlank() }
            dated.groupBy { it.week }.values.forEach { week ->
                compare(week + timeless)
            }
            if (dated.isEmpty()) compare(timeless)
        }
        groups = parents.keys.groupBy(::root).values.map { members ->
            val candidates = members.sorted()
            ConflictGroup("conflict.v1.${digest(candidates.joinToString("|"))}", candidates)
        }.sortedBy { it.key }
        groupByCandidate = groups.flatMap { group -> group.candidates.map { it to group } }.toMap()
    }

    fun week(week: Int): List<ProjectedCourse> = projectedWeeks.getOrPut(week) {
        project(datedRowsByWeek[week].orEmpty() + timelessRows)
    }

    // 周次为 0 的课程不能屏蔽其他周的具体课程。
    fun all(): List<ProjectedCourse> = allCourses

/** 优先选择当前周实际存在的候选课程。 */
    fun nextSelection(groupKey: String, week: Int, current: StoredCourse): String? {
        val group = groups.firstOrNull { it.key == groupKey } ?: return null
        val present = rows.filter { (it.week == week || it.week == 0 && it.date.isBlank()) && sameOccurrence(current, it) }
            .map { candidateByRow.getValue(it) }.toSet()
        val candidates = group.candidates.filter { it in present }
        if (candidates.size < 2) return null
    // 使用保存的游标，保证 A-B-C 冲突链可以完整循环。
        val cursor = preferences[groupKey]?.takeIf { it in candidates } ?: candidateByRow[current]
        val index = candidates.indexOf(cursor)
        return candidates[(index + 1).mod(candidates.size)]
    }

    private fun project(available: List<StoredCourse>): List<ProjectedCourse> {
        val accepted = mutableListOf<StoredCourse>()
        val ranked = available.sortedWith(
            compareByDescending<StoredCourse> { row ->
                val candidate = candidateByRow.getValue(row)
                groupByCandidate[candidate]?.let { preferences[it.key] == candidate } == true
            }.thenBy { candidateByRow.getValue(it) }.thenBy { it.week }.thenBy { it.date }.thenBy { it.id }
        )
        ranked.forEach { row ->
            if (accepted.none { overlap(it, row) }) accepted += row
        }
        return accepted.sortedWith(compareBy<StoredCourse> { it.date }.thenBy { it.dayOfWeek }
            .thenBy { it.periodStart }.thenBy { it.startTime }.thenBy { it.id }).map { row ->
            val group = groupByCandidate[candidateByRow.getValue(row)]
            val present = if (group == null) emptySet() else available.asSequence()
                .filter { sameOccurrence(row, it) }
                .map { candidateByRow.getValue(it) }.filter { it in group.candidates }.toSet()
            ProjectedCourse(row, group?.key.orEmpty(), present.size)
        }
    }

    companion object {
/** 保持不同周次独立，并兼容地点、时间和 ID 变化。 */
        fun candidateKey(row: StoredCourse, stableVariant: String = ""): String {
            val identity = if (stableVariant.isNotBlank()) listOf("portal", stableVariant)
            else listOf("local", row.name.trim(), row.teacher.trim())
            return digest((listOf(row.semester, row.dayOfWeek.toString(),
                sections(row).sorted().joinToString(",")) + identity)
                .joinToString("") { "${it.length}:$it" })
        }

        fun sections(row: StoredCourse): Set<Int> = row.periods
            .ifEmpty { (row.periodStart..row.periodEnd).toSet() }.filter { it in 1..10 }.toSet()

        private fun sameOccurrence(a: StoredCourse, b: StoredCourse): Boolean {
            if (a.semester != b.semester || a.dayOfWeek != b.dayOfWeek) return false
            if (a.week == 0 && a.date.isBlank() || b.week == 0 && b.date.isBlank()) return true
            if (a.date.isNotBlank() && b.date.isNotBlank()) return a.date == b.date
            return a.week == b.week
        }

        fun overlap(a: StoredCourse, b: StoredCourse): Boolean {
            if (!sameOccurrence(a, b)) return false
            if (sections(a).any { it in sections(b) }) return true
            val aStart = minutes(a.startTime) ?: return false
            val aEnd = minutes(a.endTime) ?: return false
            val bStart = minutes(b.startTime) ?: return false
            val bEnd = minutes(b.endTime) ?: return false
            return aStart < aEnd && bStart < bEnd && aStart < bEnd && bStart < aEnd
        }

        private fun minutes(value: String): Int? {
            val parts = value.split(':')
            if (parts.size < 2) return null
            val hour = parts[0].toIntOrNull()?.takeIf { it in 0..23 } ?: return null
            val minute = parts[1].toIntOrNull()?.takeIf { it in 0..59 } ?: return null
            return hour * 60 + minute
        }

        private fun digest(value: String): String = MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray(Charsets.UTF_8)).toDigestHex()
    }
}
