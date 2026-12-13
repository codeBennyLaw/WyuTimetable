package cn.wyu.timetable

import cn.wyu.timetable.data.AcademicRecordRow
import cn.wyu.timetable.data.AcademicRecordSearch
import cn.wyu.timetable.net.CreditRecord
import cn.wyu.timetable.data.Exam
import org.junit.Assert.*
import org.junit.Test

class AcademicSearchScopeTest {
    @Test fun examSearchMatchesNameAndLocationAcrossNormalizedKeywords() {
        val row = AcademicRecordRow("SQL 数据库", exam = Exam("1", "202601", "SQL 数据库", "期末",
            "2026-01-01", "09:00", "11:00", "实验楼 305", "08"))
        val search = AcademicRecordSearch(listOf(row))
        assertEquals(listOf(row), search.find(AcademicRecordSearch.keywords("ｓｑｌ　实验楼３０５")))
        assertTrue(search.find(listOf("08")).isEmpty())
        assertTrue(search.find(listOf("期末")).isEmpty())
    }

    @Test fun creditSearchOnlyMatchesProjectNameAndType() {
        val credit = CreditRecord("1", "社会实践", "拓展训练", "项目分类", "竞赛奖励", "1", "审核通过", "", "", "备注")
        val row = AcademicRecordRow(credit.title, credit = credit)
        val search = AcademicRecordSearch(listOf(row))
        assertEquals(listOf(row), search.find(AcademicRecordSearch.keywords("社会 拓展")))
        for (word in listOf("项目分类", "竞赛奖励", "审核通过", "已认定", "备注")) {
            assertTrue(word, search.find(listOf(word)).isEmpty())
        }
    }
}
