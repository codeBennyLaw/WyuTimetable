package cn.wyu.timetable.data

import org.json.JSONObject

internal class ExamCourseHints(private val db: TimetableDb, private val courses: TimetableRepository) {
    data class Value(val hints: List<ExamRecordProjection.CourseHint>, val names: Map<String, Set<String>>)
    private data class Entry(val owner: String, val revision: Long, val value: Value)
    @Volatile private var cached: Entry? = null

    fun read(): Value {
        val owner = db.currentOwner()
        val revision = db.courseRevision.get()
        cached?.takeIf { it.owner == owner && it.revision == revision }?.let { return it.value }
        return db.withTransaction {
            val hints = courses.semesters().asSequence().flatMap { courses.allRows(it.code).asSequence() }
                .filter { it.userState != StoredCourse.STATE_DELETED }
                .map { course ->
                    val task = runCatching { JSONObject(course.raw).optString("kcrwdm").takeUnless { it == "null" }.orEmpty() }.getOrDefault("")
                    ExamRecordProjection.CourseHint(course.semester, course.name, task, course.isRetake)
                }.distinct().toList()
            val names = courses.displayedDatedCourses(includeConflicts = true)
                .groupBy({ it.semester }, { it.name }).mapValues { (_, values) -> values.toSet() }
            Value(hints, names).also {
                if (owner == db.currentOwner() && revision == db.courseRevision.get()) cached = Entry(owner, revision, it)
            }
        }
    }
}
