package cn.wyu.timetable.net

import java.time.LocalDate

/** 查找学生可用的学期课表。 */
object SemesterDiscovery {
    data class Option(val code: String, val label: String)

    /** 解析课表页面中的学期选项。 */
    fun parseOptions(html: String): List<Option> {
        val optionRegex = Regex("(?is)<option\\b[^>]*\\bvalue\\s*=\\s*['\"]?(20\\d{4})(?=['\"\\s>])[^>]*>(.*?)</option>")
        fun optionsIn(markup: String): List<Option> = optionRegex.findAll(markup)
                .map { Option(it.groupValues[1], it.groupValues[2].replace(Regex("<[^>]+>"), "").trim()) }
                .distinctBy { it.code }
                .toList()
        val selects = Regex("(?is)<select\\b([^>]*)>(.*?)</select>").findAll(html).toList()
        val semesterSelector = Regex("(?i)\\b(?:name|id)\\s*=\\s*(['\"]?)xnxqdm\\1(?=\\s|$)")
        val semesterSelects = selects.filter { semesterSelector.containsMatchIn(it.groupValues[1]) }
        if (semesterSelects.isNotEmpty()) {
            return semesterSelects.flatMap { optionsIn(it.groupValues[2]) }.distinctBy { it.code }
        }
        // 兼容未标记选择器的旧页面和 select 外的选项。
        return optionsIn(html)
    }

/** 页面结构变化时使用的备用名称。 */
    fun synthesizeLabel(code: String): String {
        val year = code.take(4).toIntOrNull() ?: return code
        return when (code.takeLast(2)) {
            "01" -> "$year-${year + 1}学年第一学期"
            "02" -> "$year-${year + 1}学年第二学期"
            "03" -> "$year-${year + 1}学年夏季学期"
            else -> code
        }
    }

/** 将门户的学期编码转换为可读文本。 */
    fun prettifyLabel(raw: String, code: String): String {
        val label = raw.trim()
        if (label.contains("夏季") || label.contains("暑期")) return label
        val match = Regex("(\\d{4})-(\\d{4})-0?([123])(?!\\d)").find(label)
            ?: return label.ifBlank { synthesizeLabel(code) }
        val term = when (match.groupValues[3]) {
            "1" -> "第一学期"
            "2" -> "第二学期"
            else -> "夏季学期"
        }
        return "${match.groupValues[1]}-${match.groupValues[2]}学年$term"
    }

    /** 查询入学学年起至当前学期的课表，并补查门户列表遗漏的候选学期。 */
    internal fun loginTimetableOptions(
        username: String, today: LocalDate, options: List<Option>, cachedCodes: Collection<String>
    ): List<Option> {
        val enrollment = username.takeIf { it.length >= 4 && it.all { digit -> digit in '0'..'9' } }
            ?.substring(2, 4)?.toIntOrNull()?.plus(2000)?.takeIf { it <= today.year }
        val current = candidateCodes(today).first()
        val latest = if (today.monthValue == 7) current.take(4) + "03" else current
        val regular = if (enrollment == null) {
            if (options.isEmpty()) candidateCodes(today) else listOf(current)
        } else buildList {
            if (options.isEmpty() && enrollment > 2000) add("${enrollment - 1}03")
            for (year in enrollment..current.take(4).toInt()) {
                addAll(listOf("${year}01", "${year}02").filter { it <= latest })
                if (options.isEmpty() && "${year}03" <= latest) add("${year}03")
            }
        }
        val firstOrder = enrollment?.let { it * 10 + 2 }
        val lastOrder = timetableOrder(Option(latest, synthesizeLabel(latest)))
        val available = if (firstOrder == null) options else options.filter {
            timetableOrder(it) in firstOrder..lastOrder
        }
        val candidates = (available + (regular + cachedCodes).map { Option(it, synthesizeLabel(it)) })
            .distinctBy { it.code }.map { it.copy(label = prettifyLabel(it.label, it.code)) }
        if (enrollment == null) return candidates.sortedByDescending { timetableOrder(it) }
        val (preferred, earlier) = candidates.partition { timetableOrder(it) >= enrollment * 10 + 2 }
        return preferred.sortedBy { timetableOrder(it) } + earlier.sortedByDescending { timetableOrder(it) }
    }

    private fun timetableOrder(option: Option): Int {
        val year = option.code.take(4).toIntOrNull() ?: return 0
        val summer = option.code.endsWith("03") || option.label.contains("夏季") || option.label.contains("暑期")
        if (summer) {
            val summerYear = Regex("20\\d{2}").findAll(option.label).lastOrNull()?.value?.toInt() ?: (year + 1)
            return summerYear * 10 + 2
        }
        return if (option.code.endsWith("02")) (year + 1) * 10 + 1 else year * 10 + 3
    }

    /** 生成当前和最近学年的候选学期。 */
    fun candidateCodes(today: LocalDate): List<String> {
        val year = if (today.monthValue >= 8) today.year else today.year - 1
        val current = "$year${if (today.monthValue in 2..7) "02" else "01"}"
        val others = listOf(
            "$year" + "01", "$year" + "02",
            "${year - 1}01", "${year - 1}02",
            "${year - 2}01", "${year - 2}02"
        )
        return (listOf(current) + others).distinct()
    }
}
