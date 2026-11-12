package cn.wyu.timetable.data

import android.content.ContentValues

/** 按账号隔离可重建的阅读缓存，不修改课表、考试、日期调换和本地编辑。 */
internal class AcademicReadRepository(private val db: TimetableDb) {
    data class Snapshot(val body: String, val updatedAt: Long)
    fun get(owner: String, kind: String): Snapshot? = db.readableDatabase.query("academic_read_cache",
        arrayOf("body", "updated_at"), "owner = ? AND kind = ?", arrayOf(owner, kind), null, null, null).use {
        if (it.moveToFirst()) Snapshot(it.getString(0), it.getLong(1)) else null
    }

    fun put(owner: String, kind: String, body: String) = db.withTransaction { writable ->
        // 登录切换或退出后，旧请求不能回填其他账号的结果。
        val current = writable.rawQuery("SELECT username FROM account WHERE id = 1", null).use {
            if (it.moveToFirst()) it.getString(0) else null
        }
        check(current == owner) { "账号已变化，请重新刷新" }
        writable.insertOrThrow("academic_read_cache", null, ContentValues().apply {
            put("owner", owner); put("kind", kind); put("body", body); put("updated_at", System.currentTimeMillis())
        }.also { writable.delete("academic_read_cache", "owner = ? AND kind = ?", arrayOf(owner, kind)) })
    }
}
