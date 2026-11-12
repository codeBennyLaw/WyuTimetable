package cn.wyu.timetable

import cn.wyu.timetable.data.GradePresentation
import cn.wyu.timetable.data.GradeSort
import cn.wyu.timetable.net.GradeRecord
import org.junit.Assert.*
import org.junit.Test

class GradePresentationTest {
    private fun grade(name: String, score: String, pending: Boolean = false) =
        GradeRecord(name, "202601", name, score, "2", "", "", pending)

    @Test fun zeroIsARealScoreAndUnknownOrUnevaluatedAlwaysFollowKnownScores() {
        val data = listOf(grade("待公布", ""), grade("零分", "0"), grade("高分", "98.5"), grade("未评教", "0", true))
        assertEquals(listOf("98.5", "0"), GradePresentation.sorted(data, GradeSort.SCORE_DESC).take(2).map { it.score })
        assertEquals(listOf("0", "98.5"), GradePresentation.sorted(data, GradeSort.SCORE_ASC).take(2).map { it.score })
        assertEquals(data.filter { it.name in setOf("待公布", "未评教") }.toSet(), GradePresentation.sorted(data, GradeSort.SCORE_ASC).takeLast(2).toSet())
    }

    @Test fun chineseNamesReverseWithoutChangingScoresAndQualitativeScoresStayOriginal() {
        val data = listOf(grade("张三", "优秀"), grade("李四", "85"), grade("王五", "不及格"))
        assertEquals(listOf("李四", "王五", "张三"), GradePresentation.sorted(data, GradeSort.NAME_ASC).map { it.name })
        assertEquals(listOf("张三", "王五", "李四"), GradePresentation.sorted(data, GradeSort.NAME_DESC).map { it.name })
        assertEquals(listOf("优秀", "85", "不及格"), GradePresentation.sorted(data, GradeSort.SCORE_DESC).map { it.score })
    }

    @Test fun equalScoresHaveDeterministicNamesAndInvalidNumbersAreNotPublishedScores() {
        val data = listOf(grade("张三", "80"), grade("李四", "80"))
        assertEquals(listOf("李四", "张三"), GradePresentation.sorted(data, GradeSort.SCORE_DESC).map { it.name })
        assertNull(GradePresentation.score(grade("无效", "NaN")))
        assertNull(GradePresentation.score(grade("无效", "Infinity")))
    }
}
