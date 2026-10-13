package cn.wyu.timetable.data

/** 只在同一天同一冲突组的原有位置内调整课程；其他日程的位置与顺序不变。 */
object AgendaConflictOrder {
    fun promote(rows: List<AgendaEvent>): List<AgendaEvent> {
        val result = rows.toMutableList()
        rows.indices.filter { rows[it].conflictGroup.isNotBlank() && rows[it].courseId != null }
            .groupBy { Triple(rows[it].date, rows[it].semester, rows[it].conflictGroup) }
            .values.forEach { indices ->
                val courses = indices.map(rows::get)
                val ordered = courses.filter { it.preferredInConflict } + courses.filterNot { it.preferredInConflict }
                indices.forEachIndexed { index, position -> result[position] = ordered[index] }
            }
        return result
    }
}
