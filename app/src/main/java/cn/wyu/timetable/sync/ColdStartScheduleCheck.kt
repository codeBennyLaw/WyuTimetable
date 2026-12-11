package cn.wyu.timetable.sync

import cn.wyu.timetable.AppCore
import cn.wyu.timetable.data.StoredCourse
import cn.wyu.timetable.net.SemesterDiscovery
import cn.wyu.timetable.net.WeekMath
import java.time.LocalDate
import cn.wyu.timetable.toDigestHex
import java.security.MessageDigest
import cn.wyu.timetable.data.TimetableRepository
import cn.wyu.timetable.net.AcademicApiClient
import cn.wyu.timetable.net.PortalWeekCalendar

data class ScheduleChangeSnapshot(val semester: String, val label: String, val fingerprint: String, val lines: List<String>,
    val owner: String? = null, val captured: CapturedSchedule? = null) {
    val hasChanges: Boolean get() = lines.isNotEmpty()
    fun summary(): String = lines.take(12).joinToString("\n") + if (lines.size > 12) "\n另有 ${lines.size - 12} 项变化" else ""
}

data class CapturedSchedule(val baseline: List<StoredCourse>, val rows: List<StoredCourse>, val calendar: PortalWeekCalendar,
    val lastWeek: Int, val baselineMonday: String?)

/** 冷启动只读对照当前学期；不写入课表，也不改变“最近刷新”。 */
object ColdStartScheduleCheck {
    internal fun compare(today: LocalDate, owner: String, courses: TimetableRepository = AppCore.courses,
        client: AcademicApiClient = AcademicApiClient(AppCore.session.engineForOwner(owner)),
        requireOwner: () -> Unit = { AppCore.db.requireOwner(owner) }): ScheduleChangeSnapshot? {
        requireOwner()
        val semester = SemesterDiscovery.candidateCodes(today).first()
        val saved = courses.apiRows(semester)
        val bulk = client.fetchSemesterBulk(semester)
        if (saved.isEmpty() && bulk.isEmpty()) return null
        require(bulk.isNotEmpty() && bulk.all { it.weeks.isNotEmpty() }) { "课表为空或不完整" }
        val baselineMonday = courses.weekDates(semester, 1)[1]
        val calendar = requireNotNull(WeekMath.portalCalendar(client.fetchWeekDates(semester, 1,
            "https://jxgl.wyu.edu.cn/new/student/xsgrkb/week.page?xnxqdm=$semester&zc=1"))) { "学期日期不完整" }
        val ignored = saved.filter { it.userState != StoredCourse.STATE_UNTOUCHED }
            .map { CourseKeys.upgradedIdentity(it) }.toSet()
        val local = saved.filter { it.userState == StoredCourse.STATE_UNTOUCHED }
            .associate { CourseKeys.upgradedIdentity(it) to row(it.name, it.date, it.startTime, it.endTime, it.location, it.teacher) }
        val lessons = client.resolveSemesterLessons(semester, bulk, calendar)
        val rows = PortalCourseExpansion.expand(semester, lessons, calendar)
        SyncMerger.merge(saved, rows) // 在提示用户以前发现来源身份歧义。
        val remote = rows.associate { course ->
            course.identityKey to row(course.name, course.date, course.startTime, course.endTime, course.location, course.teacher)
        }.filterKeys { it !in ignored }
        val lines = describeChanges(local, remote)
        val fingerprint = MessageDigest.getInstance("SHA-256")
            .digest(remote.toSortedMap().entries.joinToString("\n") { "${it.key}\u0001${it.value}" }.toByteArray())
            .toDigestHex()
        requireOwner()
        return ScheduleChangeSnapshot(semester, SemesterDiscovery.synthesizeLabel(semester), fingerprint, lines, owner,
            CapturedSchedule(saved, rows, calendar, bulk.maxOf { it.weeks.max() }, baselineMonday))
    }

    /** 已校验并排除本地编辑的来源快照；新增、取消与字段变更独立归类。 */
    internal fun describeChanges(local: Map<String, String>, remote: Map<String, String>): List<String> = buildList {
        (remote.keys - local.keys).sorted().forEach { add("新增：${remote.getValue(it)}") }
        (local.keys - remote.keys).sorted().forEach { add("取消：${local.getValue(it)}") }
        (local.keys intersect remote.keys).sorted().forEach { key ->
            if (local.getValue(key) != remote.getValue(key)) add("变更：${local.getValue(key)} → ${remote.getValue(key)}")
        }
    }

    internal fun row(name: String, date: String, start: String, end: String, location: String, teacher: String): String =
        listOf(name, "$date $start-$end", teacher.takeIf { it.isNotBlank() }, location.takeIf { it.isNotBlank() })
            .filterNotNull().joinToString(" · ")

}
