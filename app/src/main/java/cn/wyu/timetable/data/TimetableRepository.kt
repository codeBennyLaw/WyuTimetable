package cn.wyu.timetable.data

import android.content.ContentValues
import android.database.Cursor
import cn.wyu.timetable.net.WeekMath
import cn.wyu.timetable.net.TimetableParser
import cn.wyu.timetable.conflict.SemesterConflictProjection
import cn.wyu.timetable.sync.CourseKeys
import java.time.LocalDate

data class SemesterInfo(
    val code: String,
    val label: String,
    val hasData: Boolean,
    val courseCount: Int,
    val lastSyncAt: Long
)

/** 一次读取课表页当前周及左右两周的日期。 */
data class WeekDateWindow(
    val previous: Map<Int, String>,
    val current: Map<Int, String>,
    val next: Map<Int, String>
)

/** 统一管理课表读写。 */
class TimetableRepository(private val db: TimetableDb, private val daySwaps: DaySwapStore) {

    fun weekCourses(semester: String, week: Int): List<StoredCourse> =
        db.readableDatabase.query(
            "courses", null,
            "semester = ? AND (week = ? OR week = 0) AND user_state != ?",
            arrayOf(semester, week.toString(), StoredCourse.STATE_DELETED),
            null, null, "day_of_week, period_start"
        ).use { it.readList() }

    private val conflictPrefs = PrefsRepository(db)

/** 完整学期快照，冲突判断不依赖当前周。 */
    fun semesterConflictProjection(semester: String): SemesterConflictProjection =
        projectionFor(semesterCourses(semester))

    fun displayedWeekCourses(semester: String, week: Int): List<StoredCourse> =
        semesterConflictProjection(semester).week(week).map { it.course }

    /** 一周桌面组件使用与日程相同的前端调课投影。 */
    fun displayedWeekCoursesWithSwaps(semester: String, week: Int): List<StoredCourse> {
        val dates = weekDates(semester, week).values.toSet()
        if (dates.isEmpty()) return displayedWeekCourses(semester, week)
        return displayedDatedCourses()
            .filter { it.semester == semester && it.date in dates }
    }

/** 提醒和组件使用相同的已保存课程；日程可选择保留全部冲突候选。 */
    fun displayedDatedCourses(
        fromDate: LocalDate? = null,
        applySwaps: Boolean = true,
        includeConflicts: Boolean = false
    ): List<StoredCourse> {
        val dateCache = mutableMapOf<Triple<String, Int, Int>, String>()
        val swaps = if (applySwaps) daySwaps.load() else DaySwapPlan()
        return db.readableDatabase.query(
            "courses", null, "user_state != ?", arrayOf(StoredCourse.STATE_DELETED),
            null, null, "semester, date, start_time"
        ).use { it.readList() }.groupBy { it.semester }.values.flatMap { source ->
            if (includeConflicts) source else projectionFor(source).all().map { it.course }
        }.map { completeManualSchedule(it, dateCache) }
            .map(swaps::project)
            .filter { it.date.isNotBlank() && it.startTime.isNotBlank() &&
            (fromDate == null || it.date >= fromDate.toString()) }
            .sortedWith(compareBy<StoredCourse> { it.date }.thenBy { it.startTime })
    }

    fun hasDisplayedCourseOnDates(semester: String, dates: Set<String>): Boolean =
        semesterConflictProjection(semester).all().any { displayed ->
            val course = displayed.course
            val date = course.date.ifBlank { dateForWeekDay(semester, course.week, course.dayOfWeek) }
            date in dates
        }

    /** 老版本手动课程未记录时间和日期，读取时补齐供组件和通知使用。 */
    private fun completeManualSchedule(
        course: StoredCourse, dateCache: MutableMap<Triple<String, Int, Int>, String>
    ): StoredCourse {
        if (course.origin != StoredCourse.ORIGIN_MANUAL) return course
        return course.copy(
            date = course.date.ifBlank {
                dateCache.getOrPut(Triple(course.semester, course.week, course.dayOfWeek)) {
                    dateForWeekDay(course.semester, course.week, course.dayOfWeek)
                }
            },
            startTime = course.startTime.ifBlank { sectionClock(TimetableParser.sectionStartMinutes.getOrNull(course.periodStart - 1)) },
            endTime = TimetableParser.correctedManualEndTime(course.periodEnd, course.endTime)
        )
    }

    private fun sectionClock(minutes: Int?): String = minutes?.let {
        "%02d:%02d".format(it / 60, it % 60)
    }.orEmpty()

    /** 优先用周日期；缺一周时用同学期已知日期推算，不从用户上次浏览周猜测。 */
    fun dateForWeekDay(semester: String, week: Int, day: Int): String {
        if (week !in 1..WeekMath.MAX_WEEK || day !in 1..7) return ""
        weekDates(semester, week)[day]?.takeIf { WeekMath.parseDate(it) != null }?.let { return it }
        val datedWeek = datesByWeek(semester).entries.firstOrNull { it.value.isNotEmpty() }
        val anchorWeek = datedWeek?.key
        val anchorDate = datedWeek?.value?.firstOrNull { it.dayOfWeek.value == 1 }
            ?: datedWeek?.value?.firstOrNull()
        val fallback = if (anchorWeek != null && anchorDate != null) anchorWeek to anchorDate
            else semesterCourses(semester).firstNotNullOfOrNull { row ->
                WeekMath.parseDate(row.date)?.takeIf { row.week in 1..WeekMath.MAX_WEEK }
                    ?.let { row.week to it }
            }
        val (knownWeek, knownDate) = fallback ?: return ""
        return WeekMath.dateFromAnchor(week, day, knownWeek, knownDate)?.toString().orEmpty()
    }

    // ----- 课程读写 -----

    private fun semesterCourses(semester: String): List<StoredCourse> =
        db.readableDatabase.query(
            "courses", null, "semester = ? AND user_state != ?",
            arrayOf(semester, StoredCourse.STATE_DELETED), null, null, null
        ).use { it.readList() }

    fun allRows(semester: String): List<StoredCourse> = queryRows(
        "semester = ?", arrayOf(semester)
    )

    fun apiRows(semester: String): List<StoredCourse> = queryRows(
        "semester = ? AND origin = ?",
        arrayOf(semester, StoredCourse.ORIGIN_API)
    )

    private fun queryRows(selection: String, args: Array<String>): List<StoredCourse> =
        db.readableDatabase.query("courses", null, selection, args, null, null, null)
            .use { it.readList() }

    fun find(id: Long): StoredCourse? =
        db.readableDatabase.query("courses", null, "id = ?", arrayOf(id.toString()), null, null, null)
            .use { it.readList().firstOrNull() }

    fun insert(course: StoredCourse): Long {
        val now = System.currentTimeMillis()
        return db.writableDatabase.insertOrThrow("courses", null, course.toValues(now, now))
    }

    fun update(course: StoredCourse) {
        val now = System.currentTimeMillis()
        db.writableDatabase.update(
            "courses", course.toValues(course.createdAt, now),
            "id = ?", arrayOf(course.id.toString())
        )
    }

    fun deleteById(id: Long) = db.writableDatabase.delete("courses", "id = ?", arrayOf(id.toString()))

    fun deleteSemesterCourses(semester: String) {
        db.writableDatabase.delete("courses", "semester = ?", arrayOf(semester))
    }

/** 删除服务端取消课程，手动课程不受影响。 */
    fun deleteApiRows(semester: String, keepIds: Set<Long>) {
        val dbw = db.writableDatabase
        dbw.query(
            "courses", arrayOf("id"), "semester = ? AND origin = ?",
            arrayOf(semester, StoredCourse.ORIGIN_API), null, null, null
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val id = cursor.getLong(0)
                if (id !in keepIds) dbw.delete("courses", "id = ?", arrayOf(id.toString()))
            }
        }
    }

    fun countVisible(semester: String): Int = VisibleCourseCount.count(semesterCourses(semester))

/** 获取指定日期后有明确时间的课程，用于提醒和组件。 */
    fun datedCoursesFrom(fromDate: LocalDate): List<StoredCourse> =
        db.readableDatabase.query(
            "courses", null,
            "user_state != ? AND date != '' AND date >= ? AND start_time != ''",
            arrayOf(StoredCourse.STATE_DELETED, fromDate.toString()),
            null, null, "date, start_time"
        ).use { it.readList() }

    fun allDatedCourses(): List<StoredCourse> =
        db.readableDatabase.query(
            "courses", null, "user_state != ? AND date != '' AND start_time != ''",
            arrayOf(StoredCourse.STATE_DELETED), null, null, "date, start_time"
        ).use { it.readList() }

    // ----- 周日期 -----

    fun saveWeekDates(semester: String, week: Int, dates: List<Pair<Int, String>>) {
        db.withTransaction { w ->
            w.delete("week_dates", "semester = ? AND week = ?", arrayOf(semester, week.toString()))
            dates.forEach { (day, date) ->
                w.insert("week_dates", null, ContentValues().apply {
                    put("semester", semester); put("week", week)
                    put("day", day); put("date", date)
                })
            }
        }
    }

    fun weekDates(semester: String, week: Int): Map<Int, String> =
        db.readableDatabase.query("week_dates", arrayOf("day", "date"), "semester = ? AND week = ?",
            arrayOf(semester, week.toString()), null, null, "day").use { cursor ->
                buildMap { while (cursor.moveToNext()) put(cursor.getInt(0), cursor.getString(1)) }
            }

    fun weekDateWindow(semester: String, week: Int): WeekDateWindow = WeekDateWindow(
        previous = weekDates(semester, week - 1),
        current = weekDates(semester, week),
        next = weekDates(semester, week + 1)
    )

    fun datesByWeek(semester: String): Map<Int, List<LocalDate>> =
        db.readableDatabase.query("week_dates", arrayOf("week", "date"), "semester = ?", arrayOf(semester), null, null, "week, day")
            .use { cursor ->
                buildMap {
                    while (cursor.moveToNext()) {
                        val week = cursor.getInt(0)
                        WeekMath.parseDate(cursor.getString(1))
                            ?.let { getOrPut(week) { mutableListOf() }.add(it) }
                    }
                }
            }

    // ----- 学期 -----

    /** 首屏只读取当前学期名称，避免为了一个标签统计所有学期课程。 */
    fun semesterLabel(semester: String): String? =
        db.readableDatabase.query("semesters", arrayOf("label"), "code = ?",
            arrayOf(semester), null, null, null, "1").use {
            if (it.moveToFirst()) it.getString(0) else null
        }

    /** 实时统计学期课程数量，包含编辑和手动课程。 */
    fun semesters(): List<SemesterInfo> =
        db.readableDatabase.rawQuery(
            "SELECT code, label, has_data, last_sync_at FROM semesters ORDER BY code DESC",
            null
        ).use { cursor ->
            val out = mutableListOf<SemesterInfo>()
            while (cursor.moveToNext()) out += SemesterInfo(
                code = cursor.getString(cursor.getColumnIndexOrThrow("code")),
                label = cursor.getString(cursor.getColumnIndexOrThrow("label")),
                hasData = cursor.getInt(cursor.getColumnIndexOrThrow("has_data")) == 1,
                courseCount = countVisible(cursor.getString(cursor.getColumnIndexOrThrow("code"))),
                lastSyncAt = cursor.getLong(cursor.getColumnIndexOrThrow("last_sync_at"))
            )
            out
        }

    /** 返回门户确认有课表或本地仍有课程的学期。 */
    fun semestersWithData(): List<SemesterInfo> = semesters().filter { it.hasData || it.courseCount > 0 }

/** 删除门户不再返回课表的学期。 */
    fun deleteSemesters(codes: Collection<String>) {
        if (codes.isEmpty()) return
        val dbw = db.writableDatabase
        codes.forEach { dbw.delete("semesters", "code = ?", arrayOf(it)) }
    }

    fun upsertSemester(info: SemesterInfo) {
        db.writableDatabase.insertWithOnConflict("semesters", null, ContentValues().apply {
            put("code", info.code); put("label", info.label)
            put("has_data", if (info.hasData) 1 else 0)
            put("last_sync_at", info.lastSyncAt)
        }, android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE)
    }
}