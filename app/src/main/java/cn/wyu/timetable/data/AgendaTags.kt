package cn.wyu.timetable.data

/** 库标签与本次待确认的选择分开，取消勾选不等于移除实际引用。 */
internal object AgendaTags {
    const val DEFAULT = "日程"
    val BUILT_IN = listOf(DEFAULT, "课程", "考试", "缓考", "已缓考", "补考", "调课", "重修", "免听", "线上", "实验")
    private val exclusiveGroups = listOf(setOf(DEFAULT, "课程", "考试"), setOf("缓考", "已缓考", "补考"))

    fun unavailableReason(tag: String, selected: List<String>): String? {
        if (tag in selected) return null // 已保存的旧组合仍可逐项取消，不悄悄丢失标签。
        val group = exclusiveGroups.firstOrNull { tag in it } ?: return null
        return selected.firstOrNull { it in group }?.let { "不能与「$it」同时选择" }
    }

    fun toggle(selected: List<String>, tag: String): List<String> = when {
        tag in selected -> selected.filterNot { it == tag }
        unavailableReason(tag, selected) != null -> selected
        else -> selected + tag
    }

    fun initialSelection(existing: ManualAgenda?): List<String> = existing?.tags ?: listOf(DEFAULT)

    fun usage(tasks: List<ManualAgenda>): Map<String, Int> = tasks.flatMap { it.tags.distinct() }
        .groupingBy { it }.eachCount()

    fun library(saved: List<String>, usage: Map<String, Int>, formTags: List<String>): List<String> =
        (BUILT_IN + saved + usage.keys + formTags).filter { it.isNotBlank() }.distinct()

    fun canDelete(tag: String, usage: Map<String, Int>, selected: List<String>,
        formTags: List<String> = emptyList()): Boolean =
        tag !in BUILT_IN && usage.getOrDefault(tag, 0) == 0 && tag !in selected && tag !in formTags
}
