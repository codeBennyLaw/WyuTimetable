package cn.wyu.timetable.net

import java.time.LocalDate

/** 查找学生可用的学期课表。 */
object SemesterDiscovery {
    data class Option(val code: String, val label: String)

    /** 解析课表页面中的学期选项。 */
    fun parseOptions(html: String): List<Option> {
        val optionRegex = Regex("(?s)<option[^>]*value=['\"]?(20\\d{4})['\"]?[^>]*>(.*?)</option>")
        Regex("(?s)<select[^>]*>.*?</select>").findAll(html).forEach { select ->
            val options = optionRegex.findAll(select.value)
                .map { Option(it.groupValues[1], it.groupValues[2].replace(Regex("<[^>]+>"), "").trim()) }
                .toList()
            if (options.isNotEmpty()) return options.distinctBy { it.code }
        }
    // 部分页面会把选项渲染在 select 外。
        return optionRegex.findAll(html)
            .map { Option(it.groupValues[1], it.groupValues[2].replace(Regex("<[^>]+>"), "").trim()) }
            .distinctBy { it.code }
            .toList()
    }

/** 页面结构变化时使用的备用名称。 */
    fun synthesizeLabel(code: String): String {
        val year = code.take(4).toIntOrNull() ?: return code
        return if (code.endsWith("01")) "$year-${year + 1}学年第一学期" else "$year-${year + 1}学年第二学期"
    }

/** 将门户的学期编码转换为可读文本。 */
    fun prettifyLabel(raw: String, code: String): String {
        val match = Regex("(\\d{4})-(\\d{4})-(\\d)").find(raw.trim())
        return if (match != null) {
            val term = if (match.groupValues[3] == "1") "第一学期" else "第二学期"
            "${match.groupValues[1]}-${match.groupValues[2]}学年$term"
        } else raw.trim().ifBlank { synthesizeLabel(code) }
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
