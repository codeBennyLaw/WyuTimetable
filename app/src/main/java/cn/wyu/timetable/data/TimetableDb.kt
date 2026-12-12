package cn.wyu.timetable.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.database.sqlite.SQLiteTransactionListener
import java.util.concurrent.atomic.AtomicLong

/** 手写 SQLite 表结构，统一保存课表、账户、Cookie 和偏好。 */
class TimetableDb(context: Context, name: String = DATABASE_NAME) : SQLiteOpenHelper(context, name, null, DATABASE_VERSION) {

    internal val courseRevision = AtomicLong()
    internal val eventRevision = AtomicLong()
    private val courseWritePending = ThreadLocal<Boolean>()
    private class TransactionChanges { var prefsChanged = false; var eventsChanged = false; var committing = false }
    private val transactionChanges = ThreadLocal<TransactionChanges>()

    internal fun coursesChanged() {
        if (writableDatabase.inTransaction()) courseWritePending.set(true)
        else courseRevision.incrementAndGet()
    }

    internal fun eventsChanged() {
        val transaction = transactionChanges.get()
        if (transaction != null) transaction.eventsChanged = true else eventRevision.incrementAndGet()
    }

    companion object {
        const val DATABASE_NAME = "wyu_timetable.db"
        const val DATABASE_VERSION = 14
        internal const val CURRENT_OWNER = "COALESCE((SELECT username FROM account WHERE id = 1 AND active = 1), '')"
    }

    internal fun currentOwner(): String = readableDatabase.rawQuery("SELECT $CURRENT_OWNER", null).use {
        it.moveToFirst()
        it.getString(0)
    }

    internal fun requireOwner(owner: String) {
        check(owner.isNotBlank() && currentOwner() == owner) { "账号已变化，请重新刷新" }
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE courses(
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                semester TEXT NOT NULL,
                week INTEGER NOT NULL DEFAULT 0,
                day_of_week INTEGER NOT NULL,
                period_start INTEGER NOT NULL,
                period_end INTEGER NOT NULL,
                periods_csv TEXT NOT NULL DEFAULT '',
                name TEXT NOT NULL,
                course_type TEXT NOT NULL DEFAULT '',
                course_sequence TEXT NOT NULL DEFAULT '',
                is_retake INTEGER NOT NULL DEFAULT 0,
                is_attendance_exempt INTEGER,
                assessment_method TEXT NOT NULL DEFAULT '',
                teacher TEXT NOT NULL DEFAULT '',
                location TEXT NOT NULL DEFAULT '',
                date TEXT NOT NULL DEFAULT '',
                start_time TEXT NOT NULL DEFAULT '',
                end_time TEXT NOT NULL DEFAULT '',
                raw TEXT NOT NULL DEFAULT '',
                origin TEXT NOT NULL DEFAULT 'api',
                user_state TEXT NOT NULL DEFAULT 'untouched',
                identity_key TEXT NOT NULL DEFAULT '',
                content_hash TEXT NOT NULL DEFAULT '',
                created_at INTEGER NOT NULL DEFAULT 0,
                updated_at INTEGER NOT NULL DEFAULT 0,
                owner TEXT
            )
        """.trimIndent())
        db.execSQL("CREATE INDEX idx_courses_sem_week ON courses(semester, week)")
        db.execSQL("CREATE INDEX idx_courses_date ON courses(date)")
        createOwnedCourseIndex(db)
        createWeekDates(db)
        createSemesters(db)
        db.execSQL("""
            CREATE TABLE account(
                id INTEGER PRIMARY KEY CHECK(id = 1),
                username TEXT NOT NULL DEFAULT '',
                display_name TEXT NOT NULL DEFAULT '',
                password_cipher BLOB,
                password_iv BLOB,
                last_login_at INTEGER NOT NULL DEFAULT 0,
                active INTEGER NOT NULL DEFAULT 1 CHECK(active IN (0, 1))
            )
        """.trimIndent())
        createCookies(db)
        db.execSQL("CREATE TABLE app_prefs(key TEXT PRIMARY KEY, value TEXT NOT NULL)")
        createExams(db)
        createExamReadIndexes(db)
        createAgendaTasks(db)
        createAcademicReadCache(db)
    }

    internal val preferenceCache = PreferenceCache(load = {
        readableDatabase.query("app_prefs", arrayOf("key", "value"), null, null, null, null, null).use { cursor ->
            buildMap { while (cursor.moveToNext()) put(cursor.getString(0), cursor.getString(1)) }
        }
    }, save = { key, value ->
        check(writableDatabase.insertWithOnConflict("app_prefs", null, android.content.ContentValues().apply {
            put("key", key); put("value", value)
        }, SQLiteDatabase.CONFLICT_REPLACE) != -1L) { "设置保存失败" }
        transactionChanges.get()?.prefsChanged = true
    }, inTransaction = { transactionChanges.get() != null })

    init {
        setWriteAheadLoggingEnabled(true)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE courses ADD COLUMN course_type TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE courses ADD COLUMN is_retake INTEGER NOT NULL DEFAULT 0")
        }
        if (oldVersion < 3) {
            db.execSQL("ALTER TABLE courses ADD COLUMN assessment_method TEXT NOT NULL DEFAULT ''")
        }
        if (oldVersion < 4) {
            db.execSQL("ALTER TABLE courses ADD COLUMN course_sequence TEXT NOT NULL DEFAULT ''")
        }
        if (oldVersion < 5) createExams(db, owned = false)
        if (oldVersion < 6) createAgendaTasks(db)
        // 升级自版本 5 或更早时，新建表已带标签列，不能再次添加。
        if (oldVersion == 6) db.execSQL("ALTER TABLE agenda_tasks ADD COLUMN tags_csv TEXT NOT NULL DEFAULT ''")
        if (oldVersion < 8) db.execSQL("ALTER TABLE courses ADD COLUMN is_attendance_exempt INTEGER")
        if (oldVersion < 9) createAcademicReadCache(db)
        if (oldVersion < 10) migrateAcademicOwners(db)
        if (oldVersion < 11) migrateCookieOwners(db)
        if (oldVersion < 12) createExamReadIndexes(db)
        if (oldVersion < 13) db.execSQL("ALTER TABLE account ADD COLUMN active INTEGER NOT NULL DEFAULT 1 CHECK(active IN (0, 1))")
        if (oldVersion < 14) db.execSQL("ALTER TABLE http_cookies ADD COLUMN host_only INTEGER NOT NULL DEFAULT 0")
    }

    private fun createExamReadIndexes(db: SQLiteDatabase) {
        db.execSQL("DROP INDEX IF EXISTS idx_exams_date")
        db.execSQL("CREATE INDEX idx_exams_owner_date ON exams(owner, date, start_time, name)")
        db.execSQL("CREATE INDEX idx_exams_owner_sem_date ON exams(owner, semester, date, start_time, name)")
    }

    private fun createOwnedCourseIndex(db: SQLiteDatabase) = db.execSQL("""
        CREATE UNIQUE INDEX idx_courses_identity ON courses(owner, semester, identity_key)
        WHERE origin = 'api' AND identity_key != ''
    """.trimIndent())

    private fun createWeekDates(db: SQLiteDatabase) = db.execSQL("""CREATE TABLE week_dates(
        owner TEXT, semester TEXT NOT NULL, week INTEGER NOT NULL, day INTEGER NOT NULL, date TEXT NOT NULL,
        PRIMARY KEY(owner, semester, week, day))""")

    private fun createSemesters(db: SQLiteDatabase) = db.execSQL("""CREATE TABLE semesters(
        owner TEXT, code TEXT NOT NULL, label TEXT NOT NULL DEFAULT '', has_data INTEGER NOT NULL DEFAULT 0,
        course_count INTEGER NOT NULL DEFAULT 0, last_sync_at INTEGER NOT NULL DEFAULT 0,
        PRIMARY KEY(owner, code))""")

    private fun createCookies(db: SQLiteDatabase, hostOnly: Boolean = true) = db.execSQL("""CREATE TABLE http_cookies(
        id INTEGER PRIMARY KEY AUTOINCREMENT, domain TEXT NOT NULL, name TEXT NOT NULL, value TEXT NOT NULL,
        path TEXT NOT NULL DEFAULT '/', expires_at INTEGER NOT NULL DEFAULT 0, secure INTEGER NOT NULL DEFAULT 0,
        owner TEXT${if (hostOnly) ", host_only INTEGER NOT NULL DEFAULT 0" else ""}, UNIQUE(owner, domain, name, path))""")

    private fun migrateCookieOwners(db: SQLiteDatabase) {
        db.execSQL("ALTER TABLE http_cookies RENAME TO http_cookies_legacy")
        createCookies(db, hostOnly = false)
        db.execSQL("""INSERT INTO http_cookies(id,domain,name,value,path,expires_at,secure)
            SELECT id,domain,name,value,path,expires_at,secure FROM http_cookies_legacy""")
        db.execSQL("DROP TABLE http_cookies_legacy")
    }

    /** 旧版来源没有可验证的归属。原行保留，NULL 归属不会进入任何账号的查询。 */
    private fun migrateAcademicOwners(db: SQLiteDatabase) {
        db.execSQL("ALTER TABLE courses ADD COLUMN owner TEXT")
        db.execSQL("DROP INDEX idx_courses_identity")
        createOwnedCourseIndex(db)
        db.execSQL("ALTER TABLE exams RENAME TO exams_v9")
        db.execSQL("DROP INDEX idx_exams_date")
        createExams(db)
        db.execSQL("""INSERT INTO exams(id,semester,name,kind,date,start_time,end_time,location,seat,raw)
            SELECT id,semester,name,kind,date,start_time,end_time,location,seat,raw FROM exams_v9""")
        db.execSQL("DROP TABLE exams_v9")
        db.execSQL("ALTER TABLE week_dates RENAME TO week_dates_v9")
        createWeekDates(db)
        db.execSQL("INSERT INTO week_dates(semester,week,day,date) SELECT semester,week,day,date FROM week_dates_v9")
        db.execSQL("DROP TABLE week_dates_v9")
        db.execSQL("ALTER TABLE semesters RENAME TO semesters_v9")
        createSemesters(db)
        db.execSQL("""INSERT INTO semesters(code,label,has_data,course_count,last_sync_at)
            SELECT code,label,has_data,course_count,last_sync_at FROM semesters_v9""")
        db.execSQL("DROP TABLE semesters_v9")
    }

    private fun createAcademicReadCache(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE academic_read_cache(
            owner TEXT NOT NULL, kind TEXT NOT NULL, body TEXT NOT NULL, updated_at INTEGER NOT NULL,
            PRIMARY KEY(owner, kind))""")
    }

    private fun createAgendaTasks(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE agenda_tasks(
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            title TEXT NOT NULL, date TEXT NOT NULL,
            start_time TEXT NOT NULL, end_time TEXT NOT NULL,
            location TEXT NOT NULL DEFAULT '', notes TEXT NOT NULL DEFAULT '', tags_csv TEXT NOT NULL DEFAULT ''
        )""")
        db.execSQL("CREATE INDEX idx_agenda_tasks_date ON agenda_tasks(date)")
    }

    private fun createExams(db: SQLiteDatabase, owned: Boolean = true) {
        db.execSQL("""CREATE TABLE exams(
            id TEXT ${if (owned) "NOT NULL" else "PRIMARY KEY"}, semester TEXT NOT NULL, name TEXT NOT NULL,
            kind TEXT NOT NULL DEFAULT '', date TEXT NOT NULL,
            start_time TEXT NOT NULL, end_time TEXT NOT NULL,
            location TEXT NOT NULL DEFAULT '', seat TEXT NOT NULL DEFAULT '',
            raw TEXT NOT NULL DEFAULT ''${if (owned) ", owner TEXT, PRIMARY KEY(owner, id)" else ""}
        )""")
        db.execSQL("CREATE INDEX idx_exams_date ON exams(date)")
    }

    fun <T> withTransaction(block: (SQLiteDatabase) -> T): T {
        val db = writableDatabase
        val outermost = !db.inTransaction()
        val changes = if (outermost) TransactionChanges() else null
        if (changes == null) db.beginTransaction()
        else {
            db.beginTransactionWithListener(object : SQLiteTransactionListener {
                override fun onBegin() = Unit
                override fun onCommit() { changes.committing = true }
                override fun onRollback() = Unit
            })
            transactionChanges.set(changes)
        }
        return try {
            val result = block(db)
            db.setTransactionSuccessful()
            result
        } finally {
            try {
                db.endTransaction()
                if (changes?.committing == true) {
                    if (changes.prefsChanged) preferenceCache.invalidate()
                    if (changes.eventsChanged) eventRevision.incrementAndGet()
                }
            } finally {
                if (outermost) transactionChanges.remove()
                if (outermost && courseWritePending.get() == true) {
                    courseWritePending.remove()
                    courseRevision.incrementAndGet()
                }
            }
        }
    }
}
