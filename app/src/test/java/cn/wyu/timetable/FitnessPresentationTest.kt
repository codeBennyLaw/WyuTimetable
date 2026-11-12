package cn.wyu.timetable

import cn.wyu.timetable.data.FitnessPresentation
import cn.wyu.timetable.net.FitnessRecord
import org.junit.Assert.*
import org.junit.Test

class FitnessPresentationTest {
    @Test fun groupsRawResultsScoresAndGradesWithoutInventingUnits() {
        val card = FitnessPresentation.of(FitnessRecord("2025-2026-1", listOf(
            "标准总分" to "95.3", "等级" to "优秀", "身高" to "169.2", "体重" to "60.8", "体重评分" to "100",
            "体重等级" to "正常", "肺活量" to "4873.0", "肺活量评分" to "90", "肺活量等级" to "良好")))
        assertEquals("2025-2026学年第一学期", card.title)
        assertEquals("95.3", card.total); assertEquals("优秀", card.grade)
        assertEquals("60.8", card.measurements.single { it.name == "体重" }.value)
        assertEquals("评分 100 · 等级 正常", card.measurements.single { it.name == "体重" }.details)
        assertEquals("4873.0", card.projects.single().value)
        assertEquals("评分 90 · 等级 良好", card.projects.single().details)
    }

    @Test fun zeroAndUnknownProjectsRemainOriginalAndMissingTotalsAreNotAssumedPending() {
        val card = FitnessPresentation.of(FitnessRecord("旧体测", listOf("新增项目成绩" to "0", "新增项目得分" to "0", "未知字段" to "原始文字")))
        assertEquals("—", card.total); assertEquals("总成绩未提供", card.totalCaption); assertEquals("", card.grade)
        assertEquals("0", card.projects.single { it.name == "新增项目" }.value)
        assertEquals("原始文字", card.projects.single { it.name == "未知字段" }.value)
    }

    @Test fun preservesDatesAndNotesWithoutRepeatingTheSemesterLine() {
        val card = FitnessPresentation.of(FitnessRecord("2025-2026-2", listOf("学年学期" to "2025-2026-2", "测试日期" to "2026-04-08",
            "备注" to "补测", "50米跑成绩" to "7.0", "50米跑评分" to "90")))
        assertEquals("2025-2026学年第二学期", card.title)
        assertTrue(card.notes.contains("2026-04-08")); assertTrue(card.notes.contains("补测"))
        assertFalse(card.notes.contains("学年学期")); assertEquals("50米跑", card.projects.single().name)
    }
}
