package cn.wyu.timetable.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.database.sqlite.SQLiteTransactionListener
import java.util.concurrent.atomic.AtomicLong

/** 手写 SQLite 表结构，统一保存课表、账户、Cookie 和偏好。 */
class TimetableDb(context: Context, name: String = DATABASE_NAME) : SQLiteOpenHelper(context, name, null, DATABASE_VERSION) {

    internal val courseRevision = AtomicLong()
    private val courseWritePending = ThreadLocal<Boolean>()
    private class TransactionChanges { var prefsChanged = false; var committing = false }
    private val transactionChanges = ThreadLocal<TransactionChanges>()

    internal fun coursesChanged() {
        if (writableDatabase.inTransaction()) courseWritePending.set(true)
        else courseRevision.incrementAndGet()
    }

    companion object {
        const val DATABASE_NAME = "wyu_timetable.db"
        const val DATABASE_VERSION = 9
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
                updated_at INTEGER NOT NULL DEFAULT 0
            )
        """.trimIndent())
        db.execSQL("CREATE INDEX idx_courses_sem_week ON courses(semester, week)")
        db.execSQL("CREATE INDEX idx_courses_date ON courses(date)")
        db.execSQL("""
            CREATE UNIQUE INDEX idx_courses_identity ON courses(semester, identity_key)
            WHERE origin = 'api' AND identity_key != ''
        """.trimIndent())
        db.execSQL("""
            CREATE TABLE week_dates(
                semester TEXT NOT NULL,
                week INTEGER NOT NULL,
                day INTEGER NOT NULL,
                date TEXT NOT NULL,
                PRIMARY KEY(semester, week, day)
            )
        """.trimIndent())
        db.execSQL("""
            CREATE TABLE semesters(
                code TEXT PRIMARY KEY,
                label TEXT NOT NULL DEFAULT '',
                has_data INTEGER NOT NULL DEFAULT 0,
                course_count INTEGER NOT NULL DEFAULT 0,
                last_sync_at INTEGER NOT NULL DEFAULT 0
            )
        """.trimIndent())
        db.execSQL("""
            CREATE TABLE account(
                id INTEGER PRIMARY KEY CHECK(id = 1),
                username TEXT NOT NULL DEFAULT '',
                display_name TEXT NOT NULL DEFAULT '',
                password_cipher BLOB,
                password_iv BLOB,
                last_login_at INTEGER NOT NULL DEFAULT 0
            )
        """.trimIndent())
        db.execSQL("""
            CREATE TABLE http_cookies(
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                domain TEXT NOT NULL,
                name TEXT NOT NULL,
                value TEXT NOT NULL,
                path TEXT NOT NULL DEFAULT '/',
                expires_at INTEGER NOT NULL DEFAULT 0,
                secure INTEGER NOT NULL DEFAULT 0,
                UNIQUE(domain, name, path)
            )
        """.trimIndent())
        db.execSQL("CREATE TABLE app_prefs(key TEXT PRIMARY KEY, value TEXT NOT NULL)")
        createExams(db)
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
        if (oldVersion < 5) createExams(db)
        if (oldVersion < 6) createAgendaTasks(db)
        // 升级自版本 5 或更早时，新建表已带标签列，不能再次添加。
        if (oldVersion == 6) db.execSQL("ALTER TABLE agenda_tasks ADD COLUMN tags_csv TEXT NOT NULL DEFAULT ''")
        if (oldVersion < 8) db.execSQL("ALTER TABLE courses ADD COLUMN is_attendance_exempt INTEGER")
        if (oldVersion < 9) createAcademicReadCache(db)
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

    private fun createExams(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE exams(
            id TEXT PRIMARY KEY, semester TEXT NOT NULL, name TEXT NOT NULL,
            kind TEXT NOT NULL DEFAULT '', date TEXT NOT NULL,
            start_time TEXT NOT NULL, end_time TEXT NOT NULL,
            location TEXT NOT NULL DEFAULT '', seat TEXT NOT NULL DEFAULT '',
            raw TEXT NOT NULL DEFAULT ''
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
                if (changes?.committing == true && changes.prefsChanged) preferenceCache.invalidate()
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
