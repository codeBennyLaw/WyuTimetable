package cn.wyu.timetable

import cn.wyu.timetable.reminder.LiveNotificationWindow
import org.junit.Assert.*
import org.junit.Test

class LiveExamWindowTest {
    private val minute = 60_000L

    @Test fun examWindowOpensAndExpiresIndependentlyOfClassWindow() {
        val exam = LiveNotificationWindow.forClass(100 * minute, 30, 12)
        val course = LiveNotificationWindow.forClass(105 * minute, 10, 10)
        assertEquals(70 * minute, exam.opensAt)
        assertEquals(82 * minute, exam.closesAt)
        assertTrue(exam.isVisible(81 * minute))
        assertFalse(exam.isVisible(82 * minute))
        assertTrue(course.isVisible(95 * minute))
    }

    @Test fun selectsVisibleExamAndSchedulesNextWindow() {
        val exam = LiveNotificationWindow.Candidate(
            "exam", 100 * minute, LiveNotificationWindow.forClass(100 * minute, 30, 12))
        val course = LiveNotificationWindow.Candidate(
            "course", 105 * minute, LiveNotificationWindow.forClass(105 * minute, 10, 10))
        assertEquals("exam", LiveNotificationWindow.visibleCandidate(listOf(course, exam), 75 * minute)?.course)
        assertEquals(95 * minute, LiveNotificationWindow.nextOpening(listOf(course, exam), 75 * minute))
        assertNull(LiveNotificationWindow.visibleCandidate(listOf(course, exam), 82 * minute))
        assertEquals("course", LiveNotificationWindow.visibleCandidate(listOf(course, exam), 95 * minute)?.course)
        assertNull(LiveNotificationWindow.nextOpening(listOf(course, exam), 95 * minute))
    }

    @Test fun visibleDigitsIncludeHoursMinutesAndSecondsWithoutEarlyZero() {
        assertEquals("01:35:00", LiveNotificationWindow.remainingTime(95 * minute, 0))
        assertEquals("00:00:01", LiveNotificationWindow.remainingTime(1_001L, 1_000L))
        assertEquals("00:00:01", LiveNotificationWindow.remainingTime(2_000L, 1_000L))
        assertEquals("00:00:00", LiveNotificationWindow.remainingTime(1_000L, 1_000L))
        assertEquals("00:00:00", LiveNotificationWindow.remainingTime(1_000L, 2_000L))
    }

    @Test fun visibleDigitsDecreaseAcrossSecondMinuteAndHourBoundaries() {
        val target = 3_661_000L
        assertEquals("01:01:01", LiveNotificationWindow.remainingTime(target, 0))
        assertEquals("01:01:00", LiveNotificationWindow.remainingTime(target, 1_000L))
        assertEquals("00:59:59", LiveNotificationWindow.remainingTime(target, 62_000L))
        assertEquals("00:00:59", LiveNotificationWindow.remainingTime(target, 3_602_000L))
    }
}
