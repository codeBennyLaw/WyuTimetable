package cn.wyu.timetable.data

/** 提醒和组件共享一次已提交的课程、考试、手动日程读取。 */
internal class BackgroundEvents(private val db: TimetableDb, private val courses: TimetableRepository,
    private val exams: ExamRepository, private val tasks: ManualAgendaRepository, private val swaps: DaySwapStore) {
    data class Snapshot(val owner: String, val courses: List<StoredCourse>, val exams: List<Exam>, val tasks: List<ManualAgenda>) {
        val timeline by lazy { (courses.mapNotNull(AgendaEvent::from) + exams.mapNotNull(AgendaEvent::from) +
            tasks.mapNotNull(AgendaEvent::from)).sortedBy(AgendaEvent::start) }
    }

    private data class Key(val owner: String, val courses: Long, val events: Long, val swaps: List<Pair<String, String>>)
    private data class Cached(val key: Key, val snapshot: Snapshot)
    private var cached: Cached? = null
    private val lock = Any()

    fun read(): Snapshot {
        if (db.readableDatabase.inTransaction()) return collect(swaps.load())
        return synchronized(lock) { readCommitted() }
    }

    private fun readCommitted(): Snapshot {
        val plan = swaps.load()
        val key = Key(db.currentOwner(), db.courseRevision.get(), db.eventRevision.get(), plan.pairs)
        cached?.takeIf { it.key == key }?.let { return it.snapshot }
        return db.withTransaction {
            val snapshot = collect(plan)
            if (snapshot.owner == key.owner && db.courseRevision.get() == key.courses &&
                db.eventRevision.get() == key.events) cached = Cached(key, snapshot)
            snapshot
        }
    }

    private fun collect(plan: DaySwapPlan) = Snapshot(db.currentOwner(),
        courses.displayedDatedCourses(swapPlan = plan), exams.all(), tasks.all())
}
