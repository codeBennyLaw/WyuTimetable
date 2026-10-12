package cn.wyu.timetable.data

/** 每项日程对同一个标签只计一次；当前表单选中的标签也不能从标签库删除。 */
internal object AgendaTags {
    fun usage(tasks: List<ManualAgenda>): Map<String, Int> = tasks.flatMap { it.tags.distinct() }
        .groupingBy { it }.eachCount()

    fun canDelete(tag: String, usage: Map<String, Int>, selected: List<String>): Boolean =
        usage.getOrDefault(tag, 0) == 0 && tag !in selected
}
