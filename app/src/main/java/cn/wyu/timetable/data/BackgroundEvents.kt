package cn.wyu.timetable.data

import java.time.LocalDate
import java.time.ZoneId

/** 提醒和组件共享一次已提交的课程、考试、手动日程读取。 */
internal class BackgroundEvents(private val db: TimetableDb, private val courses: TimetableRepository,
    private val exams: ExamRepository, private val tasks: ManualAgendaRepository, private val swaps: DaySwapStore) {
    data class Snapshot(val owner: String, val courses: List<StoredCourse>, val exams: List<Exam>, val tasks: List<ManualAgenda>) {
        val timeline by lazy { (courses.mapNotNull(AgendaEvent::from) + exams.mapNotNull(AgendaEvent::from) +
            tasks.mapNotNull(AgendaEvent::from)).sortedBy(AgendaEvent::start) }
    }

    private data class Inputs(val owner: String, val courses: TimetableRepository.DatedCourseInputs,
                              val exams: List<Exam>, val tasks: List<ManualAgenda>)
    private data class Key(val owner: String, val courses: Long, val events: Long, val from: LocalDate,
                           val swaps: List<Pair<String, String>>)
    private data class Cached(val key: Key, val snapshot: Snapshot)
    private var cached: Cached? = null
    private val lock = Any()
    private val zone = ZoneId.of("Asia/Shanghai")

    fun read(from: LocalDate = LocalDate.now(zone)): Snapshot {
        if (db.readableDatabase.inTransaction()) {
            val plan = swaps.load()
            return project(collect(from, plan), from, plan)
        }
        return synchronized(lock) { readCommitted(from) }
    }

    private fun readCommitted(from: LocalDate): Snapshot {
        val plan = swaps.load()
        val key = Key(db.currentOwner(), db.courseRevision.get(), db.eventRevision.get(), from, plan.pairs)
        cached?.takeIf { it.key == key }?.let { return it.snapshot }
        val inputs = db.withTransaction { collect(from, plan) }
        val snapshot = project(inputs, from, plan)
        if (snapshot.owner == key.owner && db.courseRevision.get() == key.courses &&
            db.eventRevision.get() == key.events) cached = Cached(key, snapshot)
        return snapshot
    }

    private fun collect(from: LocalDate, plan: DaySwapPlan) = Inputs(db.currentOwner(),
        courses.readDatedCourseInputs(from, plan), exams.fromDate(from.toString()), tasks.fromDate(from.toString()))

    private fun project(inputs: Inputs, from: LocalDate, plan: DaySwapPlan) =
        Snapshot(inputs.owner, courses.projectDatedCourses(inputs.courses, plan, from), inputs.exams, inputs.tasks)
}
