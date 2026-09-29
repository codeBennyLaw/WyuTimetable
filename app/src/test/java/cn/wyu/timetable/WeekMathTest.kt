package cn.wyu.timetable

import cn.wyu.timetable.net.WeekMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class WeekMathTest {

    private val dates = mapOf(
        1 to listOf("2026-08-31", "2026-09-01", "2026-09-06").map { LocalDate.parse(it) },
        2 to listOf("2026-09-07", "2026-09-13").map { LocalDate.parse(it) }
    )

    @Test
    fun findsWeekContainingToday() {
        assertEquals(1, WeekMath.currentWeekFor(LocalDate.parse("2026-09-02"), dates))
        assertEquals(2, WeekMath.currentWeekFor(LocalDate.parse("2026-09-10"), dates))
    }

    @Test
    fun acceptsObservedPortalSundayFromPreviousWeek() {
        val monday = LocalDate.parse("2026-08-31")
        val portal = (1..6).map { it to monday.plusDays((it - 1).toLong()).toString() } +
            (7 to "2026-08-30")
        assertEquals(monday, WeekMath.portalMonday(portal))
        assertEquals(monday, WeekMath.portalMonday(portal.dropLast(1) + (7 to "2026-09-06")))
        assertNull(WeekMath.portalMonday(portal.dropLast(1)))
        assertNull(WeekMath.portalMonday(portal.dropLast(1) + (7 to "2026-09-13")))
    }

    @Test
    fun emptyWeekDoesNotCrash() {
        assertNull(WeekMath.currentWeekFor(LocalDate.parse("2026-09-02"), mapOf(1 to emptyList())))
    }

    @Test
    fun outsideAllWeeksReturnsNull() {
        assertNull(WeekMath.currentWeekFor(LocalDate.parse("2026-10-01"), dates))
    }
    @Test
    fun extrapolatesManualClassFromKnownTeachingWeek() {
        val known = LocalDate.parse("2026-09-29")
        assertEquals(LocalDate.parse("2026-09-30"), WeekMath.dateFromAnchor(5, 3, 5, known))
        assertEquals(LocalDate.parse("2026-10-07"), WeekMath.dateFromAnchor(6, 3, 5, known))
        assertNull(WeekMath.dateFromAnchor(0, 3, 5, known))
    }
}
