package cn.wyu.timetable.data

private val keywordSeparator = Regex("\\s+")

/** 多个关键词可分别匹配同一张卡片上的不同字段。 */
internal fun List<AcademicRecordRow>.search(query: String): List<AcademicRecordRow> {
    if (query.isEmpty()) return this
    val keywords = query.split(keywordSeparator)
    return filter { row ->
        val fields = row.credit?.let { listOf(it.title, it.type, it.category) }
            ?: listOfNotNull(row.title, row.exam?.location)
        keywords.all { word -> fields.any { it.contains(word, ignoreCase = true) } }
    }
}
