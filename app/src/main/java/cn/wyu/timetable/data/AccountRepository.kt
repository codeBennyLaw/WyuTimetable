package cn.wyu.timetable.data

import android.content.ContentValues
import cn.wyu.timetable.net.CookieJar

data class AccountRow(
    val username: String,
    val displayName: String,
    val passwordCipher: ByteArray?,
    val passwordIv: ByteArray?,
    val lastLoginAt: Long
) {
    val hasPassword: Boolean get() = passwordCipher != null && passwordIv != null
}

/** 管理单行账户信息和 Cookie。 */
class AccountRepository(private val db: TimetableDb) {

    fun get(): AccountRow? =
        db.readableDatabase.query("account", null, "id = 1", null, null, null, null).use { cursor ->
            if (!cursor.moveToFirst()) return null
            AccountRow(
                username = cursor.getString(cursor.getColumnIndexOrThrow("username")).orEmpty(),
                displayName = cursor.getString(cursor.getColumnIndexOrThrow("display_name")).orEmpty(),
                passwordCipher = cursor.getBlob(cursor.getColumnIndexOrThrow("password_cipher")),
                passwordIv = cursor.getBlob(cursor.getColumnIndexOrThrow("password_iv")),
                lastLoginAt = cursor.getLong(cursor.getColumnIndexOrThrow("last_login_at"))
            )
        }

    fun save(username: String, displayName: String, cipher: ByteArray?, iv: ByteArray?) {
        val existing = get()
        val values = ContentValues().apply {
            put("id", 1)
            put("username", username)
            put("display_name", displayName)
            put("password_cipher", cipher)
            put("password_iv", iv)
            put("last_login_at", System.currentTimeMillis())
        }
        if (existing == null) db.writableDatabase.insertOrThrow("account", null, values)
        else db.writableDatabase.update("account", values, "id = 1", null)
        if (existing?.username != username) db.coursesChanged()
    }

    internal fun establishSession(username: String, displayName: String, cipher: ByteArray?, iv: ByteArray?,
        cookies: List<CookieJar.Entry>) = db.withTransaction { writable ->
        val stored = get()
        if (stored != null && stored.username != username) writable.delete("http_cookies", "owner = ?", arrayOf(stored.username))
        val previous = stored?.takeIf { it.username == username }
        save(username, displayName, cipher ?: previous?.passwordCipher, iv ?: previous?.passwordIv)
        saveCookies(cookies)
    }

    fun clearPassword() {
        db.writableDatabase.update("account", ContentValues().apply {
            putNull("password_cipher"); putNull("password_iv")
        }, "id = 1", null)
    }

    fun clearAll() = db.withTransaction { writable ->
        writable.delete("http_cookies", "owner = ?", arrayOf(db.currentOwner()))
        writable.delete("account", null, null)
        db.coursesChanged()
    }

    fun loadCookies(): List<CookieJar.Entry> =
        db.readableDatabase.query("http_cookies", null, "owner = ${TimetableDb.CURRENT_OWNER} AND owner != ''",
            null, null, null, null).use { cursor ->
            val out = mutableListOf<CookieJar.Entry>()
            while (cursor.moveToNext()) out += CookieJar.Entry(
                domain = cursor.getString(cursor.getColumnIndexOrThrow("domain")),
                name = cursor.getString(cursor.getColumnIndexOrThrow("name")),
                value = cursor.getString(cursor.getColumnIndexOrThrow("value")),
                path = cursor.getString(cursor.getColumnIndexOrThrow("path")),
                expiresAt = cursor.getLong(cursor.getColumnIndexOrThrow("expires_at")),
                secure = cursor.getInt(cursor.getColumnIndexOrThrow("secure")) == 1
            )
            out
        }

    private fun saveCookies(entries: List<CookieJar.Entry>) {
        db.withTransaction { w ->
            val owner = db.currentOwner()
            check(owner.isNotEmpty()) { "登录账号已变化" }
            w.delete("http_cookies", "owner = ?", arrayOf(owner))
            entries.forEach { entry ->
                w.insertOrThrow("http_cookies", null, ContentValues().apply {
                    put("owner", owner)
                    put("domain", entry.domain); put("name", entry.name); put("value", entry.value)
                    put("path", entry.path); put("expires_at", entry.expiresAt)
                    put("secure", if (entry.secure) 1 else 0)
                })
            }
        }
    }
}
