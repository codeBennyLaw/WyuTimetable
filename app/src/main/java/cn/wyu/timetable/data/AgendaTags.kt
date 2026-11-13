package cn.wyu.timetable.data

/** 库标签与本次待确认的选择分开，取消勾选不等于移除实际引用。 */
internal object AgendaTags {
    const val DEFAULT = "日程"
    val BUILT_IN = listOf(DEFAULT, "课程", "考试", "缓考", "已缓考", "补考", "调课", "重修", "免听", "线上", "实验")
    private val courseAttributes = setOf("调课", "重修", "免听", "实验")
    private val courseTags = courseAttributes + "课程"
    private val examStates = setOf("缓考", "已缓考", "补考")
    private val examTags = examStates + "考试"

    private fun exclusive(first: String, second: String): Boolean {
        if (first == second || first !in BUILT_IN || second !in BUILT_IN) return false
        // “日程”是通用类型；课程属性与考试状态分属不同类别。
        // 考试可搭配一种考试状态；“线上”也适用于考试，自建标签不参与互斥。
        return first == DEFAULT || second == DEFAULT ||
            first in courseTags && second in examTags || first in examTags && second in courseTags ||
            first in examStates && second in examStates
    }

    fun unavailableReason(tag: String, selected: List<String>): String? {
        if (tag in selected) return null // 已保存的旧组合仍可逐项取消，不悄悄丢失标签。
        return selected.firstOrNull { exclusive(tag, it) }?.let { "不能与「$it」同时选择" }
    }

    /** 与禁选使用同一规则；旧数据保持可见、可取消，但不能直接确认冲突组合。 */
    fun validationError(selected: List<String>): String? {
        val builtIns = selected.filter { it in BUILT_IN }.distinct()
        for (index in builtIns.indices) for (other in index + 1 until builtIns.size) {
            val first = builtIns[index]
            val second = builtIns[other]
            if (exclusive(first, second)) return "「$first」与「$second」不能同时选择，请取消其中一个"
        }
        return null
    }

    fun toggle(selected: List<String>, tag: String): List<String> = when {
        // 状态属于考试：取消父标签时一起移除，取消状态则仍保留考试。
        tag == "考试" && tag in selected -> selected.filterNot { it == "考试" || it in examStates }
        tag == "课程" && tag in selected -> selected.filterNot { it == "课程" || it in courseAttributes }
        tag in selected -> selected.filterNot { it == tag }
        unavailableReason(tag, selected) != null -> selected
        tag in examStates -> (selected + listOf("考试", tag)).distinct()
        tag in courseAttributes -> (selected + listOf("课程", tag)).distinct()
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
