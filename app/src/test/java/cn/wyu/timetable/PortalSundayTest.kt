package cn.wyu.timetable

import cn.wyu.timetable.conflict.SemesterConflictProjection
import cn.wyu.timetable.data.AgendaEvent
import cn.wyu.timetable.data.StoredCourse
import cn.wyu.timetable.net.TimetableParser
import cn.wyu.timetable.net.WeekMath
import cn.wyu.timetable.net.parseBulk
import cn.wyu.timetable.sync.PortalCourseExpansion
import cn.wyu.timetable.sync.SyncMerger
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class PortalSundayTest {
    private val monday = LocalDate.of(2026, 8, 31)
    private fun dates(sundayFirst: Boolean) = (1..7).map { day ->
        day to monday.plusDays((if (day == 7 && sundayFirst) -1 else day - 1).toLong()).toString()
    }
    private fun rows(day: Int = 7, weeks: String = "8", first: Int = 1, last: Int = 4) =
        TimetableParser.parseBulk(JSONArray().put(JSONObject().apply {
            put("xnxqdm", "202601"); put("kcrwdm", "database"); put("jxbdm", "class-a")
            put("kcmc", "数据库课程设计"); put("xq", day); put("zc", weeks)
            if (weeks == "4,8,9") put("kxh", "1,2,3")
            put("ps", first); put("pe", last)
            put("qssj", if (first == 9) "19:30" else "08:15")
            put("jssj", if (last == 10) "21:05" else "11:45")
        }), "202601")
    private fun expand(sundayFirst: Boolean = true, day: Int = 7, weeks: String = "8") =
        PortalCourseExpansion.expand("202601", rows(day, weeks), requireNotNull(WeekMath.portalCalendar(dates(sundayFirst))))

    @Test fun sundayFirstPortalWeekEightIsOctober18AndAppearsInPreviousMondayWeek() {
        val calendar = requireNotNull(WeekMath.portalCalendar(dates(true)))
        val incoming = PortalCourseExpansion.expand("202601", rows() + rows(first = 9, last = 10), calendar)
        assertEquals(listOf("2026-10-18", "2026-10-18"), incoming.map { it.date })
        assertEquals(listOf(7, 7), incoming.map { it.week })
        val projection = SemesterConflictProjection(incoming)
        assertEquals(2, projection.week(7).size)
        assertTrue(projection.week(8).isEmpty())
        assertEquals(listOf("2026-10-18", "2026-10-18"), projection.all().map { AgendaEvent.from(it.course)!!.date })
        val nextSunday = expand(weeks = "9").single()
        assertEquals("2026-10-25", nextSunday.date)
        assertEquals(8, nextSunday.week)
    }

    @Test fun mondayToSaturdayAndMondayFirstPortalAreUnaffected() {
        (1..6).forEach { day ->
            val row = expand(day = day).single()
            assertEquals(8, row.week)
            assertEquals(LocalDate.of(2026, 10, 19).plusDays((day - 1).toLong()).toString(), row.date)
        }
        val sunday = expand(sundayFirst = false).single()
        assertEquals(8, sunday.week)
        assertEquals("2026-10-25", sunday.date)
        assertNull(WeekMath.portalCalendar(dates(true).dropLast(1)))
        assertNull(WeekMath.portalCalendar(dates(true).map { if (it.first == 7) 7 to "2026-09-13" else it }))
    }

    @Test fun consecutiveAndSparsePortalWeeksShiftExactlyOnceAndPreserveSourceSequence() {
        val rows = expand(weeks = "4,8,9")
        assertEquals(listOf(3, 7, 8), rows.map { it.week })
        assertEquals(listOf("2026-09-20", "2026-10-18", "2026-10-25"), rows.map { it.date })
        assertEquals(listOf("1", "2", "3"), rows.map { it.courseSequence })
        val unchanged = SyncMerger.merge(rows.mapIndexed { i, row -> row.copy(id = i + 1L) }, rows)
        assertTrue(unchanged.insert.isEmpty()); assertTrue(unchanged.update.isEmpty()); assertTrue(unchanged.deleteIds.isEmpty())
    }

    @Test fun refreshCorrectsExistingSundayInPlaceWithoutDuplicatingItsIdentity() {
        val corrected = expand().single()
        val old = corrected.copy(id = 42, week = 8, date = "2026-10-25")
        val plan = SyncMerger.merge(listOf(old), listOf(corrected))
        assertTrue(plan.insert.isEmpty()); assertTrue(plan.deleteIds.isEmpty())
        val updated = plan.update.single()
        assertEquals(42L, updated.id); assertEquals(old.identityKey, updated.identityKey)
        assertEquals(7, updated.week); assertEquals("2026-10-18", updated.date)
        assertTrue(SyncMerger.merge(listOf(updated), listOf(corrected)).update.isEmpty())
    }

    @Test fun sourceIdentityKeepsEditedAndDeletedSundayRecordsProtected() {
        val corrected = expand().single()
        listOf(StoredCourse.STATE_EDITED, StoredCourse.STATE_DELETED).forEach { state ->
            val saved = corrected.copy(id = 42, userState = state, week = 8, date = "2026-10-25", name = "个人修改")
            val plan = SyncMerger.merge(listOf(saved), listOf(corrected))
            assertTrue(plan.insert.isEmpty()); assertTrue(plan.update.isEmpty()); assertTrue(plan.deleteIds.isEmpty())
        }
    }

    @Test fun firstPortalSundayIsOneDatedOccurrenceRatherThanRepeatingEveryWeek() {
        val first = expand(weeks = "1").single()
        val second = expand(weeks = "2").single()
        assertEquals(0, first.week)
        assertEquals("2026-08-30", first.date)
        val projection = SemesterConflictProjection(listOf(first, second))
        assertFalse(projection.hasConflicts)
        assertEquals(listOf(first), projection.week(0).map { it.course })
        assertEquals(listOf(second), projection.week(1).map { it.course })
        assertTrue(projection.week(2).isEmpty())
        assertEquals(setOf(first, second), projection.all().map { it.course }.toSet())
        assertEquals("2026-08-30", AgendaEvent.from(first)!!.date)
        val recurring = first.copy(name = "旧版跨周课程", date = "", periodStart = 5, periodEnd = 6, periods = setOf(5, 6))
        val legacy = SemesterConflictProjection(listOf(recurring, second))
        assertTrue(legacy.week(12).any { it.course == recurring })
    }
}
