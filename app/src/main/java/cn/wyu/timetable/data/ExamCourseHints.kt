package cn.wyu.timetable.data

internal class ExamCourseHints(private val db: TimetableDb, private val courses: TimetableRepository) {
    data class Value(val hints: List<ExamRecordProjection.CourseHint>, val names: Map<String, Set<String>>)
    private data class Entry(val owner: String, val revision: Long, val value: Value)
    @Volatile private var cached: Entry? = null

    fun read(): Value {
        if (db.readableDatabase.inTransaction()) return collect()
        val owner = db.currentOwner()
        val revision = db.courseRevision.get()
        cached?.takeIf { it.owner == owner && it.revision == revision }?.let { return it.value }
        val result = db.withTransaction { collect() }
        if (owner == db.currentOwner() && revision == db.courseRevision.get()) cached = Entry(owner, revision, result)
        return result
    }

    private fun collect() = Value(courses.courseHintsForExams(), courses.datedCourseNames(includeLegacyManual = true))
}
