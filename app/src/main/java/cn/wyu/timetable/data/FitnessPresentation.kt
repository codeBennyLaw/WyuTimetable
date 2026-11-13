package cn.wyu.timetable.data

import cn.wyu.timetable.net.FitnessRecord

internal data class FitnessMetric(val name: String, val value: String, val details: String)
internal data class FitnessCardContent(val title: String, val total: String, val totalCaption: String,
    val grade: String, val measurements: List<FitnessMetric>, val projects: List<FitnessMetric>, val notes: String)

/** 仅重排教务原始项目和值，不推测单位、分数换算或评级标准。 */
internal object FitnessPresentation {
    fun of(record: FitnessRecord): FitnessCardContent {
        val total = listOf("标准总分", "总成绩", "总分", "总评成绩").firstNotNullOfOrNull { name -> record.fields.firstOrNull { it.first == name } }
        val grade = record.fields.firstOrNull { (name, _) ->
            name in listOf("等级", "总等级", "总评等级", "总评", "综合评价") ||
                Regex("(?:总分|总评|总成绩).*(?:等级|评价|评定)").containsMatchIn(name)
        }
        val notes = record.fields.filter { it.first.contains("学年") || it.first.contains("学期") ||
            it.first.contains("日期") || it.first.contains("标志") || it.first.contains("备注") }
        val excluded = (notes + listOfNotNull(total, grade)).toSet()
        val suffixes = listOf("标准分", "评分", "得分", "等级", "成绩")
        val grouped = record.fields.filter { it !in excluded }.groupBy { (name, _) ->
            suffixes.firstOrNull { name.endsWith(it) }?.let { name.removeSuffix(it) }?.ifBlank { name } ?: name
        }.map { (name, fields) ->
            val scores = fields.filter { it.first.endsWith("评分") || it.first.endsWith("得分") || it.first.endsWith("标准分") || it.first.endsWith("等级") }
            val values = fields.filter { it !in scores }
            FitnessMetric(name, values.joinToString(" / ") { it.second }.ifBlank { "—" },
                scores.joinToString(" · ") { "${it.first.removePrefix(name)} ${it.second}" })
        }
        val basics = setOf("身高", "体重", "BMI", "体重指数")
        val term = Regex("(20\\d{2})-(20\\d{2})-([12])").matchEntire(record.title)
        val title = term?.let { "${it.groupValues[1]}-${it.groupValues[2]}学年第${if (it.groupValues[3] == "1") "一" else "二"}学期" } ?: record.title
        return FitnessCardContent(title, total?.second ?: "—", total?.first ?: "总成绩未提供", grade?.second.orEmpty(),
            grouped.filter { it.name in basics }, grouped.filter { it.name !in basics },
            notes.filter { it.second != record.title }.joinToString(" · ") { "${it.first} ${it.second}" })
    }
}
