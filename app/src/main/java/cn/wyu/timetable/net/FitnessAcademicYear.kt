package cn.wyu.timetable.net

import org.jsoup.Jsoup

/** 只读取明确的入学年份，不从学号或最早一条体测记录猜测年级。 */
internal object FitnessAcademicYear {
    fun year(value: String): Int? = Regex("(?<!\\d)((?:19|20)\\d{2})(?!\\d)").find(value)?.groupValues?.get(1)?.toIntOrNull()
        ?: Regex("((?:19|20)\\d{2})0[12]").matchEntire(value)?.groupValues?.get(1)?.toIntOrNull()

    fun studyYear(value: String): Int? {
        val normalized = value.trim().removeSuffix("年级")
        return when (normalized) {
            "1", "一", "大一", "大学一" -> 1
            "2", "二", "大二", "大学二" -> 2
            "3", "三", "大三", "大学三" -> 3
            "4", "四", "大四", "大学四" -> 4
            else -> null
        }
    }

    fun enrollmentFromProfile(html: String): Int? {
        val document = Jsoup.parse(html)
        val fields = listOf("rxnf", "rxnj", "rxnd", "rxrq")
        val values = fields.flatMap { name -> document.select("[name=$name], [id=$name]").mapNotNull { element ->
            val text = when (element.tagName()) {
                "select" -> element.select("option[selected]").firstOrNull()?.let { it.text().ifBlank { it.attr("value") } }.orEmpty()
                "input" -> element.attr("value")
                else -> element.text()
            }
            year(text)
        } } + document.select("th, td, label").filter { it.text().trim().trimEnd(':', '：') in setOf("入学年份", "入学年级", "入学日期") }
            .mapNotNull { label -> label.nextElementSibling()?.let { year(it.text().ifBlank { it.selectFirst("input")?.attr("value").orEmpty() }) } }
        return values.distinct().singleOrNull()
    }
}
