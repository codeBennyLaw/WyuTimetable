package cn.wyu.timetable.sync

import cn.wyu.timetable.data.StoredCourse

/** 合并课表时保留删除项、编辑项和手动课程。 */
object SyncMerger {
    data class MergePlan(
        val insert: List<StoredCourse>,
        val update: List<StoredCourse>,
        val deleteIds: List<Long>
    )

    fun merge(existing: List<StoredCourse>, incoming: List<StoredCourse>): MergePlan {
        // 不自动覆盖两种不同安排。
        val groups = incoming.groupBy { it.identityKey }
        require(groups.values.none { rows -> rows.map { listOf(it.name, it.date, it.contentHash) }.distinct().size > 1 }) {
            "课表包含无法区分的重复安排，已保留本地数据"
        }
        val pending = groups.mapValues { it.value.first() }.toMutableMap()
        val upgraded = existing.map { CourseKeys.upgradedIdentity(it) }
        require(upgraded.distinct().size == upgraded.size) { "旧课表身份存在歧义，已保留本地修改" }
        val consumed = mutableSetOf<String>()
        val insert = mutableListOf<StoredCourse>()
        val update = mutableListOf<StoredCourse>()
        val deleteIds = mutableListOf<Long>()
        existing.forEach { row ->
            var key = CourseKeys.upgradedIdentity(row)
            if (key !in groups && !row.identityKey.startsWith("v2:") && CourseKeys.portalVariant(row.raw).isEmpty()) {
                val matches = incoming.filter { CourseKeys.legacyAlias(it) == CourseKeys.legacyAlias(row) }
                    .map { it.identityKey }.distinct()
                require(matches.size <= 1) { "旧课程对应多条安排，已保留本地修改" }
                matches.singleOrNull()?.let { key = it }
            }
            require(key !in consumed) { "旧课表身份存在歧义，已保留本地修改" }
            consumed += key
            val fresh = pending.remove(key)
            when (row.userState) {
                // 只迁移来源标识，不覆盖用户字段。
                StoredCourse.STATE_DELETED, StoredCourse.STATE_EDITED -> {
                    if (key != row.identityKey) update += row.copy(identityKey = key)
                }
                else -> {
                    when {
                        fresh == null -> deleteIds += row.id
                        fresh.contentHash != row.contentHash || fresh.date != row.date || fresh.week != row.week ||
                            fresh.dayOfWeek != row.dayOfWeek ||
                            fresh.name != row.name || fresh.teacher != row.teacher || fresh.location != row.location ||
                            fresh.periodEnd != row.periodEnd || fresh.periods != row.periods ||
                            fresh.startTime != row.startTime || fresh.endTime != row.endTime ||
                            fresh.courseType != row.courseType ||
                            fresh.courseSequence != row.courseSequence || fresh.isRetake != row.isRetake ||
                            fresh.isAttendanceExempt != null && fresh.isAttendanceExempt != row.isAttendanceExempt ||
                            fresh.assessmentMethod != row.assessmentMethod || key != row.identityKey -> update += row.copy(
                            name = fresh.name,
                            week = fresh.week,
                            dayOfWeek = fresh.dayOfWeek,
                            courseType = fresh.courseType,
                            courseSequence = fresh.courseSequence,
                            isRetake = fresh.isRetake,
                            isAttendanceExempt = fresh.isAttendanceExempt ?: row.isAttendanceExempt,
                            assessmentMethod = fresh.assessmentMethod,
                            periodEnd = fresh.periodEnd,
                            periods = fresh.periods,
                            teacher = fresh.teacher,
                            location = fresh.location,
                            date = fresh.date,
                            startTime = fresh.startTime,
                            endTime = fresh.endTime,
                            raw = fresh.raw,
                            identityKey = key,
                            contentHash = fresh.contentHash,
                            updatedAt = System.currentTimeMillis()
                        )
                    }
                }
            }
        }
        insert += pending.values
        return MergePlan(insert, update, deleteIds)
    }
}
