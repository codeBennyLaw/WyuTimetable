package cn.wyu.timetable.data

/** 库标签与本次待确认的选择分开，取消勾选不等于移除实际引用。 */
internal object AgendaTags {
    const val DEFAULT = "日程"
    val BUILT_IN = listOf(DEFAULT, "课程", "考试", "缓考", "已缓考", "补考", "调课", "重修", "免听", "线上", "实验")

    fun initialSelection(existing: ManualAgenda?): List<String> = existing?.tags ?: listOf(DEFAULT)

    fun usage(tasks: List<ManualAgenda>): Map<String, Int> = tasks.flatMap { it.tags.distinct() }
        .groupingBy { it }.eachCount()

    fun library(saved: List<String>, usage: Map<String, Int>, formTags: List<String>): List<String> =
        (BUILT_IN + saved + usage.keys + formTags).filter { it.isNotBlank() }.distinct()

    fun canDelete(tag: String, usage: Map<String, Int>, selected: List<String>,
        formTags: List<String> = emptyList()): Boolean =
        tag !in BUILT_IN && usage.getOrDefault(tag, 0) == 0 && tag !in selected && tag !in formTags
}
