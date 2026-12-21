package cn.wyu.timetable.data

import cn.wyu.timetable.net.FitnessRecord

internal data class FitnessHistoryPeriod(val title: String, val date: String, val occurrence: Int)
internal data class FitnessHistoryEntry(val period: FitnessHistoryPeriod, val result: FitnessMetric?)
internal data class FitnessProjectHistory(val group: String, val name: String, val entries: List<FitnessHistoryEntry>) {
    val key: String get() = "$group:$name"
}

/** 按项目汇集完整历史；不同总分口径与男女生项目分别保留，缺测不补零。 */
internal object FitnessHistory {
    fun create(records: List<FitnessRecord>): List<FitnessProjectHistory> {
        val ordered = FitnessPresentation.sorted(records)
        val cards = ordered.map(FitnessPresentation::of)
        val occurrences = mutableMapOf<Pair<String, String>, Int>()
        val periods = ordered.mapIndexed { index, record ->
            val title = cards[index].title
            val date = record.fields.firstOrNull { it.first == "测试日期" }?.second.orEmpty()
            val key = title to date
            val occurrence = (occurrences[key] ?: 0) + 1
            occurrences[key] = occurrence
            FitnessHistoryPeriod(title, date, occurrence)
        }
        fun projects(group: String, metrics: List<List<FitnessMetric>>): List<FitnessProjectHistory> =
            metrics.flatten().map { it.name }.distinct().map { name ->
                FitnessProjectHistory(group, name, periods.mapIndexed { index, period ->
                    FitnessHistoryEntry(period, metrics[index].firstOrNull { it.name == name })
                })
            }
        val totals = cards.map { card -> buildList {
            if (card.total != "—") add(FitnessMetric(card.totalCaption, card.total, card.grade))
            else if (card.grade.isNotBlank()) add(FitnessMetric("总评等级", card.grade, ""))
        } }
        return projects("总评", totals) + projects("室内项目", cards.map { it.indoor }) +
            projects("室外项目", cards.map { it.outdoor }) + projects("其他项目", cards.map { it.extras })
    }
}
