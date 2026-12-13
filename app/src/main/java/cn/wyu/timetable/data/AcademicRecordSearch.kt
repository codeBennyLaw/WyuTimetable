package cn.wyu.timetable.data

import java.text.Normalizer
import java.util.Locale

/** 缓存当前快照的检索字段，多个关键词可以命中同一张卡片上的不同字段。 */
internal class AcademicRecordSearch(rows: List<AcademicRecordRow>) {
    private data class Entry(val row: AcademicRecordRow, val fields: List<String>)

    private val entries = rows.map { row ->
        val fields = row.credit?.let { credit ->
            listOf(credit.title, credit.type)
        } ?: listOfNotNull(row.title, row.exam?.location)
        Entry(row, fields.filter(String::isNotBlank).map { spaces.replace(normalize(it), "") }.distinct())
    }

    fun find(keywords: List<String>): List<AcademicRecordRow> =
        entries.mapNotNull { entry ->
            entry.row.takeIf { keywords.all { word -> entry.fields.any { it.contains(word) } } }
        }

    companion object {
        private val spaces = Regex("[\\s\\p{Z}]+")

        fun keywords(query: String): List<String> =
            normalize(query).split(spaces).filter(String::isNotEmpty).distinct()

        private fun normalize(value: String) =
            Normalizer.normalize(value, Normalizer.Form.NFKC).lowercase(Locale.ROOT)
    }
}
