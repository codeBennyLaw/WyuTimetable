package cn.wyu.timetable.data

import android.content.ContentValues
import cn.wyu.timetable.net.StudentProfile
import org.json.JSONObject

/** 按账号隔离可重建的阅读缓存，不修改课表、考试、日期调换和本地编辑。 */
internal class AcademicReadRepository(private val db: TimetableDb) {
    data class Snapshot(val body: String, val updatedAt: Long)
    data class Saved(val updatedAt: Long, val changed: Boolean)

    fun studentProfile(owner: String): StudentProfile? = get(owner, PROFILE_KIND)?.let { snapshot ->
        val fields = JSONObject(snapshot.body)
        StudentProfile(owner, fields.optString("name"), fields.optString("department"),
            fields.optString("major"), fields.optString("className"))
    }

    fun putStudentProfile(owner: String, profile: StudentProfile) {
        val fields = JSONObject().put("name", profile.name).put("department", profile.department)
            .put("major", profile.major).put("className", profile.className)
        put(owner, PROFILE_KIND, fields.toString())
    }

    fun get(owner: String, kind: String): Snapshot? = db.readableDatabase.query("academic_read_cache",
        arrayOf("body", "updated_at"), "owner = ? AND kind = ?", arrayOf(owner, kind), null, null, null).use {
        if (it.moveToFirst()) Snapshot(it.getString(0), it.getLong(1)) else null
    }

    fun put(owner: String, kind: String, body: String): Saved = db.withTransaction { writable ->
        db.requireOwner(owner)
        val updatedAt = System.currentTimeMillis()
        val table = "academic_read_cache"
        val key = "owner = ? AND kind = ?"
        val args = arrayOf(owner, kind)
        val values = ContentValues().apply { put("updated_at", updatedAt) }
        if (writable.update(table, values, "$key AND body = ?", args + body) > 0)
            return@withTransaction Saved(updatedAt, changed = false)

        values.put("body", body)
        if (writable.update(table, values, key, args) == 0) {
            values.put("owner", owner)
            values.put("kind", kind)
            writable.insertOrThrow(table, null, values)
        }
        Saved(updatedAt, changed = true)
    }

    private companion object {
        const val PROFILE_KIND = "STUDENT_PROFILE"
    }
}
