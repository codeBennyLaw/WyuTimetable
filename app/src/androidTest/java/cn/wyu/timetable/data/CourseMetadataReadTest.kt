package cn.wyu.timetable.data

import android.os.Bundle
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.json.JSONObject
import java.util.UUID

/** 相同模拟课程与事务边界下，对照两次独立摘要读取和合并读取。 */
class CourseMetadataReadTest {
    @Test fun combinedReadMatchesTheOriginalAcrossGrowingHistories() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val name = "course-metadata-${UUID.randomUUID()}.db"
        try {
            TimetableDb(context, name).use { db ->
                val courses = TimetableRepository(db, DaySwapStore(context, name))
                val account = AccountRepository(db)
                account.save("fixture", "样例", null, null)
                fun original(): ExamCourseHints.Value = db.withTransaction {
                    val tasks = mutableMapOf<String, String>()
                    val hints = db.readableDatabase.query(true, "courses", arrayOf("semester", "name", "raw", "is_retake"),
                        "(origin = 'manual' OR owner = ${TimetableDb.CURRENT_OWNER}) AND user_state != ?",
                        arrayOf(StoredCourse.STATE_DELETED), null, null, null, null).use { cursor ->
                        buildSet {
                            while (cursor.moveToNext()) {
                                val raw = cursor.getString(2)
                                val task = tasks.getOrPut(raw) { JSONObject(raw).optString("kcrwdm") }
                                add(ExamRecordProjection.CourseHint(cursor.getString(0), cursor.getString(1), task, cursor.getInt(3) != 0))
                            }
                        }.toList()
                    }
                    ExamCourseHints.Value(hints, courses.datedCourseNames(includeLegacyManual = true))
                }
                fun combined() = db.withTransaction { courses.examCourseMetadata() }
                fun measure(read: () -> ExamCourseHints.Value): List<Double> = (0 until 12).map {
                    val start = System.nanoTime()
                    read()
                    (System.nanoTime() - start) / 1e6
                }.drop(2)
                for (size in listOf(1_000, 10_000, 100_000)) {
                    db.withTransaction { w ->
                        w.delete("courses", null, null)
                        w.compileStatement("""INSERT INTO courses(semester,week,day_of_week,period_start,period_end,name,date,start_time,raw,owner)
                            VALUES('202601',?,1,1,2,?,?,?,?,?)""").use { insert ->
                            repeat(size) { index ->
                                val course = index % 80
                                insert.bindLong(1, (index % 35 + 1).toLong())
                                insert.bindString(2, "课程$course")
                                insert.bindString(3, if (index % 7 == 0) "" else "2026-09-07")
                                insert.bindString(4, if (index % 7 == 0) "" else "08:15")
                                insert.bindString(5, """{"kcrwdm":"task$course"}""")
                                insert.bindString(6, if (index % 4 == 0) "other" else "fixture")
                                insert.executeInsert()
                            }
                        }
                    }
                    assertEquals(original().hints.toSet(), combined().hints.toSet())
                    assertEquals(original().names, combined().names)
                    val before = measure(::original)
                    val after = measure(::combined)
                    instrumentation.sendStatus(2, Bundle().apply {
                        putInt("courseHistoryRows", size)
                        putString("originalMetadataMs", "mean=${before.average()},p50=${before.sorted()[4]},p90=${before.sorted()[8]},max=${before.maxOrNull()}")
                        putString("combinedMetadataMs", "mean=${after.average()},p50=${after.sorted()[4]},p90=${after.sorted()[8]},max=${after.maxOrNull()}")
                    })
                }
                account.save("other", "另一账号", null, null)
                assertEquals(original().names, combined().names)
                assertTrue(combined().hints.all { it.name.removePrefix("课程").toInt() % 4 == 0 })
            }
        } finally { context.deleteDatabase(name); context.deleteSharedPreferences(name) }
    }
}
