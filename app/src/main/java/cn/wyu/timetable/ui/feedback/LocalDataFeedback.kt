package cn.wyu.timetable.ui.feedback

import android.database.sqlite.SQLiteDatabaseLockedException
import android.database.sqlite.SQLiteDiskIOException
import android.database.sqlite.SQLiteFullException
import android.database.sqlite.SQLiteTableLockedException

internal fun localWriteFailure(error: Throwable?, fallback: String): String = when (error) {
    is SQLiteFullException -> "存储空间不足"
    is SQLiteDatabaseLockedException, is SQLiteTableLockedException -> "本地数据忙"
    is SQLiteDiskIOException -> "存储写入失败"
    else -> fallback
}
