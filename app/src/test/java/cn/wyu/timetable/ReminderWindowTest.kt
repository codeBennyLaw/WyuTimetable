package cn.wyu.timetable

import cn.wyu.timetable.reminder.ReminderWindow
import org.junit.Assert.*
import org.junit.Test
import java.time.ZonedDateTime

class ReminderWindowTest {
    private val now = ZonedDateTime.parse("2026-12-12T10:00:00+08:00").toInstant().toEpochMilli()

    @Test fun limitsBothSourcesTogetherAndReplenishesTheEarliestFreedSlot() {
        val triggers = (1..600).associate { "event-$it" to now + it * 60_000L }
        val selection = ReminderWindow.select(triggers, now)
        assertEquals(400, selection.keys.size)
        assertTrue("event-1" in selection.keys); assertFalse("event-401" in selection.keys)
        assertEquals(now + 61_000L, selection.renewAt)
        val renewed = ReminderWindow.select(triggers, selection.renewAt)
        assertFalse("event-1" in renewed.keys); assertTrue("event-401" in renewed.keys)
    }

    @Test fun excludesPastAndDistantEventsAndRenewsAcrossMidnight() {
        val selection = ReminderWindow.select(mapOf("past" to now, "near" to now + 60_000,
            "distant" to now + 15 * 86_400_000L), now)
        assertEquals(setOf("near"), selection.keys)
        assertEquals(ZonedDateTime.parse("2026-12-13T00:00:00+08:00").toInstant().toEpochMilli(), selection.renewAt)
        assertTrue(ReminderWindow.select(emptyMap<String, Long>(), now).keys.isEmpty())
    }
}
