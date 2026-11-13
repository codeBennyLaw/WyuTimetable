package cn.wyu.timetable.data

import java.math.BigDecimal

/** 只规范有明确分秒标记的原始成绩；不把无单位数字猜成秒数或小数分钟。 */
internal object FitnessDuration {
    private val separated = Regex("(\\d+)\\s*[:：'′’]\\s*(\\d{1,2}(?:\\.\\d+)?)\\s*(?:[\"″”]|''|′′)?")
    private val chinese = Regex("(\\d+)\\s*(?:分钟|分)\\s*(\\d{1,2}(?:\\.\\d+)?)\\s*秒")
    private val secondsOnly = Regex("(\\d+(?:\\.\\d+)?)\\s*(?:秒|s)", RegexOption.IGNORE_CASE)
    private val project = Regex("(?:1000|800)\\s*(?:米|m|ｍ)|长跑", RegexOption.IGNORE_CASE)
    private val rating = Regex("(?:标准分|评分|得分|等级)$")

    fun format(projectName: String, raw: String): String {
        if (!project.containsMatchIn(projectName) || rating.containsMatchIn(projectName)) return raw
        val value = raw.trim()
        val parts = separated.matchEntire(value) ?: chinese.matchEntire(value)
        if (parts != null) {
            val minutes = parts.groupValues[1].toIntOrNull() ?: return raw
            val seconds = parts.groupValues[2].toBigDecimalOrNull() ?: return raw
            if (seconds >= BigDecimal(60)) return raw
            return display(minutes, parts.groupValues[2])
        }
        val total = secondsOnly.matchEntire(value)?.groupValues?.get(1)?.toBigDecimalOrNull() ?: return raw
        val partsInSeconds = total.divideAndRemainder(BigDecimal(60))
        val minutes = runCatching { partsInSeconds[0].intValueExact() }.getOrNull() ?: return raw
        return display(minutes, partsInSeconds[1].toPlainString())
    }

    private fun display(minutes: Int, seconds: String): String {
        val integer = seconds.substringBefore('.').toInt().toString().padStart(2, '0')
        val fraction = if ('.' in seconds) ".${seconds.substringAfter('.')}" else ""
        return "${minutes.toString().padStart(2, '0')}'$integer$fraction″"
    }
}
