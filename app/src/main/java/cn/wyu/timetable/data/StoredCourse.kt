package cn.wyu.timetable.data

import cn.wyu.timetable.Course

/** 保存的课表行，包含同步覆盖所需来源信息。 */
data class StoredCourse(
    val id: Long = 0,
    val semester: String,
    val week: Int,
    val dayOfWeek: Int,
    val periodStart: Int,
    val periodEnd: Int,
    val periods: Set<Int>,
    val name: String,
    val teacher: String = "",
    val location: String = "",
    val date: String = "",
    val startTime: String = "",
    val endTime: String = "",
    val raw: String = "",
    val origin: String = ORIGIN_API,
    val userState: String = STATE_UNTOUCHED,
    val identityKey: String = "",
    val contentHash: String = "",
    val createdAt: Long = 0,
    val updatedAt: Long = 0,
    val courseType: String = "",
    val courseSequence: String = "",
    val isRetake: Boolean = false,
    val assessmentMethod: String = "",
    val isSwapped: Boolean = false,
    val isAttendanceExempt: Boolean? = null,
    // 仅供前端排序的课表选择快照，不写入课程表。
    val conflictGroup: String = "",
    val preferredInConflict: Boolean = false
) {
    companion object {
        const val ORIGIN_API = "api"
        const val ORIGIN_MANUAL = "manual"
        const val STATE_UNTOUCHED = "untouched"
        const val STATE_EDITED = "edited"
        const val STATE_DELETED = "deleted"
    }

    fun periodsCsv(): String = periods.sorted().joinToString(",")

    fun toCourse(): Course = Course(
        dayOfWeek = dayOfWeek,
        periodStart = periodStart,
        periodEnd = periodEnd,
        name = name,
        courseType = courseType,
        courseSequence = courseSequence,
        isRetake = isRetake,
        assessmentMethod = assessmentMethod,
        teacher = teacher,
        location = location,
        rawText = raw,
        periods = periods,
        semester = semester,
        week = week,
        date = date,
        startTime = startTime,
        endTime = endTime,
        sourceId = id
    )
}
