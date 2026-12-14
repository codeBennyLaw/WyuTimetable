package cn.wyu.timetable.data

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import cn.wyu.timetable.auth.PasswordVault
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
        db.readableDatabase.query("account", null, "id = 1 AND active = 1", null, null, null, null).use { cursor ->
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
        val previousOwner = db.currentOwner()
        val values = ContentValues().apply {
            put("id", 1)
            put("username", username)
            put("display_name", displayName)
            put("password_cipher", cipher)
            put("password_iv", iv)
            put("last_login_at", System.currentTimeMillis())
            put("active", 1)
        }
        val writable = db.writableDatabase
        if (writable.update("account", values, "id = 1", null) == 0) writable.insertOrThrow("account", null, values)
        if (previousOwner != username) db.coursesChanged()
    }

    internal fun establishSession(username: String, displayName: String, cipher: ByteArray?, iv: ByteArray?,
        cookies: List<CookieJar.Entry>) = db.withTransaction { writable ->
        val stored = get()
        if (stored != null && stored.username != username) writable.delete("http_cookies", "owner = ?", arrayOf(stored.username))
        save(username, displayName, cipher, iv)
        replaceCookies(writable, username, cookies)
    }

    internal fun saveSessionCookies(owner: String, entries: List<CookieJar.Entry>) = db.withTransaction { writable ->
        if (db.currentOwner() == owner) replaceCookies(writable, owner, entries)
    }

    internal fun savedUsername(): String? = db.readableDatabase.query("account", arrayOf("username"),
        "id = 1 AND password_cipher IS NOT NULL AND password_iv IS NOT NULL", null, null, null, null).use {
        if (it.moveToFirst()) it.getString(0) else null
    }

    internal fun savedPassword(username: String): PasswordVault.Sealed? =
        db.readableDatabase.query("account", arrayOf("password_cipher", "password_iv"),
            "id = 1 AND username = ? AND password_cipher IS NOT NULL AND password_iv IS NOT NULL",
            arrayOf(username), null, null, null).use {
            if (it.moveToFirst()) PasswordVault.Sealed(it.getBlob(0), it.getBlob(1)) else null
        }

    fun clearSession() = db.withTransaction { writable ->
        writable.delete("http_cookies", "owner = ?", arrayOf(db.currentOwner()))
        writable.update("account", ContentValues().apply { put("active", 0) }, "id = 1", null)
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
                secure = cursor.getInt(cursor.getColumnIndexOrThrow("secure")) == 1,
                hostOnly = cursor.getInt(cursor.getColumnIndexOrThrow("host_only")) == 1
            )
            out
        }

    private fun replaceCookies(writable: SQLiteDatabase, owner: String, entries: List<CookieJar.Entry>) {
        writable.delete("http_cookies", "owner = ?", arrayOf(owner))
        entries.forEach { entry ->
            writable.insertOrThrow("http_cookies", null, ContentValues().apply {
                put("owner", owner)
                put("domain", entry.domain); put("name", entry.name); put("value", entry.value)
                put("path", entry.path); put("expires_at", entry.expiresAt)
                put("secure", if (entry.secure) 1 else 0)
                put("host_only", if (entry.hostOnly) 1 else 0)
            })
        }
    }
}
