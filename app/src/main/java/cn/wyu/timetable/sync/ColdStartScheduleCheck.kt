package cn.wyu.timetable.sync

import cn.wyu.timetable.AppCore
import cn.wyu.timetable.data.StoredCourse
import cn.wyu.timetable.net.SemesterDiscovery
import cn.wyu.timetable.net.WeekMath
import java.time.LocalDate
import java.time.ZoneId
import java.security.MessageDigest

data class ScheduleChangeSnapshot(val semester: String, val label: String, val fingerprint: String, val lines: List<String>) {
    val hasChanges: Boolean get() = lines.isNotEmpty()
    fun summary(): String = lines.take(12).joinToString("\n") + if (lines.size > 12) "\n另有 ${lines.size - 12} 项变化" else ""
}

/** 冷启动只读对照当前学期；不写入课表，也不改变“最近刷新”。 */
object ColdStartScheduleCheck {
    fun compare(): ScheduleChangeSnapshot? {
        val account = AppCore.account.get() ?: return null
        if (!account.hasPassword || AppCore.syncEngine.isRunning || !AppCore.session.ensureSession(silent = true)) return null
        val today = LocalDate.now(ZoneId.of("Asia/Shanghai"))
        val semester = SemesterDiscovery.candidateCodes(today).first()
        val saved = AppCore.courses.apiRows(semester)
        if (saved.isEmpty()) return null
        val client = AppCore.apiClient()
        val bulk = client.fetchSemesterBulk(semester)
        if (bulk.isEmpty() || bulk.any { it.weeks.isEmpty() }) return null
        val anchor = WeekMath.portalMonday(client.fetchWeekDates(semester, 1,
            "https://jxgl.wyu.edu.cn/new/student/xsgrkb/week.page?xnxqdm=$semester&zc=1")) ?: return null
        val ignored = saved.filter { it.userState != StoredCourse.STATE_UNTOUCHED }
            .map { CourseKeys.upgradedIdentity(it) }.toSet()
        val local = saved.filter { it.userState == StoredCourse.STATE_UNTOUCHED }
            .associate { CourseKeys.upgradedIdentity(it) to row(it.name, it.date, it.startTime, it.endTime, it.location) }
        val remote = bulk.flatMap { course -> course.weeks.map { week ->
            val key = CourseKeys.sourceIdentity(semester, week, course.dayOfWeek, course.periodStart, course.name, course.raw)
            key to row(course.name, anchor.plusDays(((week - 1) * 7 + course.dayOfWeek - 1).toLong()).toString(),
                course.startTime, course.endTime, course.location)
        } }.filter { it.first !in ignored }.toMap()
        val lines = buildList {
            (remote.keys - local.keys).sorted().forEach { add("新增：${remote.getValue(it)}") }
            (local.keys - remote.keys).sorted().forEach { add("取消：${local.getValue(it)}") }
            (local.keys intersect remote.keys).sorted().forEach { key ->
                if (local.getValue(key) != remote.getValue(key)) add("变更：${local.getValue(key)} → ${remote.getValue(key)}")
            }
        }
        val fingerprint = MessageDigest.getInstance("SHA-256")
            .digest(remote.toSortedMap().entries.joinToString("\n") { "${it.key}\u0001${it.value}" }.toByteArray())
            .joinToString("") { "%02x".format(it) }
        return ScheduleChangeSnapshot(semester, SemesterDiscovery.synthesizeLabel(semester), fingerprint, lines)
    }

    private fun row(name: String, date: String, start: String, end: String, location: String): String =
        listOf(name, "$date $start-$end", location.takeIf { it.isNotBlank() }).filterNotNull().joinToString(" · ")

    fun hasChanges(): Boolean {
        val account = AppCore.account.get() ?: return false
        if (!account.hasPassword || AppCore.syncEngine.isRunning) return false
        val semester = SemesterDiscovery.candidateCodes(LocalDate.now(ZoneId.of("Asia/Shanghai"))).first()
        val saved = AppCore.courses.apiRows(semester)
        if (saved.isEmpty() || !AppCore.session.ensureSession(silent = true)) return false
        val client = AppCore.apiClient()
        val bulk = client.fetchSemesterBulk(semester)
        if (bulk.isEmpty() || bulk.any { it.weeks.isEmpty() }) return false
        val anchor = WeekMath.portalMonday(client.fetchWeekDates(semester, 1,
            "https://jxgl.wyu.edu.cn/new/student/xsgrkb/week.page?xnxqdm=$semester&zc=1"))
            ?: return false
        val ignored = saved.filter { it.userState != StoredCourse.STATE_UNTOUCHED }
            .map { CourseKeys.upgradedIdentity(it) }.toSet()
        val local = saved.asSequence().filter { it.userState == StoredCourse.STATE_UNTOUCHED }
            .associate { CourseKeys.upgradedIdentity(it) to listOf(it.name, it.teacher, it.location,
                it.date, it.startTime, it.endTime, it.periodEnd.toString(), it.periodsCsv()) }
        val remote = bulk.asSequence().flatMap { course ->
            course.weeks.asSequence().map { week ->
                val key = CourseKeys.sourceIdentity(semester, week, course.dayOfWeek,
                    course.periodStart, course.name, course.raw)
                key to listOf(course.name, course.teacher, course.location,
                    anchor.plusDays(((week - 1) * 7 + course.dayOfWeek - 1).toLong()).toString(),
                    course.startTime, course.endTime, course.periodEnd.toString(),
                    course.periods.sorted().joinToString(","))
            }
        }.filter { it.first !in ignored }.toMap()
        return local != remote
    }
}
