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

    private val owned = "owner = ${TimetableDb.CURRENT_OWNER}"
    private val visible = "(origin = 'manual' OR $owned)"

    fun weekCourses(semester: String, week: Int): List<StoredCourse> =
        db.readableDatabase.query(
            "courses", null,
            "$visible AND semester = ? AND (week = ? OR (week = 0 AND date = '')) AND user_state != ?",
            arrayOf(semester, week.toString(), StoredCourse.STATE_DELETED),
            null, null, "day_of_week, period_start"
        ).use { it.readList() }

    private val conflictPrefs = PrefsRepository(db)

    private class WeekProjectionCache(val owner: String, val revision: Long) {
        val projections = java.util.concurrent.ConcurrentHashMap<String, SemesterConflictProjection>()
    }
    @Volatile private var weekProjectionCache: WeekProjectionCache? = null

/** 完整学期快照，冲突判断不依赖当前周。 */
    fun semesterConflictProjection(semester: String): SemesterConflictProjection =
        projectionFor(semesterCourses(semester))

    fun displayedWeekCourses(semester: String, week: Int): List<StoredCourse> =
        semesterConflictProjection(semester).week(week).map { it.course }

    internal fun weekCourseProjection(semester: String, weeks: Set<Int> = emptySet()): WeekCourseProjection {
        val swaps = daySwaps.load()
        val projection = if (swaps.pairs.isEmpty() && weeks.isNotEmpty()) {
            projectionFor(weekCoursesForProjection(semester, weeks), includedWeeks = weeks)
        } else {
            cachedWeekProjection(semester)
        }
        return WeekCourseProjection(projection, swaps) { week, day ->
            dateForWeekDay(semester, week, day)
        }
    }

    private fun cachedWeekProjection(semester: String): SemesterConflictProjection {
        // 事务内可读自己的修改；未提交的结果不能提供给其他线程。
        if (db.readableDatabase.inTransaction()) return semesterConflictProjection(semester)
        val owner = db.currentOwner()
        val revision = db.courseRevision.get()
        val cache = weekProjectionCache?.takeIf { it.owner == owner && it.revision == revision }
            ?: WeekProjectionCache(owner, revision).also { weekProjectionCache = it }
        return cache.projections.getOrPut(semester) { semesterConflictProjection(semester) }
    }

    /** 一周桌面组件使用与日程相同的前端调课投影。 */
    fun displayedWeekCoursesWithSwaps(semester: String, week: Int): List<StoredCourse> {
        val projection = weekCourseProjection(semester)
        val knownDates by lazy(LazyThreadSafetyMode.NONE) { weekDates(semester, week) }
        return projection.week(week, keepScheduledIfUndated = true, dates = {
            (1..7).mapNotNull { day ->
                knownDates[day]?.takeIf { WeekMath.parseDate(it) != null }
                    ?: projection.dateFor(week, day).takeIf { it.isNotBlank() }
            }.toSet()
        }) { day ->
            knownDates[day].orEmpty().ifBlank {
                projection.dateFor(week, day)
            }
        }.map { it.course }
    }

/** 提醒和组件使用相同的已保存课程；日程可选择保留全部冲突候选。 */
    fun displayedDatedCourses(
        fromDate: LocalDate? = null,
        applySwaps: Boolean = true,
        includeConflicts: Boolean = false,
        swapPlan: DaySwapPlan? = null
    ): List<StoredCourse> {
        val swaps = swapPlan ?: if (applySwaps) daySwaps.load() else DaySwapPlan()
        return projectDatedCourses(readDatedCourseInputs(), swaps, fromDate, includeConflicts)
    }

    internal class DatedCourseInputs(val rows: List<StoredCourse>, val manualSchedules: Map<Long, StoredCourse>,
                                     val conflictSelections: Map<String, String>)

    internal fun readDatedCourseInputs(fromDate: LocalDate? = null, swaps: DaySwapPlan = DaySwapPlan()): DatedCourseInputs {
        val active = "$visible AND user_state != ?"
        val args = mutableListOf(StoredCourse.STATE_DELETED)
        val scope = if (fromDate == null) active else {
            val threshold = fromDate.toString()
            val swappedIn = swaps.pairs.mapNotNull { (a, b) ->
                when {
                    a < threshold && b >= threshold -> a
                    b < threshold && a >= threshold -> b
                    else -> null
                }
            }
            args += listOf(StoredCourse.STATE_DELETED, threshold)
            args += swappedIn
            val swapped = if (swappedIn.isEmpty()) "" else " OR date IN (${swappedIn.joinToString(",") { "?" }})"
            // 冲突首选项跨周生效，有候选课的学期保留完整冲突关系。
            "$active AND semester IN (SELECT semester FROM courses WHERE $active AND " +
                "(date >= ? OR (origin = 'manual' AND trim(date) = '')$swapped))"
        }
        val rows = db.readableDatabase.query(
            "courses", null, scope, args.toTypedArray(), null, null, "semester, date, start_time"
        ).use { it.readList() }
        val dates = mutableMapOf<Triple<String, Int, Int>, String>()
        val manual = rows.asSequence().filter { it.origin == StoredCourse.ORIGIN_MANUAL }
            .associate { it.id to completeManualSchedule(it, dates) }
        return DatedCourseInputs(rows, manual, conflictSelections())
    }

    internal fun projectDatedCourses(inputs: DatedCourseInputs, swaps: DaySwapPlan,
        fromDate: LocalDate? = null, includeConflicts: Boolean = false): List<StoredCourse> {
        val start = fromDate?.toString()
        return inputs.rows.groupBy { it.semester }.values.flatMap { source ->
            val projection = projectionFor(source, inputs.conflictSelections)
            val displayed = if (start == null || includeConflicts) projection.all() else {
                source.asSequence().filter { row ->
                    val date = inputs.manualSchedules[row.id]?.date ?: row.date
                    (swaps.partner(date) ?: date) >= start
                }.map { it.week }.distinct().flatMap { projection.week(it).asSequence() }.distinctBy { it.course }.toList()
            }
            if (includeConflicts) {
                val preferred = displayed.map { it.course.id }.toSet()
                source.map { it.copy(conflictGroup = projection.groupKey(it), preferredInConflict = it.id in preferred) }
            } else displayed.map { it.course }
        }.map { row ->
            val manual = inputs.manualSchedules[row.id]
            if (manual == null) row else row.copy(date = manual.date, startTime = manual.startTime, endTime = manual.endTime)
        }.map(swaps::project)
            .filter { it.date.isNotBlank() && it.startTime.isNotBlank() && (start == null || it.date >= start) }
            .sortedWith(compareBy<StoredCourse> { it.date }.thenBy { it.startTime })
    }

    internal fun agendaCoursesBetween(start: String, end: String): List<StoredCourse> {
        val swap = daySwaps.load()
        val outside = swap.pairs.flatMap { (first, second) -> listOf(first to second, second to first) }
            .filter { (source, target) -> source !in start..end && target in start..end }.map { it.first }
        val live = "$visible AND user_state != ?"
        fun rows(where: String, args: Array<String>) = db.readableDatabase.query("courses", null,
            "$live AND ($where)", arrayOf(StoredCourse.STATE_DELETED) + args, null, null, null).use { it.readList() }
        val dated = rows("date BETWEEN ? AND ?", arrayOf(start, end))
        val swapped = if (outside.isEmpty()) emptyList() else rows(
            "date IN (${outside.joinToString(",") { "?" }})", outside.toTypedArray())
        val undated = rows("origin = 'manual' AND date = ''", emptyArray())
        val dates = mutableMapOf<Triple<String, Int, Int>, String>()
        val projections = mutableMapOf<String, SemesterConflictProjection>()
        return (dated + swapped + undated).mapNotNull { row ->
            val displayed = swap.project(completeManualSchedule(row, dates))
            if (displayed.date !in start..end || displayed.startTime.isBlank()) return@mapNotNull null
            val projection = projections.getOrPut(row.semester) { cachedWeekProjection(row.semester) }
            val preferred = if (row.week == 0 && row.date.isBlank()) projection.all() else projection.week(row.week)
            displayed.copy(conflictGroup = projection.groupKey(row), preferredInConflict = preferred.any { it.course.id == row.id })
        }
    }

    internal fun projectedDatedCourseNames(semester: String): Set<String> {
        val dates = mutableMapOf<Triple<String, Int, Int>, String>()
        return semesterConflictProjection(semester).all().asSequence()
            .map { completeManualSchedule(it.course, dates) }
            .filter { it.date.isNotBlank() && it.startTime.isNotBlank() }.map { it.name }.toSet()
    }

    internal fun swappedDates(dates: Set<String>): Set<String> {
        val swaps = daySwaps.load()
        return dates + dates.mapNotNull(swaps::partner)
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

    fun hasSemesterConflicts(semester: String): Boolean =
        SemesterConflictProjection(semesterCourses(semester), stableVariant = { CourseKeys.portalVariant(it.raw) }).hasConflicts

/** 只有明确点击才写入偏好，缺少候选项时只读回退。 */
    fun cycleConflict(semester: String, week: Int, rowId: Long, groupKey: String): Boolean {
        val snapshot = semesterConflictProjection(semester)
        val current = snapshot.week(week).firstOrNull {
            it.course.id == rowId && it.groupKey == groupKey
        } ?: return false
        val next = snapshot.nextSelection(groupKey, week, current.course) ?: return false
        conflictPrefs.putString(groupKey, next)
        db.coursesChanged()
        return true
    }

    private fun semesterCourses(semester: String): List<StoredCourse> =
        db.readableDatabase.query(
            "courses", null, "$visible AND semester = ? AND user_state != ?",
            arrayOf(semester, StoredCourse.STATE_DELETED), null, null, "day_of_week, period_start, id"
        ).use { it.readList() }

    private fun weekCoursesForProjection(semester: String, weeks: Set<Int>): List<StoredCourse> {
        val visibleWeeks = weeks.filter { it in 0..WeekMath.MAX_WEEK }.distinct()
        if (visibleWeeks.isEmpty()) return emptyList()
        val placeholders = visibleWeeks.joinToString(",") { "?" }
        return db.readableDatabase.query(
            "courses", null,
            "$visible AND semester = ? AND user_state != ? AND" +
                " (week IN ($placeholders) OR (week = 0 AND date = ''))",
            arrayOf(semester, StoredCourse.STATE_DELETED) + visibleWeeks.map(Int::toString).toTypedArray(),
            null, null, "day_of_week, period_start, id"
        ).use { it.readList() }
    }

    private fun conflictSelections(): Map<String, String> = db.preferenceCache.snapshot().filterKeys { it.startsWith("conflict.v1.") }

    private fun projectionFor(
        source: List<StoredCourse>,
        preferences: Map<String, String> = conflictSelections(),
        includedWeeks: Set<Int>? = null
    ): SemesterConflictProjection {
        val variants = mutableMapOf<String, String>()
        return SemesterConflictProjection(source, preferences,
            stableVariant = { row -> variants.getOrPut(row.raw) { CourseKeys.portalVariant(row.raw) } },
            includedWeeks = includedWeeks)
    }

/** 获取学期全部接口课程，包括删除项和编辑项。 */
    fun allRows(semester: String): List<StoredCourse> = queryRows(
        "semester = ?", arrayOf(semester)
    )

    fun apiRows(semester: String): List<StoredCourse> = queryRows(
        "semester = ? AND origin = ?",
        arrayOf(semester, StoredCourse.ORIGIN_API)
    )

    private fun queryRows(selection: String, args: Array<String>): List<StoredCourse> =
        db.readableDatabase.query("courses", null, "$visible AND ($selection)", args, null, null, null)
            .use { it.readList() }

    fun find(id: Long): StoredCourse? =
        db.readableDatabase.query("courses", null, "$visible AND id = ?", arrayOf(id.toString()), null, null, null)
            .use { it.readList().firstOrNull() }

    internal fun findActiveCourses(ids: Set<Long>): List<StoredCourse> =
        if (ids.isEmpty()) emptyList() else queryRows(
            "id IN (${ids.joinToString(",") { "?" }}) AND user_state <> ?",
            ids.map(Long::toString).plus(StoredCourse.STATE_DELETED).toTypedArray()
        )

    fun insert(course: StoredCourse): Long = db.withTransaction { insertOwned(course, db.currentOwner()) }

    internal fun insertAll(rows: List<StoredCourse>): List<StoredCourse> {
        if (rows.isEmpty()) return rows
        return db.withTransaction {
            val owner = db.currentOwner()
            rows.map { it.copy(id = insertOwned(it, owner)) }
        }
    }

    internal fun insertUnownedLegacy(course: StoredCourse): Long = insertOwned(course, null)

    private fun insertOwned(course: StoredCourse, owner: String?): Long {
        val now = System.currentTimeMillis()
        return db.writableDatabase.insertOrThrow("courses", null, course.toValues(now, now).apply {
            put("owner", if (course.origin == StoredCourse.ORIGIN_MANUAL) null else owner)
        }).also { db.coursesChanged() }
    }

    fun update(course: StoredCourse) {
        val now = System.currentTimeMillis()
        val updated = db.writableDatabase.update(
            "courses", course.toValues(course.createdAt, now),
            "$visible AND id = ?", arrayOf(course.id.toString())
        )
        if (updated > 0) db.coursesChanged()
    }

    /** 课程共同信息在同一事务内同步，日期和节次只更新所选课次。 */
    internal fun updateSourceMetadata(row: StoredCourse) {
        val values = ContentValues().apply {
            put("course_type", row.courseType)
            put("assessment_method", row.assessmentMethod)
            put("is_retake", if (row.isRetake) 1 else 0)
            row.isAttendanceExempt?.let { put("is_attendance_exempt", if (it) 1 else 0) }
                ?: putNull("is_attendance_exempt")
            put("content_hash", row.contentHash)
            put("updated_at", System.currentTimeMillis())
        }
        check(db.writableDatabase.update("courses", values,
            "$owned AND id = ? AND origin = ? AND user_state = ?",
            arrayOf(row.id.toString(), StoredCourse.ORIGIN_API, StoredCourse.STATE_UNTOUCHED)) == 1)
        db.coursesChanged()
    }

    fun editCourse(id: Long, values: CourseEditValues, defaultWeek: Int): StoredCourse = db.withTransaction {
        require(values.validationError() == null) { values.validationError().orEmpty() }
        val original = find(id)?.takeIf { it.userState != StoredCourse.STATE_DELETED }
            ?: throw CourseEditRejected("课程已移除")
        val rows = allRows(original.semester)
        // 日历操作的是显示日期；与日期对调功能互为逆映射，避免被再次调回。
        val storedDate = daySwaps.load().partner(values.date.toString())?.let(LocalDate::parse) ?: values.date
        val week = CourseEditing.teachingWeek(storedDate, datesByWeek(original.semester), rows, original, defaultWeek)
            ?: throw CourseEditRejected("日期超出学期")
        val storedValues = values.copy(date = storedDate)
        var selected = original
        rows.filter { it.userState != StoredCourse.STATE_DELETED && CourseEditing.sameCourse(original, it) }.forEach { row ->
            val changed = CourseEditing.update(row, original, storedValues, week, row.id == id)
            if (changed != row) update(changed)
            if (row.id == id) selected = changed
        }
        selected
    }

    fun addCourse(semester: String, values: CourseEditValues, defaultWeek: Int): StoredCourse = db.withTransaction {
        require(values.validationError() == null) { values.validationError().orEmpty() }
        val date = daySwaps.load().partner(values.date.toString())?.let(LocalDate::parse) ?: values.date
        val week = CourseEditing.teachingWeek(date, datesByWeek(semester), allRows(semester), null, defaultWeek)
            ?: throw CourseEditRejected("日期超出学期")
        val base = StoredCourse(semester = semester, week = week, dayOfWeek = date.dayOfWeek.value,
            periodStart = values.start, periodEnd = values.end, periods = (values.start..values.end).toSet(),
            name = "", origin = StoredCourse.ORIGIN_MANUAL)
        val changed = CourseEditing.update(base, base, values.copy(date = date), week, selected = true)
        changed.copy(id = insert(changed))
    }

    fun deleteCourse(id: Long) = db.withTransaction {
        val course = find(id) ?: throw CourseEditRejected("课程已移除")
        if (course.origin == StoredCourse.ORIGIN_MANUAL) deleteById(id)
        else update(course.copy(userState = StoredCourse.STATE_DELETED))
    }

    fun deleteById(id: Long) = db.writableDatabase.delete("courses", "$visible AND id = ?", arrayOf(id.toString())).also {
        if (it > 0) db.coursesChanged()
    }

    fun deleteSemesterCourses(semester: String) {
        if (db.writableDatabase.delete("courses", "$visible AND semester = ?", arrayOf(semester)) > 0) db.coursesChanged()
    }

/** 删除服务端取消课程，手动课程不受影响。 */
    fun deleteApiRows(semester: String, keepIds: Set<Long>) {
        val dbw = db.writableDatabase
        dbw.query(
            "courses", arrayOf("id"), "$owned AND semester = ? AND origin = ?",
            arrayOf(semester, StoredCourse.ORIGIN_API), null, null, null
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val id = cursor.getLong(0)
                if (id !in keepIds) deleteById(id)
            }
        }
    }

    fun countVisible(semester: String): Int = VisibleCourseCount.count(semesterCourses(semester))

/** 获取指定日期后有明确时间的课程，用于提醒和组件。 */
    fun datedCoursesFrom(fromDate: LocalDate): List<StoredCourse> =
        db.readableDatabase.query(
            "courses", null,
            "$visible AND user_state != ? AND date != '' AND date >= ? AND start_time != ''",
            arrayOf(StoredCourse.STATE_DELETED, fromDate.toString()),
            null, null, "date, start_time"
        ).use { it.readList() }

    /** 考试匹配和考试分类共用同一次课程扫描。 */
    internal fun examCourseMetadata(): ExamCourseHints.Value {
        val taskIds = mutableMapOf<String, String>()
        val hints = linkedSetOf<ExamRecordProjection.CourseHint>()
        val names = linkedMapOf<String, MutableSet<String>>()
        var hasLegacyManual = false
        db.readableDatabase.query(true, "courses", arrayOf("semester", "name", "raw", "is_retake",
            "(date != '' AND start_time != '') AS scheduled",
            "(origin = 'manual' AND (date = '' OR start_time = '')) AS legacy_manual"),
            "$visible AND user_state != ?", arrayOf(StoredCourse.STATE_DELETED), null, null, null, null
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val semester = cursor.getString(0)
                val name = cursor.getString(1)
                val raw = cursor.getString(2).orEmpty()
                val task = taskIds.getOrPut(raw) {
                    runCatching { org.json.JSONObject(raw).optString("kcrwdm").takeUnless { it == "null" }.orEmpty() }
                        .getOrDefault("")
                }
                hints.add(ExamRecordProjection.CourseHint(semester, name, task, cursor.getInt(3) != 0))
                if (cursor.getInt(4) != 0) names.getOrPut(semester) { linkedSetOf() }.add(name)
                if (cursor.getInt(5) != 0) hasLegacyManual = true
            }
        }
        if (hasLegacyManual) addLegacyManualNames(names)
        return ExamCourseHints.Value(hints.toList(), names)
    }

    /** 仅供考试分类使用，按学期读取课程名，避免为标签投影逐周课次和冲突。 */
    internal fun datedCourseNames(includeLegacyManual: Boolean = false): Map<String, Set<String>> {
        val active = "$visible AND user_state != ?"
        val args = arrayOf(StoredCourse.STATE_DELETED)
        val names = db.readableDatabase.query(true, "courses", arrayOf("semester", "name"),
            "$active AND date != '' AND start_time != ''", args, null, null, null, null
        ).use { cursor ->
            val result = linkedMapOf<String, MutableSet<String>>()
            while (cursor.moveToNext()) result.getOrPut(cursor.getString(0)) { linkedSetOf() }.add(cursor.getString(1))
            result
        }
        if (includeLegacyManual) addLegacyManualNames(names)
        return names
    }

    private fun addLegacyManualNames(names: MutableMap<String, MutableSet<String>>) {
        val dates = mutableMapOf<Triple<String, Int, Int>, String>()
        db.readableDatabase.query("courses", null,
            "$visible AND user_state != ? AND origin = 'manual' AND (date = '' OR start_time = '')",
            arrayOf(StoredCourse.STATE_DELETED), null, null, null).use { it.readList() }.forEach { course ->
            val scheduled = completeManualSchedule(course, dates)
            if (scheduled.date.isNotBlank() && scheduled.startTime.isNotBlank())
                names.getOrPut(course.semester) { linkedSetOf() }.add(course.name)
        }
    }

    // ----- 周日期 -----

    fun saveWeekDates(semester: String, week: Int, dates: List<Pair<Int, String>>) {
        saveWeekDates(semester, mapOf(week to dates))
    }

    /** 整学期同步只读取一次日期快照，仅替换变化的周，插入语句在本批内复用。 */
    internal fun saveWeekDates(semester: String, weeks: Map<Int, List<Pair<Int, String>>>) {
        if (weeks.isEmpty()) return
        db.withTransaction { w ->
            val existing = w.query("week_dates", arrayOf("week", "day", "date"),
                "$owned AND semester = ? AND week IN (${weeks.keys.joinToString(",") { "?" }})",
                arrayOf(semester) + weeks.keys.map(Int::toString), null, null, null).use { cursor ->
                buildMap<Int, MutableMap<Int, String>> {
                    while (cursor.moveToNext()) getOrPut(cursor.getInt(0)) { mutableMapOf() }[cursor.getInt(1)] = cursor.getString(2)
                }
            }
            val changed = weeks.filter { (week, dates) -> existing[week].orEmpty() != dates.toMap() }
            if (changed.isEmpty()) return@withTransaction
            val owner = db.currentOwner()
            w.compileStatement("INSERT INTO week_dates(owner,semester,week,day,date) VALUES(?,?,?,?,?)").use { insert ->
                insert.bindString(1, owner)
                insert.bindString(2, semester)
                changed.forEach { (week, dates) ->
                    w.delete("week_dates", "owner = ? AND semester = ? AND week = ?", arrayOf(owner, semester, week.toString()))
                    insert.bindLong(3, week.toLong())
                    dates.forEach { (day, date) ->
                        insert.bindLong(4, day.toLong())
                        insert.bindString(5, date)
                        insert.executeInsert()
                    }
                }
            }
            db.coursesChanged()
        }
    }

    fun weekDateWindow(semester: String, week: Int): WeekDateWindow =
        db.readableDatabase.query(
            "week_dates", arrayOf("week", "day", "date"), "$owned AND semester = ? AND week BETWEEN ? AND ?",
            arrayOf(semester, (week - 1).toString(), (week + 1).toString()),
            null, null, "week, day"
        ).use { cursor ->
            val weeks = Array(3) { linkedMapOf<Int, String>() }
            val weekColumn = cursor.getColumnIndexOrThrow("week")
            val dayColumn = cursor.getColumnIndexOrThrow("day")
            val dateColumn = cursor.getColumnIndexOrThrow("date")
            while (cursor.moveToNext()) {
                weeks[cursor.getInt(weekColumn) - week + 1][cursor.getInt(dayColumn)] =
                    cursor.getString(dateColumn)
            }
            WeekDateWindow(weeks[0], weeks[1], weeks[2])
        }

    fun weekDates(semester: String, week: Int): Map<Int, String> =
        db.readableDatabase.query(
            "week_dates", arrayOf("day", "date"), "$owned AND semester = ? AND week = ?",
            arrayOf(semester, week.toString()), null, null, "day"
        ).use { cursor ->
            val out = linkedMapOf<Int, String>()
            while (cursor.moveToNext()) out[cursor.getInt(0)] = cursor.getString(1)
            out
        }

    /** 无完整教学周日期时仅查询当前学期当天课程，不扫描其他学期的所有课。 */
    fun weekForDate(semester: String, date: String): Int? =
        db.readableDatabase.query("courses", arrayOf("week"),
            "$visible AND semester = ? AND date = ? AND user_state != ?",
            arrayOf(semester, date, StoredCourse.STATE_DELETED), null, null, "week", "1")
            .use { if (it.moveToFirst()) it.getInt(0) else null }

    /** 日程标题跨学期查教学周，一次读取全部周日期。 */
    fun teachingWeeks(): Map<String, Map<Int, List<LocalDate>>> = db.readableDatabase.query(
        "week_dates", arrayOf("semester", "week", "date"), owned, null, null, null, "semester DESC, week"
    ).use { cursor ->
        val semesters = linkedMapOf<String, MutableMap<Int, MutableList<LocalDate>>>()
        while (cursor.moveToNext()) {
            WeekMath.parseDate(cursor.getString(2))?.let { date ->
                semesters.getOrPut(cursor.getString(0)) { linkedMapOf() }
                    .getOrPut(cursor.getInt(1)) { mutableListOf() }.add(date)
            }
        }
        semesters
    }

    /** 课表日期表缺失时，用本地有日期的课程为冷启动定位提供学期范围。 */
    internal fun datedCourseWeeks(): Map<String, Map<Int, List<LocalDate>>> = db.readableDatabase.rawQuery(
        "SELECT semester, week, date FROM courses WHERE $visible AND user_state != ?" +
            " AND week BETWEEN 1 AND ? AND trim(date) != '' ORDER BY semester, week, date",
        arrayOf(StoredCourse.STATE_DELETED, WeekMath.MAX_WEEK.toString())
    ).use { cursor ->
        val semesters = linkedMapOf<String, MutableMap<Int, MutableList<LocalDate>>>()
        while (cursor.moveToNext()) {
            WeekMath.parseDate(cursor.getString(2))?.let { date ->
                semesters.getOrPut(cursor.getString(0)) { linkedMapOf() }
                    .getOrPut(cursor.getInt(1)) { mutableListOf() }.add(date)
            }
        }
        semesters
    }

    fun datesByWeek(semester: String): Map<Int, List<LocalDate>> =
        db.readableDatabase.query(
            "week_dates", arrayOf("week", "date"), "$owned AND semester = ?",
            arrayOf(semester), null, null, "week, day"
        ).use { cursor ->
            val out = linkedMapOf<Int, MutableList<LocalDate>>()
            while (cursor.moveToNext()) {
                val week = cursor.getInt(0)
                WeekMath.parseDate(cursor.getString(1))
                    ?.let { out.getOrPut(week) { mutableListOf() }.add(it) }
            }
            out
        }

    // ----- 学期 -----

    /** 首屏只读取当前学期名称，避免为了一个标签统计所有学期课程。 */
    fun semesterLabel(semester: String): String? =
        db.readableDatabase.query("semesters", arrayOf("label"), "$owned AND code = ?",
            arrayOf(semester), null, null, null, "1").use {
            if (it.moveToFirst()) it.getString(0) else null
        }

    internal fun semesterLastSync(semester: String): Long =
        db.readableDatabase.query("semesters", arrayOf("last_sync_at"), "$owned AND code = ?",
            arrayOf(semester), null, null, null, "1").use {
            if (it.moveToFirst()) it.getLong(0) else 0L
        }

    /** 实时统计学期课程数量，包含编辑和手动课程。 */
    fun semesters(): List<SemesterInfo> {
        // 一次读取各学期课程名，避免逐学期构造整份课程对象来计数。
        val names = db.readableDatabase.rawQuery(
            "SELECT DISTINCT semester, name FROM courses WHERE $visible AND user_state != ?",
            arrayOf(StoredCourse.STATE_DELETED)
        ).use { cursor ->
            buildMap<String, MutableSet<String>> {
                while (cursor.moveToNext()) {
                    val name = VisibleCourseCount.normalizedName(cursor.getString(1))
                    if (name.isNotEmpty()) getOrPut(cursor.getString(0)) { mutableSetOf() }.add(name)
                }
            }
        }
        return db.readableDatabase.rawQuery(
            "SELECT code, label, has_data, last_sync_at FROM semesters WHERE $owned ORDER BY code DESC",
            null
        ).use { cursor ->
            val out = mutableListOf<SemesterInfo>()
            while (cursor.moveToNext()) out += SemesterInfo(
                code = cursor.getString(cursor.getColumnIndexOrThrow("code")),
                label = cursor.getString(cursor.getColumnIndexOrThrow("label")),
                hasData = cursor.getInt(cursor.getColumnIndexOrThrow("has_data")) == 1,
                courseCount = names[cursor.getString(cursor.getColumnIndexOrThrow("code"))]?.size ?: 0,
                lastSyncAt = cursor.getLong(cursor.getColumnIndexOrThrow("last_sync_at"))
            )
            val known = out.map { it.code }.toSet()
            out += names.filterKeys { it !in known }.map { (code, rows) ->
                SemesterInfo(code, cn.wyu.timetable.net.SemesterDiscovery.synthesizeLabel(code), false, rows.size, 0)
            }
            out.sortedByDescending { it.code }
        }
    }

    /** 返回门户确认有课表或本地仍有课程的学期。 */
    fun semestersWithData(): List<SemesterInfo> = semesters().filter { it.hasData || it.courseCount > 0 }

    /** 只复用当前账号已成功写入的教务学期。 */
    internal fun syncedSemesterCodes(): Set<String> = db.readableDatabase.rawQuery(
        "SELECT code FROM semesters WHERE $owned AND has_data = 1 AND last_sync_at > 0", null
    ).use { cursor -> buildSet { while (cursor.moveToNext()) add(cursor.getString(0)) } }

    /** 旧库仅提供待复查的学期编号，课程内容仍需通过当前账号取得。 */
    internal fun legacySemesterCodes(): List<String> = db.readableDatabase.rawQuery(
        """SELECT code FROM semesters WHERE owner IS NULL AND has_data = 1 AND code GLOB '20[0-9][0-9][0-9][0-9]'
            UNION
            SELECT semester FROM courses WHERE owner IS NULL AND origin = 'api' AND semester GLOB '20[0-9][0-9][0-9][0-9]'""",
        null
    ).use { cursor ->
        buildList { while (cursor.moveToNext()) add(cursor.getString(0)) }
    }

/** 删除门户不再返回课表的学期。 */
    fun deleteSemesters(codes: Collection<String>) {
        if (codes.isEmpty()) return
        val dbw = db.writableDatabase
        codes.forEach { dbw.delete("semesters", "$owned AND code = ?", arrayOf(it)) }
    }

    fun upsertSemester(info: SemesterInfo) = db.withTransaction {
        db.writableDatabase.insertWithOnConflict("semesters", null, ContentValues().apply {
            put("owner", db.currentOwner())
            put("code", info.code); put("label", info.label)
            put("has_data", if (info.hasData) 1 else 0)
            put("course_count", info.courseCount); put("last_sync_at", info.lastSyncAt)
        }, android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun markSemesterSynced(code: String, label: String, count: Int, hasData: Boolean) =
        upsertSemester(SemesterInfo(code, label, hasData, count, System.currentTimeMillis()))

    // ----- 辅助方法 -----

    private fun StoredCourse.toValues(created: Long, updated: Long) = ContentValues().apply {
        if (id > 0) put("id", id)
        put("semester", semester); put("week", week)
        put("day_of_week", dayOfWeek); put("period_start", periodStart); put("period_end", periodEnd)
        put("periods_csv", periodsCsv())
        put("name", name); put("course_type", courseType); put("course_sequence", courseSequence)
        put("is_retake", if (isRetake) 1 else 0)
        put("assessment_method", assessmentMethod)
        if (isAttendanceExempt == null) putNull("is_attendance_exempt")
        else put("is_attendance_exempt", if (isAttendanceExempt) 1 else 0)
        put("teacher", teacher); put("location", location)
        put("date", date); put("start_time", startTime); put("end_time", endTime); put("raw", raw)
        put("origin", origin); put("user_state", userState)
        put("identity_key", identityKey); put("content_hash", contentHash)
        put("created_at", created); put("updated_at", updated)
    }

    private fun Cursor.readList(): List<StoredCourse> {
        val out = mutableListOf<StoredCourse>()
        while (moveToNext()) out += fromCursor(this)
        return out
    }

    private fun fromCursor(c: Cursor): StoredCourse {
        val csv = c.getString(c.getColumnIndexOrThrow("periods_csv")).orEmpty()
        val periods = csv.split(',').mapNotNull { it.toIntOrNull() }.filter { it in 1..10 }.toSet()
        val start = c.getInt(c.getColumnIndexOrThrow("period_start"))
        val end = c.getInt(c.getColumnIndexOrThrow("period_end"))
        return StoredCourse(
            id = c.getLong(c.getColumnIndexOrThrow("id")),
            semester = c.getString(c.getColumnIndexOrThrow("semester")),
            week = c.getInt(c.getColumnIndexOrThrow("week")),
            dayOfWeek = c.getInt(c.getColumnIndexOrThrow("day_of_week")),
            periodStart = start,
            periodEnd = end,
            periods = periods.ifEmpty { (start..end).toSet() },
            name = c.getString(c.getColumnIndexOrThrow("name")),
            courseType = c.getString(c.getColumnIndexOrThrow("course_type")).orEmpty(),
            courseSequence = c.getString(c.getColumnIndexOrThrow("course_sequence")).orEmpty(),
            isRetake = c.getInt(c.getColumnIndexOrThrow("is_retake")) != 0,
            isAttendanceExempt = c.getColumnIndexOrThrow("is_attendance_exempt").let {
                if (c.isNull(it)) null else c.getInt(it) != 0
            },
            assessmentMethod = c.getString(c.getColumnIndexOrThrow("assessment_method")).orEmpty(),
            teacher = c.getString(c.getColumnIndexOrThrow("teacher")).orEmpty(),
            location = c.getString(c.getColumnIndexOrThrow("location")).orEmpty(),
            date = c.getString(c.getColumnIndexOrThrow("date")).orEmpty(),
            startTime = c.getString(c.getColumnIndexOrThrow("start_time")).orEmpty(),
            endTime = c.getString(c.getColumnIndexOrThrow("end_time")).orEmpty(),
            raw = c.getString(c.getColumnIndexOrThrow("raw")).orEmpty(),
            origin = c.getString(c.getColumnIndexOrThrow("origin")),
            userState = c.getString(c.getColumnIndexOrThrow("user_state")),
            identityKey = c.getString(c.getColumnIndexOrThrow("identity_key")).orEmpty(),
            contentHash = c.getString(c.getColumnIndexOrThrow("content_hash")).orEmpty(),
            createdAt = c.getLong(c.getColumnIndexOrThrow("created_at")),
            updatedAt = c.getLong(c.getColumnIndexOrThrow("updated_at"))
        )
    }

/** 为接口课程生成身份和内容哈希。 */
    fun keysFor(
        semester: String, week: Int, date: String, dayOfWeek: Int,
        periodStart: Int, periodEnd: Int, name: String, teacher: String,
        location: String, startTime: String, endTime: String, periodsCsv: String
    ): Pair<String, String> = CourseKeys.identity(semester, week, date, dayOfWeek, periodStart, name) to
        CourseKeys.contentHash(periodEnd, teacher, location, startTime, endTime, periodsCsv)

    fun sectionLabel(course: StoredCourse): String {
        val periods = course.periods.ifEmpty { (course.periodStart..course.periodEnd).toSet() }.sorted()
        return periods.joinToString("、")
    }
}
