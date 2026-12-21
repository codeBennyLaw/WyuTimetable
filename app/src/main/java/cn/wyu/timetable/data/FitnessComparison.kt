package cn.wyu.timetable.data

import cn.wyu.timetable.net.FitnessRecord

internal data class FitnessComparisonColumn(val title: String, val date: String, val occurrence: Int)
internal data class FitnessComparisonRow(val name: String, val results: List<FitnessMetric?>)
internal data class FitnessComparisonGroup(val title: String, val rows: List<FitnessComparisonRow>)
internal data class FitnessComparisonContent(val columns: List<FitnessComparisonColumn>, val groups: List<FitnessComparisonGroup>)

/** 项目为行、测试为列；总分口径与男女生项目沿用门户名称，不把缺测补成零分。 */
internal object FitnessComparison {
    fun create(records: List<FitnessRecord>): FitnessComparisonContent {
        val ordered = FitnessPresentation.sorted(records)
        val cards = ordered.map(FitnessPresentation::of)
        val occurrences = mutableMapOf<Pair<String, String>, Int>()
        val columns = ordered.mapIndexed { index, record ->
            val title = cards[index].title
            val date = record.fields.firstOrNull { it.first == "测试日期" }?.second.orEmpty()
            val key = title to date
            val occurrence = (occurrences[key] ?: 0) + 1
            occurrences[key] = occurrence
            FitnessComparisonColumn(title, date, occurrence)
        }
        fun group(title: String, metrics: List<List<FitnessMetric>>): FitnessComparisonGroup =
            FitnessComparisonGroup(title, metrics.flatten().map { it.name }.distinct().map { name ->
                FitnessComparisonRow(name, metrics.map { values -> values.firstOrNull { it.name == name } })
            })
        val totals = cards.map { card -> buildList {
            if (card.total != "—") add(FitnessMetric(card.totalCaption, card.total, card.grade))
            else if (card.grade.isNotBlank()) add(FitnessMetric("总评等级", card.grade, ""))
        } }
        return FitnessComparisonContent(columns, listOf(
            group("总评", totals), group("室内项目", cards.map { it.indoor }),
            group("室外项目", cards.map { it.outdoor })
        ).filter { it.rows.isNotEmpty() })
    }
}
