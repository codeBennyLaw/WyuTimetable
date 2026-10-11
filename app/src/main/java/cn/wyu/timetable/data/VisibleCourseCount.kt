package cn.wyu.timetable.data

/** 统计用户保存的课程名称数量，不依赖门户 ID 和周次。 */
internal object VisibleCourseCount {
    private val whitespace = Regex("[\\s\\p{Z}]+")

    fun normalizedName(name: String): String = name.trim().splitToSequence(whitespace)
        .filter { it.isNotEmpty() }.joinToString(" ")

    fun count(courses: Iterable<StoredCourse>): Int = courses.asSequence()
        .filter { it.userState != StoredCourse.STATE_DELETED }
        .map { normalizedName(it.name) }
        .filter { it.isNotEmpty() }
        .distinct().count()
}
