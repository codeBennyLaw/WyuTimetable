package cn.wyu.timetable.ui

import java.text.DateFormat
import java.util.Date

/** 与设置中的学期课表共用完整的最近成功刷新时间。 */
internal object RefreshTime {
    fun text(time: Long): String = if (time <= 0L) "" else
        "最近刷新 ${DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(time))}"
}
