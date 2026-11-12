package cn.wyu.timetable

import cn.wyu.timetable.net.AcademicContent
import cn.wyu.timetable.net.CookieJar
import cn.wyu.timetable.net.HttpEngine
import org.junit.Assert.*
import org.junit.Test

class AcademicContentTest {
    @Test fun keepsZeroAndTextScoresAndUnknownScoresDistinct() {
        val rows = AcademicContent.grades("""{"total":3,"rows":[
            {"kcmc":"甲","xnxqdm":"202601","zcj":0,"xf":2},
            {"kcmc":"乙","xnxqdm":"202502","zcj":"优秀"},
            {"kcmc":"丙","xnxqdm":"202601","zcj":null,"wpj":1}]}""")
        assertEquals(listOf("0", "优秀", ""), rows.map { it.score })
        assertTrue(rows.last().pendingEvaluation)
        assertEquals(2, rows.map { it.semester }.distinct().size)
    }

    @Test fun rejectsErrorAndIncompleteSnapshots() {
        listOf("""{"code":500,"total":0,"rows":[]}""", """{"rows":[]}""",
            """{"total":2,"rows":[{"kcmc":"甲"}]}""", """{"total":1,"rows":[null]}""").forEach { body ->
            assertTrue(runCatching { AcademicContent.grades(body) }.isFailure)
        }
        assertTrue(AcademicContent.grades("""{"total":0,"rows":[]}""").isEmpty())
    }

    @Test fun aggregatesPagesButRejectsChangingTotalsAndPrematureEmptyPages() {
        val client = AcademicReadClient(HttpEngine(CookieJar()))
        val merged = client.pages { n -> if (n == 1) """{"total":2,"rows":[{"kcmc":"甲"}]}"""
            else """{"total":2,"rows":[{"kcmc":"乙"}]}""" }
        assertEquals(2, AcademicContent.grades(merged).size)
        assertTrue(runCatching { client.pages { n -> if (n == 1) """{"total":2,"rows":[{}]}"""
            else """{"total":3,"rows":[]}""" } }.isFailure)
        assertTrue(runCatching { client.pages { """{"total":2,"rows":[]}""" } }.isFailure)
        assertTrue(runCatching { client.pages { """{"total":2,"rows":[{"kcmc":"重复页"}]}""" } }.isFailure)
    }

    @Test fun usesFitnessColumnLabelsWithoutDisplayingIdentityFields() {
        val columns = AcademicContent.fitnessColumns("""<table><tr><th data-options="field:'p50'">50米跑成绩</th>
            <th field="xh">学号</th></tr></table><script>var cols=[{field:'bmi',title:'体重指数'}]</script>""")
        val record = AcademicContent.fitness("""{"total":1,"rows":[{"p50":"7.8","bmi":"20.3","xh":"private"}]}""", columns).single()
        assertTrue(record.fields.contains("50米跑成绩" to "7.8"))
        assertTrue(record.fields.contains("体重指数" to "20.3"))
        assertFalse(record.fields.any { it.second == "private" })
    }

    @Test fun discoversCalendarOnlyInsideTrustedPortalMenu() {
        assertEquals("https://jxgl.wyu.edu.cn/new/xlxx/show.page", AcademicContent.calendarUrl(
            """[{"text":"教学日历 / 校历","attributes":{"url":"new/xlxx/show.page"}}]"""))
        assertEquals("https://jxgl.wyu.edu.cn/new/xlxx/show.page", AcademicContent.calendarUrl(
            """{"code":0,"data":[{"text":"信息查询","children":[{"text":"教学日历","url":""},
                {"text":"校历","url":"/new/xlxx/show.page"}]}]}"""))
        listOf("https://evil.test/a", "javascript:alert(1)", "https://jxgl.wyu.edu.cn@evil.test/new/xl").forEach {
            assertTrue(runCatching { AcademicContent.calendarUrl("""[{"text":"校历","url":"$it"}]""") }.isFailure)
        }
    }
}
