package cn.wyu.timetable

import cn.wyu.timetable.data.AcademicRecordRow
import cn.wyu.timetable.data.ExamPresentation
import cn.wyu.timetable.ui.academic.AcademicListItem
import org.junit.Assert.*
import org.junit.Test

class AcademicListItemTest {
    @Test fun sameNamedRecordsCannotBecomeTheSearchControl() {
        val actual = AcademicRecordRow("检索已结束考试")
        val heading = AcademicRecordRow("已结束", section = ExamPresentation.Phase.COMPLETED)
        val items = AcademicListItem.project(listOf(heading, actual), true)
        assertEquals(AcademicListItem.Search, items[0])
        assertEquals(1, items.count { it === AcademicListItem.Search })
        assertSame(actual, (items.last() as AcademicListItem.Record).row)
    }

    @Test fun searchStaysBetweenUpcomingAndCompletedWithoutEnteringTheDomainRows() {
        val upcoming = AcademicRecordRow("待考", section = ExamPresentation.Phase.UPCOMING)
        val completed = AcademicRecordRow("已结束", section = ExamPresentation.Phase.COMPLETED)
        assertEquals(listOf(AcademicListItem.Record(upcoming), AcademicListItem.Search, AcademicListItem.Record(completed)),
            AcademicListItem.project(listOf(upcoming, completed), true))
        assertEquals(listOf(AcademicListItem.Record(upcoming), AcademicListItem.Search),
            AcademicListItem.project(listOf(upcoming), true))
        assertEquals(listOf(AcademicListItem.Search), AcademicListItem.project(emptyList(), true))
        assertEquals(listOf(AcademicListItem.Record(completed)), AcademicListItem.project(listOf(completed), false))
    }
}
