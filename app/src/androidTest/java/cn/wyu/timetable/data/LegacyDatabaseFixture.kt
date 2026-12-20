package cn.wyu.timetable.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.platform.app.InstrumentationRegistry

/** 用历史建表 SQL 创建旧库，不借用当前版本的 onCreate。 */
internal fun legacyDatabase(context: Context, name: String, version: Int, seed: (SQLiteDatabase) -> Unit) {
    val path = context.getDatabasePath(name)
    path.parentFile!!.mkdirs()
    SQLiteDatabase.openOrCreateDatabase(path, null).use { db ->
        val sql = InstrumentationRegistry.getInstrumentation().context.assets
            .open("schema-v$version.sql").bufferedReader().use { it.readText() }
        sql.lineSequence().filterNot { it.startsWith("--") }.joinToString("\n")
            .split(';').filter { it.isNotBlank() }.forEach { db.execSQL(it) }
        seed(db)
        db.version = version
    }
}
