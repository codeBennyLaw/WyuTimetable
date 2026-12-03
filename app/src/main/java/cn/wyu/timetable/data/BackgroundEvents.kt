package cn.wyu.timetable.data

/** 提醒和组件共享一次已提交的课程、考试、手动日程读取。 */
internal class BackgroundEvents(private val db: TimetableDb, private val courses: TimetableRepository,
    private val exams: ExamRepository, private val tasks: ManualAgendaRepository, private val swaps: DaySwapStore) {
    data class Snapshot(val owner: String, val courses: List<StoredCourse>, val exams: List<Exam>, val tasks: List<ManualAgenda>) {
        val timeline by lazy { (courses.mapNotNull(AgendaEvent::from) + exams.mapNotNull(AgendaEvent::from) +
            tasks.mapNotNull(AgendaEvent::from)).sortedBy(AgendaEvent::start) }
    }

    private data class Inputs(val owner: String, val courses: TimetableRepository.DatedCourseInputs,
                              val exams: List<Exam>, val tasks: List<ManualAgenda>)
    private data class Key(val owner: String, val courses: Long, val events: Long, val swaps: List<Pair<String, String>>)
    private data class Cached(val key: Key, val snapshot: Snapshot)
    private var cached: Cached? = null
    private val lock = Any()

    fun read(): Snapshot {
        if (db.readableDatabase.inTransaction()) return project(collect(), swaps.load())
        return synchronized(lock) { readCommitted() }
    }

    private fun readCommitted(): Snapshot {
        val plan = swaps.load()
        val key = Key(db.currentOwner(), db.courseRevision.get(), db.eventRevision.get(), plan.pairs)
        cached?.takeIf { it.key == key }?.let { return it.snapshot }
        val inputs = db.withTransaction { collect() }
        val snapshot = project(inputs, plan)
        if (snapshot.owner == key.owner && db.courseRevision.get() == key.courses &&
            db.eventRevision.get() == key.events) cached = Cached(key, snapshot)
        return snapshot
    }

    private fun collect() = Inputs(db.currentOwner(), courses.readDatedCourseInputs(), exams.all(), tasks.all())

    private fun project(inputs: Inputs, plan: DaySwapPlan) =
        Snapshot(inputs.owner, courses.projectDatedCourses(inputs.courses, plan), inputs.exams, inputs.tasks)
}
