package cn.wyu.timetable.data

import android.content.ContentValues
import android.database.Cursor
import cn.wyu.timetable.net.HttpEngine
import org.json.JSONObject

data class Exam(
    val id: String,
    val semester: String,
    val name: String,
    val kind: String,
    val date: String,
    val startTime: String,
    val endTime: String,
    val location: String = "",
    val seat: String = "",
    val raw: String = ""
) {
    /** 仅检查考试类型、缓考标志和教务缓考编号。 */
    val deferred: Boolean get() = kind.contains("缓考") || try {
        raw.isNotBlank() && hasDeferredFlag(JSONObject(raw))
    } catch (_: org.json.JSONException) {
        false
    }

    companion object {
        private val deferredKeys = setOf("sfhk", "ishk", "hk", "deferred", "defer", "是否缓考", "缓考")
        private val deferredValues = setOf("1", "true", "yes", "是", "y", "✓", "✔", "缓考", "已缓考")
        private val deferredReference = Regex("[1-9][0-9]{6}")

        internal fun hasDeferredFlag(row: JSONObject): Boolean = row.keys().asSequence().any { key ->
            val field = key.lowercase(java.util.Locale.ROOT).replace("_", "").replace("-", "")
            if (field !in deferredKeys) return@any false
            val value = row.optString(key).trim().lowercase(java.util.Locale.ROOT)
            // 原场的 sfhk 也可能是七位缓考编号，其他标志字段只接受明确的肯定值。
            value in deferredValues || (field == "sfhk" && deferredReference.matches(value))
        }
    }
    val intrinsicTag: String? get() = when {
        kind.contains("已缓考") -> "已缓考"
        kind.contains("补考") -> "补考"
        deferred -> "缓考"
        else -> null
    }
    fun description(): String = "${if (deferred) "缓考" else "考试"} · $name · $date $startTime-$endTime" +
        location.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()

    fun signature(): String = listOf(semester, name, kind, date, startTime, endTime, location, seat).joinToString("\u001f")
}

class ExamRepository(private val db: TimetableDb) {
    private val owned = "owner = ${TimetableDb.CURRENT_OWNER}"

    fun all(): List<Exam> = query(null, null)
    internal fun semesterCodes(): List<String> = db.readableDatabase.query(
        true, "exams", arrayOf("semester"), owned, null, null, null, null, null
    ).use { cursor -> buildList { while (cursor.moveToNext()) add(cursor.getString(0)) } }

    internal data class RefreshResult(val changed: Set<String>, val dates: Set<String>, val failures: Map<String, Exception>, val refreshed: Int)

    internal data class StagedRefresh(val snapshots: Map<String, List<Exam>>, val failures: Map<String, Exception>)

    internal fun refreshSemesters(owner: String, semesters: List<String>, fetch: (String) -> List<Exam>): RefreshResult =
        applyRefresh(owner, fetchSemesters(owner, semesters, fetch))

    internal fun fetchSemesters(owner: String, semesters: List<String>, fetch: (String) -> List<Exam>): StagedRefresh {
        val snapshots = linkedMapOf<String, List<Exam>>()
        val failures = linkedMapOf<String, Exception>()
        val cancellation = cn.wyu.timetable.sync.RefreshCancellation.current()
        for (semester in semesters.distinct()) {
            cancellation?.checkActive()
            db.requireOwner(owner)
            try {
                val snapshot = fetch(semester)
                validateSnapshot(semester, snapshot)
                snapshots[semester] = snapshot
            } catch (failure: Exception) {
                cancellation?.checkActive()
                db.requireOwner(owner)
                failures[semester] = failure
                if (failure is HttpEngine.SessionExpired) break
            }
        }
        return StagedRefresh(snapshots, failures)
    }

    internal fun applyRefresh(owner: String, staged: StagedRefresh): RefreshResult = db.withTransaction {
        db.requireOwner(owner)
        val changed = linkedSetOf<String>()
        val dates = linkedSetOf<String>()
        val failures = staged.failures.toMutableMap()
        val cancellation = cn.wyu.timetable.sync.RefreshCancellation.current()
        var refreshed = 0
        for ((semester, snapshot) in staged.snapshots) {
            cancellation?.checkActive()
            if (conflictsWithOtherSemester(semester, snapshot)) {
                failures[semester] = IllegalArgumentException("考试安排含有跨学期重复标识，已保留本地数据")
                continue
            }
            val replaced = replaceWithDates(semester, snapshot)
            refreshed++
            if (replaced.isNotEmpty()) {
                changed += semester
                dates += replaced
            }
        }
        RefreshResult(changed, dates, failures, refreshed)
    }

    private fun conflictsWithOtherSemester(semester: String, snapshot: List<Exam>): Boolean =
        snapshot.chunked(500).any { batch ->
            val selection = "$owned AND semester <> ? AND id IN (${batch.joinToString(",") { "?" }})"
            db.readableDatabase.query("exams", arrayOf("id"), selection,
                arrayOf(semester) + batch.map(Exam::id), null, null, null, "1").use { it.moveToFirst() }
        }
    fun forSemester(semester: String): List<Exam> = query("semester = ?", arrayOf(semester))
    internal fun forSemesterBetween(semester: String, start: String, end: String): List<Exam> =
        query("semester = ? AND date BETWEEN ? AND ?", arrayOf(semester, start, end))
    internal fun fromDate(start: String): List<Exam> = query("date >= ?", arrayOf(start))

    internal fun classificationRows(): List<Exam> = db.readableDatabase.query("exams",
        arrayOf("id", "semester", "name", "kind", "date", "raw"), owned, null, null, null, null
    ).use { cursor ->
        buildList {
            while (cursor.moveToNext()) add(Exam(cursor.text("id"), cursor.text("semester"), cursor.text("name"),
                cursor.text("kind"), cursor.text("date"), "", "", raw = cursor.text("raw")))
        }
    }

    internal fun between(start: String, end: String): List<Exam> = query("date BETWEEN ? AND ?", arrayOf(start, end))
    fun onDate(date: String): List<Exam> = query("date = ?", arrayOf(date))

    internal fun onDates(dates: Set<String>): List<Exam> {
        if (dates.isEmpty()) return emptyList()
        return query("date IN (${dates.joinToString(",") { "?" }})", dates.toTypedArray())
    }

    private fun query(where: String?, args: Array<String>?): List<Exam> =
        db.readableDatabase.query("exams", null, where?.let { "$owned AND ($it)" } ?: owned, args, null, null, "date, start_time, name")
            .use { cursor -> buildList { while (cursor.moveToNext()) add(read(cursor)) } }

    private fun read(c: Cursor) = Exam(
        id = c.text("id"), semester = c.text("semester"), name = c.text("name"),
        kind = c.text("kind"), date = c.text("date"), startTime = c.text("start_time"),
        endTime = c.text("end_time"), location = c.text("location"),
        seat = c.text("seat"), raw = c.text("raw")
    )

    private fun Cursor.text(key: String) = getString(getColumnIndexOrThrow(key)).orEmpty()

    private fun validateSnapshot(semester: String, snapshot: List<Exam>) {
        require(snapshot.all { it.semester == semester })
        require(snapshot.mapTo(hashSetOf(), Exam::id).size == snapshot.size) { "考试安排含有重复标识，已保留本地数据" }
    }

    internal fun replaceWithDates(semester: String, snapshot: List<Exam>): Set<String> = db.withTransaction { writable ->
        validateSnapshot(semester, snapshot)
        val incoming = snapshot.associateBy(Exam::id)
        val existing = forSemester(semester).associateBy(Exam::id)
        val owner = db.currentOwner()
        val selection = "owner = ? AND semester = ? AND id = ?"
        val dates = linkedSetOf<String>()
        for ((id, previous) in existing) {
            if (incoming.containsKey(id)) continue
            check(writable.delete("exams", selection, arrayOf(owner, semester, id)) == 1)
            dates += previous.date
        }
        for ((id, exam) in incoming) {
            val previous = existing[id]
            if (previous == exam) continue
            val values = ContentValues().apply {
                put("name", exam.name); put("kind", exam.kind); put("date", exam.date)
                put("start_time", exam.startTime); put("end_time", exam.endTime)
                put("location", exam.location); put("seat", exam.seat); put("raw", exam.raw)
            }
            if (previous == null) writable.insertOrThrow("exams", null, values.apply {
                put("owner", owner); put("semester", semester); put("id", id)
            })
            else {
                check(writable.update("exams", values, selection, arrayOf(owner, semester, id)) == 1)
                dates += previous.date
            }
            dates += exam.date
        }
        if (dates.isNotEmpty()) db.eventsChanged()
        dates
    }

    fun replace(semester: String, snapshot: List<Exam>) {
        replaceWithDates(semester, snapshot)
    }
}

/** 根据跨学期考试和对应学期课表，区分已缓考、缓考和补考。 */
object ExamClassification {
    internal fun normalizeName(value: String): String = java.text.Normalizer.normalize(value, java.text.Normalizer.Form.NFKC)
        .replace(Regex("\\(([^)]*)\\)")) { match ->
            val part = match.groupValues[1].trim()
            // (1)、(2)、上下册属于课程名称，不能和学时等附注一样删除。
            if (part.matches(Regex("[0-9一二三四五六七八九十上中下]|I{1,3}|IV|V|VI{1,3}|IX|X", RegexOption.IGNORE_CASE))) part else ""
        }
        .replace(Regex("\\s+"), "")
        .replace(Regex("[^\\p{L}\\p{N}]"), "")
        .lowercase(java.util.Locale.ROOT)

    private fun semesterOrder(value: String): String = value.filter { it.isDigit() }

    internal fun tagsForCourses(exams: List<Exam>, courses: List<StoredCourse>): Map<String, String> =
        tags(exams, courses.groupBy({ it.semester }, { it.name }).mapValues { (_, names) -> names.toSet() })

    fun tags(exams: List<Exam>, courseNamesBySemester: Map<String, Set<String>> = emptyMap()): Map<String, String> =
        tagsForIds(exams, null) { courseNamesBySemester[it].orEmpty() }

    internal fun tagsForIds(exams: List<Exam>, ids: Set<String>?, courseNames: (String) -> Set<String>): Map<String, String> {
        val result = mutableMapOf<String, String>()
        exams.groupBy { normalizeName(it.name) }.forEach { (_, group) ->
            val ordered = group.sortedWith(compareBy<Exam> { semesterOrder(it.semester) }.thenBy { it.date }.thenBy { it.id })
            for (exam in ordered) {
                if (ids != null && exam.id !in ids) continue
                val previous = ordered.filter {
                    semesterOrder(it.semester) < semesterOrder(exam.semester)
                }
                val next = ordered.filter {
                    semesterOrder(it.semester) > semesterOrder(exam.semester)
                }
                when {
                    next.any { it.deferred } -> result[exam.id] = "已缓考"
                    exam.deferred && previous.isNotEmpty() -> result[exam.id] = "缓考"
                    previous.any { it.deferred } -> result[exam.id] = "缓考"
                    exam.deferred && next.isNotEmpty() -> result[exam.id] = "已缓考"
                    next.isNotEmpty() && courseNames(exam.semester)
                        .none { normalizeName(it) == normalizeName(exam.name) } -> result[exam.id] = "补考"
                }
            }
        }
        return result
    }
}
