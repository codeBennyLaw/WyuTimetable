package cn.wyu.timetable.data

import android.content.ContentValues
import android.database.Cursor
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
    /** 教务系统既有文字类型，也有 sfhk/isHk 等布尔字段；兼容已保存的 raw 快照。 */
    val deferred: Boolean get() = kind.contains("缓考") || runCatching {
        val json = JSONObject(raw)
        json.keys().asSequence().any { key ->
            val normalizedKey = key.lowercase()
            val value = json.optString(key).trim().lowercase()
            normalizedKey in setOf("sfhk", "ishk", "hk", "deferred", "defer") &&
                value in setOf("1", "true", "是", "y")
        }
    }.getOrDefault(false)
    fun description(): String = "${if (deferred) "缓考" else "考试"} · $name · $date $startTime-$endTime" +
        location.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()

    fun signature(): String = listOf(semester, name, kind, date, startTime, endTime, location, seat).joinToString("\u001f")
}

class ExamRepository(private val db: TimetableDb) {
    fun all(): List<Exam> = query(null, null)
    fun forSemester(semester: String): List<Exam> = query("semester = ?", arrayOf(semester))
    fun onDate(date: String): List<Exam> = query("date = ?", arrayOf(date))

    private fun query(where: String?, args: Array<String>?): List<Exam> =
        db.readableDatabase.query("exams", null, where, args, null, null, "date, start_time, name")
            .use { cursor -> buildList { while (cursor.moveToNext()) add(read(cursor)) } }

    private fun read(c: Cursor) = Exam(
        id = c.text("id"), semester = c.text("semester"), name = c.text("name"),
        kind = c.text("kind"), date = c.text("date"), startTime = c.text("start_time"),
        endTime = c.text("end_time"), location = c.text("location"),
        seat = c.text("seat"), raw = c.text("raw")
    )

    private fun Cursor.text(key: String) = getString(getColumnIndexOrThrow(key)).orEmpty()

    fun replace(semester: String, snapshot: List<Exam>) = db.withTransaction { writable ->
        require(snapshot.all { it.semester == semester })
        writable.delete("exams", "semester = ?", arrayOf(semester))
        snapshot.forEach { exam ->
            writable.insertOrThrow("exams", null, ContentValues().apply {
                put("id", exam.id); put("semester", exam.semester); put("name", exam.name)
                put("kind", exam.kind); put("date", exam.date)
                put("start_time", exam.startTime); put("end_time", exam.endTime)
                put("location", exam.location); put("seat", exam.seat); put("raw", exam.raw)
            })
        }
    }
}
