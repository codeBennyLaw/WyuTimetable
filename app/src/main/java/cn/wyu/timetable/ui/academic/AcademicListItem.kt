package cn.wyu.timetable.ui.academic

import cn.wyu.timetable.data.AcademicRecordRow
import cn.wyu.timetable.data.ExamPresentation

/** 检索入口属于列表布局，不伪装成课程或成绩；只把真实记录交给检索和排序。 */
internal sealed interface AcademicListItem {
    data class Record(val row: AcademicRecordRow) : AcademicListItem
    data object Search : AcademicListItem
    data class FitnessProject(val history: cn.wyu.timetable.data.FitnessProjectHistory) : AcademicListItem

    companion object {
        fun project(rows: List<AcademicRecordRow>, withSearch: Boolean): List<AcademicListItem> = buildList {
            val searchAt = if (withSearch) rows.indexOfFirst {
                it.section == ExamPresentation.Phase.COMPLETED
            }.let { if (it < 0) rows.size else it } else -1
            rows.forEachIndexed { index, row ->
                if (index == searchAt) add(Search)
                add(Record(row))
            }
            if (searchAt == rows.size) add(Search)
        }
    }
}
