package cn.wyu.timetable.reminder

import java.time.Instant
import java.time.ZoneId

/** 提醒只注册未来两周，课程与考试共用上限；到零点或空出名额时续约。 */
internal object ReminderWindow {
    private val zone = ZoneId.of("Asia/Shanghai")
    private const val LIMIT = 400

    data class Selection<K>(val keys: Set<K>, val renewAt: Long)

    fun <K> select(triggers: Map<K, Long>, now: Long): Selection<K> {
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val end = today.plusDays(14).atStartOfDay(zone).toInstant().toEpochMilli()
        val upcoming = triggers.entries.filter { it.value > now && it.value < end }.sortedBy { it.value }
        val selected = upcoming.take(LIMIT)
        val midnight = today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val renewAt = if (upcoming.size > LIMIT) minOf(midnight, selected.first().value + 1_000) else midnight
        return Selection(selected.mapTo(linkedSetOf()) { it.key }, renewAt)
    }
}
