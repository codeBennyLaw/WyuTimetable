package cn.wyu.timetable.data

import android.database.sqlite.SQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.wyu.timetable.net.CookieJar
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.net.URL
import java.util.UUID

/** 制造版本 11–13 的真实 Cookie 表结构，迁移不依赖新版本字段。 */
internal fun SQLiteDatabase.useLegacyCookieSchema() {
    execSQL("ALTER TABLE http_cookies RENAME TO cookie_fixture")
    execSQL("""CREATE TABLE http_cookies(
        id INTEGER PRIMARY KEY AUTOINCREMENT, domain TEXT NOT NULL, name TEXT NOT NULL, value TEXT NOT NULL,
        path TEXT NOT NULL DEFAULT '/', expires_at INTEGER NOT NULL DEFAULT 0, secure INTEGER NOT NULL DEFAULT 0,
        owner TEXT, UNIQUE(owner, domain, name, path))""")
    execSQL("""INSERT INTO http_cookies(id,domain,name,value,path,expires_at,secure,owner)
        SELECT id,domain,name,value,path,expires_at,secure,owner FROM cookie_fixture""")
    execSQL("DROP TABLE cookie_fixture")
}

@RunWith(AndroidJUnit4::class)
class CookieScopeMigrationTest {
    @Test fun upgradingKeepsLegacySessionAndPersistsNewHostOnlyCookies() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "cookie-scope-${UUID.randomUUID()}.db"
        try {
            TimetableDb(context, name).use { db ->
                AccountRepository(db).save("fixture", "样例", null, null)
                db.writableDatabase.apply {
                    useLegacyCookieSchema()
                    execSQL("""INSERT INTO http_cookies(domain,name,value,path,owner)
                        VALUES('example.edu','legacy','fixture','/','fixture')""")
                    version = 13
                }
            }
            TimetableDb(context, name).use { db ->
                val account = AccountRepository(db)
                assertEquals(TimetableDb.DATABASE_VERSION, db.readableDatabase.version)
                assertEquals("legacy", account.loadCookies().single().name)
                assertFalse(account.loadCookies().single().hostOnly)
                val jar = CookieJar().apply {
                    absorb(URL("https://cas.example.edu/login"), listOf("session=fixture; Secure; Path=/"))
                }
                account.establishSession("fixture", "样例", null, null, jar.snapshot())
            }
            TimetableDb(context, name).use { db ->
                val cookies = AccountRepository(db).loadCookies()
                assertTrue(cookies.single().hostOnly)
                val jar = CookieJar().apply { replaceAll(cookies) }
                assertEquals("session=fixture", jar.headerFor(URL("https://cas.example.edu/login")))
                assertNull(jar.headerFor(URL("https://portal.example.edu/login")))
            }
        } finally { context.deleteDatabase(name) }
    }
}
