package cn.wyu.timetable

import cn.wyu.timetable.reminder.LiveNotificationWindow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveNotificationWindowTest {
    private val minute = 60_000L
    private val start = 120 * minute

    @Test
    fun migratesOldDismissOffsetWithoutChangingValidWindow() {
        for (lead in 10..60) {
            for (dismiss in 0 until lead) {
                val duration = LiveNotificationWindow.migrateDurationMinutes(lead, dismiss)
                val window = LiveNotificationWindow.forClass(start, lead, duration)
                assertEquals(lead - dismiss, duration)
                assertEquals(start - lead * minute, window.opensAt)
                assertEquals(start - dismiss * minute, window.closesAt)
            }
        }
    }

    @Test
    fun legacyDefaultLastsUntilClassStarts() {
        assertEquals(30, LiveNotificationWindow.migrateDurationMinutes(30, 0))
        assertEquals(start, LiveNotificationWindow.forClass(start, 30, 30).closesAt)
    }

    @Test
    fun clampsEmptyOrInvalidLegacySettingsToLegalDuration() {
        assertEquals(1, LiveNotificationWindow.migrateDurationMinutes(30, 30))
        assertEquals(1, LiveNotificationWindow.migrateDurationMinutes(30, 100))
        assertEquals(30, LiveNotificationWindow.migrateDurationMinutes(30, -1))
    }

    @Test
    fun opensAtExactBoundaryWithoutFlooringRemainingMinutes() {
        val window = LiveNotificationWindow.forClass(start, 30, 20)
        assertFalse(window.isVisible(window.opensAt - 1))
        assertFalse(window.isVisible(window.opensAt - 59_999))
        assertTrue(window.isVisible(window.opensAt))
        assertEquals(window.opensAt, window.nextTickAt(window.opensAt - 1))
    }

    @Test
    fun closesAtExactBoundaryNotOneMinuteEarly() {
        val window = LiveNotificationWindow.forClass(start, 30, 20)
        assertTrue(window.isVisible(window.closesAt - 59_999))
        assertTrue(window.isVisible(window.closesAt - 1))
        assertFalse(window.isVisible(window.closesAt))
        assertFalse(window.isVisible(window.closesAt + 1))
        assertNull(window.nextTickAt(window.closesAt))
    }

    @Test
    fun countdownUsesCeilingWhileVisibilityUsesMilliseconds() {
        assertEquals(31, LiveNotificationWindow.remainingMinutes(start, start - 30 * minute - 1))
        assertEquals(30, LiveNotificationWindow.remainingMinutes(start, start - 30 * minute))
        assertEquals(1, LiveNotificationWindow.remainingMinutes(start, start - 59_999))
        assertEquals(1, LiveNotificationWindow.remainingMinutes(start, start - 1))
        assertEquals(0, LiveNotificationWindow.remainingMinutes(start, start))
        assertEquals(0, LiveNotificationWindow.remainingMinutes(start, start + 1))
    }

    @Test
    fun schedulesOpeningEvenWhenRefreshRunsHoursBeforeClass() {
        val candidate = LiveNotificationWindow.nextCandidate(listOf(start), 0L, 10, 1) { it }!!
        assertFalse(candidate.window.isVisible(0L))
        assertEquals(start - 10 * minute, candidate.window.nextTickAt(0L))
    }

    @Test
    fun tickCannotStepPastCloseWhenRefreshArrivesLate() {
        val window = LiveNotificationWindow.forClass(start, 30, 20)
        assertEquals(window.closesAt, window.nextTickAt(window.closesAt - 20_000))
        assertEquals(window.closesAt, window.nextTickAt(window.closesAt - 1))
        assertEquals(window.opensAt + minute, window.nextTickAt(window.opensAt + 17_000))
    }

    @Test
    fun activeClassRefreshesProgressByMinuteAndNeverMissesEnding() {
        val window = LiveNotificationWindow.Window(start, start + 45 * minute)
        assertEquals(start + minute, window.nextTickAt(start))
        assertEquals(start + minute, window.nextTickAt(start + 1_000))
        assertEquals(window.closesAt, window.nextTickAt(window.closesAt - 1_000))
    }

    @Test
    fun expiredWindowDoesNotBlockFollowingCourseBeforeCurrentClassStarts() {
        val following = start + 60 * minute
        val now = start - 10 * minute // first window just closed, class has NOT started
        val candidate = LiveNotificationWindow.nextCandidate(listOf(start, following), now, 30, 20) { it }!!
        assertEquals(following, candidate.course)
        assertFalse(candidate.window.isVisible(now))
        assertEquals(following - 30 * minute, candidate.window.nextTickAt(now))
    }

    @Test
    fun closingCurrentWindowCanImmediatelyShowOverlappingNextWindow() {
        val following = start + 10 * minute
        val now = start - 10 * minute
        val candidate = LiveNotificationWindow.nextCandidate(listOf(following, start), now, 30, 20) { it }!!
        assertEquals(following, candidate.course)
        assertTrue(candidate.window.isVisible(now))
    }

    @Test
    fun lateAlarmSkipsAllExpiredWindowsAndKeepsFutureChain() {
        val courses = listOf(start, start + 20 * minute, start + 60 * minute)
        val now = start + 21 * minute
        val candidate = LiveNotificationWindow.nextCandidate(courses, now, 30, 5) { it }!!
        assertEquals(start + 60 * minute, candidate.course)
        assertEquals(start + 30 * minute, candidate.window.nextTickAt(now))
    }

    @Test
    fun noCandidateForEmptyInvalidOrFinishedCourses() {
        assertNull(LiveNotificationWindow.nextCandidate(emptyList<Long>(), 0L, 30, 30) { it })
        assertNull(LiveNotificationWindow.nextCandidate(listOf(start), start, 30, 30) { it })
        assertNull(LiveNotificationWindow.nextCandidate(listOf("invalid"), 0L, 30, 30) { null })
    }

    @Test
    fun limitsAreOneMinuteDurationAndAtMostClassStart() {
        val shortest = LiveNotificationWindow.forClass(start, 10, 0)
        assertEquals(start - 10 * minute, shortest.opensAt)
        assertEquals(minute, shortest.closesAt - shortest.opensAt)
        val longest = LiveNotificationWindow.forClass(start, 60, 100)
        assertEquals(start - 60 * minute, longest.opensAt)
        assertEquals(start, longest.closesAt)
        assertFalse(longest.isVisible(start))
        assertEquals(start - 10 * minute, LiveNotificationWindow.forClass(start, 1, 1).opensAt)
        assertEquals(start - 60 * minute, LiveNotificationWindow.forClass(start, 100, 1).opensAt)
    }

    @Test
    fun progressIsBasedOnActualDurationAndClampedToBounds() {
        val window = LiveNotificationWindow.forClass(start, 30, 20)
        assertEquals((20 * minute).toInt(), window.durationMillis)
        assertEquals(0, window.elapsedMillis(window.opensAt - 1))
        assertEquals(17_000, window.elapsedMillis(window.opensAt + 17_000))
        assertEquals(window.durationMillis, window.elapsedMillis(window.closesAt + 1))
    }

    @Test
    fun settingsChangeRecomputesOpeningAndCloseImmediately() {
        val now = start - 25 * minute
        val old = LiveNotificationWindow.nextCandidate(listOf(start), now, 10, 10) { it }!!
        val changed = LiveNotificationWindow.nextCandidate(listOf(start), now, 30, 20) { it }!!
        assertFalse(old.window.isVisible(now))
        assertTrue(changed.window.isVisible(now))
        assertEquals(start - 10 * minute, changed.window.closesAt)
        assertNull(LiveNotificationWindow.nextCandidate(listOf(start), now, 30, 1) { it })
    }
}
