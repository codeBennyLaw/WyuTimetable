package cn.wyu.timetable.data

import android.content.ContentValues
import android.database.Cursor
import cn.wyu.timetable.net.WeekMath
import java.time.LocalDate
import java.time.LocalTime
import org.json.JSONArray

/** 独立保存自建日程，刷新教务课表不会覆盖。 */
data class ManualAgenda(
    val id: Long = 0,
    val title: String,
    val date: String,
    val startTime: String,
    val endTime: String,
    val location: String = "",
    val notes: String = "", val tags: List<String> = listOf("日程")
) {
    fun validationError(): String? = when {
        title.isBlank() -> "请输入日程名称"
        runCatching { LocalDate.parse(date) }.isFailure -> "请选择有效日期"
        runCatching { LocalTime.parse(startTime) }.isFailure -> "开始时间无效"
        runCatching { LocalTime.parse(endTime) }.isFailure -> "结束时间无效"
        LocalTime.parse(endTime) <= LocalTime.parse(startTime) -> "结束须晚于开始"
        else -> null
    }

    /** 考试页和考试胶囊共用自建考试的身份与时间。 */
    internal fun asExam(): Exam? {
        if ("考试" !in tags || validationError() != null) return null
        return Exam("manual:$id", WeekMath.defaultSemesterCode(LocalDate.parse(date)), title,
            tags.firstOrNull { it in AgendaTags.examStates }.orEmpty(), date, startTime, endTime, location)
    }
}

class ManualAgendaRepository(private val db: TimetableDb) {
    fun all(): List<ManualAgenda> = db.readableDatabase.query(
        "agenda_tasks", null, null, null, null, null, "date, start_time, id"
    ).use(::read)

    internal fun fromDate(start: String): List<ManualAgenda> = db.readableDatabase.query(
        "agenda_tasks", null, "date >= ?", arrayOf(start), null, null, "date, start_time, id"
    ).use(::read)

    internal fun between(start: String, end: String): List<ManualAgenda> = db.readableDatabase.query(
        "agenda_tasks", null, "date BETWEEN ? AND ?", arrayOf(start, end), null, null, "date, start_time, id"
    ).use(::read)

    internal fun onDates(dates: Set<String>): List<ManualAgenda> {
        if (dates.isEmpty()) return emptyList()
        val placeholders = dates.joinToString(",") { "?" }
        return db.readableDatabase.query(
            "agenda_tasks", null, "date IN ($placeholders)", dates.toTypedArray(), null, null, "date, start_time, id"
        ).use(::read)
    }

    fun find(id: Long): ManualAgenda? = db.readableDatabase.query(
        "agenda_tasks", null, "id = ?", arrayOf(id.toString()), null, null, null, "1"
    ).use { read(it).firstOrNull() }

    private fun read(cursor: Cursor): List<ManualAgenda> {
        fun text(key: String): String = cursor.getString(cursor.getColumnIndexOrThrow(key)).orEmpty()
        return buildList {
            while (cursor.moveToNext()) add(ManualAgenda(
                cursor.getLong(cursor.getColumnIndexOrThrow("id")), text("title"), text("date"),
                text("start_time"), text("end_time"), text("location"), text("notes"),
                runCatching { val a = JSONArray(text("tags_csv")); (0 until a.length()).map { a.getString(it) } }.getOrDefault(emptyList())
            ))
        }
    }

    fun save(task: ManualAgenda): Long {
        require(task.validationError() == null) { task.validationError().orEmpty() }
        val values = ContentValues().apply {
            put("title", task.title.trim()); put("date", task.date)
            put("start_time", task.startTime); put("end_time", task.endTime)
            put("location", task.location.trim()); put("notes", task.notes.trim()); put("tags_csv", JSONArray(task.tags.distinct()).toString())
        }
        return db.withTransaction { writable ->
            db.eventsChanged()
            if (task.id > 0) {
                check(writable.update("agenda_tasks", values, "id = ?", arrayOf(task.id.toString())) == 1)
                task.id
            } else writable.insertOrThrow("agenda_tasks", null, values)
        }
    }

    fun delete(id: Long) = db.withTransaction { writable ->
        writable.delete("agenda_tasks", "id = ?", arrayOf(id.toString())).also { if (it > 0) db.eventsChanged() }
    }
}
