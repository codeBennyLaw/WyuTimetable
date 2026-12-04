package cn.wyu.timetable

import cn.wyu.timetable.data.FitnessPresentation
import cn.wyu.timetable.net.AcademicContent
import cn.wyu.timetable.net.FitnessRecord
import org.junit.Assert.*
import org.junit.Test

class FitnessPresentationTest {
    @Test fun ordersMixedYearAndSemesterCardsChronologically() {
        val records = AcademicContent.fitness("""{"total":3,"rows":[
            {"xnxqmc":"2025-2026学年第一学期","bzzf":85},
            {"xnmc":"2024-2025","bzzf":80},
            {"xnmc":"2025-2026","bzzf":87}]}
        """.trimIndent(), emptyMap())

        val titles = FitnessPresentation.sorted(records).map { FitnessPresentation.of(it).title }

        assertEquals(listOf("2024-2025", "2025-2026学年第一学期", "2025-2026"), titles)
    }

    @Test fun usesSemesterMetadataAndTestDateWhenTitlesAreIncomplete() {
        val records = AcademicContent.fitness("""{"total":5,"rows":[
            {"xnmc":"2025-2026","xnxqdm":"202502","tcrq":"2026-04-08","bzzf":90},
            {"xnxqmc":"2025-2026-1","tcrq":"2025-11-10","bzzf":83},
            {"bzzf":70},
            {"xnxqmc":"2025-2026学年第一学期","tcrq":"2025-10-12","bzzf":82},
            {"xnxqmc":"2025-2026-2","tcrq":"2026-05-01","bzzf":91}]}
        """.trimIndent(), emptyMap())

        val scores = FitnessPresentation.sorted(records).map { FitnessPresentation.of(it).total }

        assertEquals(listOf("82", "83", "90", "91", "70"), scores)
    }

    @Test fun splitsSchoolIndoorAndOutdoorProjectsWithoutDroppingUnknownFields() {
        val card = FitnessPresentation.of(FitnessRecord("体测样例", listOf(
            "身高" to "172", "BMI" to "20.3", "肺活量" to "4200", "立定跳远" to "220", "坐位体前屈" to "15",
            "50米跑" to "7.2", "1000/800米跑成绩" to "4:08", "引体向上" to "10", "仰卧起坐" to "40", "额外字段" to "原值")))
        assertEquals(listOf("身高", "BMI", "肺活量", "立定跳远", "坐位体前屈"), card.indoor.map { it.name })
        assertEquals(listOf("50米跑", "1000/800米跑", "引体向上", "仰卧起坐"), card.outdoor.map { it.name })
        assertTrue(card.notes.contains("额外字段 原值"))
    }
    @Test fun groupsRawResultsScoresAndGradesWithoutInventingUnits() {
        val card = FitnessPresentation.of(FitnessRecord("2025-2026-1", listOf(
            "标准总分" to "95.3", "等级" to "优秀", "身高" to "169.2", "体重" to "60.8", "体重评分" to "100",
            "体重等级" to "正常", "肺活量" to "4873.0", "肺活量评分" to "90", "肺活量等级" to "良好")))
        assertEquals("2025-2026学年第一学期", card.title)
        assertEquals("95.3", card.total); assertEquals("优秀", card.grade)
        assertEquals("60.8", card.indoor.single { it.name == "体重" }.value)
        assertEquals("评分 100 · 等级 正常", card.indoor.single { it.name == "体重" }.details)
        assertEquals("4873.0", card.indoor.single { it.name == "肺活量" }.value)
        assertEquals("评分 90 · 等级 良好", card.indoor.single { it.name == "肺活量" }.details)
    }

    @Test fun pairsTheDisplayedTotalWithItsOwnGradeAndKeepsAlternativesInNotes() {
        val record = FitnessRecord("体测", listOf("等级" to "及格", "总分" to "73", "总分等级" to "及格",
            "标准总分" to "95", "标准总分等级" to "1", "标准总分等级" to "优秀"))
        val card = FitnessPresentation.of(record)
        assertEquals("标准总分", card.totalCaption)
        assertEquals("95", card.total)
        assertEquals("优秀", card.grade)
        assertTrue(card.notes.contains("总分 73"))
        assertTrue(card.notes.contains("总分等级 及格"))
    }

    @Test fun doesNotUseAnotherTotalsGradeWhenThePrimaryGradeIsMissing() {
        val record = FitnessRecord("体测", listOf("标准总分" to "95", "总评成绩" to "78", "总评等级" to "及格"))
        val card = FitnessPresentation.of(record)
        assertEquals("95", card.total)
        assertEquals("", card.grade)
        assertTrue(card.notes.contains("总评等级 及格"))
        assertEquals("良好", FitnessPresentation.of(FitnessRecord("旧体测", listOf("总成绩" to "81", "总评等级" to "良好"))).grade)
    }

    @Test fun zeroAndUnknownProjectsRemainOriginalAndMissingTotalsAreNotAssumedPending() {
        val card = FitnessPresentation.of(FitnessRecord("旧体测", listOf("新增项目成绩" to "0", "新增项目得分" to "0", "未知字段" to "原始文字")))
        assertEquals("—", card.total); assertEquals("总成绩未提供", card.totalCaption); assertEquals("", card.grade)
        assertTrue(card.notes.contains("新增项目 0"))
        assertTrue(card.notes.contains("未知字段 原始文字"))
    }

    @Test fun preservesDatesAndNotesWithoutRepeatingTheSemesterLine() {
        val card = FitnessPresentation.of(FitnessRecord("2025-2026-2", listOf("学年学期" to "2025-2026-2", "测试日期" to "2026-04-08",
            "备注" to "补测", "50米跑成绩" to "7.0", "50米跑评分" to "90")))
        assertEquals("2025-2026学年第二学期", card.title)
        assertTrue(card.notes.contains("2026-04-08")); assertTrue(card.notes.contains("补测"))
        assertFalse(card.notes.contains("学年学期")); assertEquals("50米跑", card.outdoor.single().name)
    }
}
