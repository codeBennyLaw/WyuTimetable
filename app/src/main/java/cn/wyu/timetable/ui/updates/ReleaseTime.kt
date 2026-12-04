package cn.wyu.timetable.ui.updates

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** 两处更新信息使用同一发布时间，按设备时区完整显示到秒。 */
internal object ReleaseTime {
    private val format = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

    fun format(instant: Instant?, zone: ZoneId = ZoneId.systemDefault()): String =
        instant?.atZone(zone)?.format(format) ?: "暂无"
}
