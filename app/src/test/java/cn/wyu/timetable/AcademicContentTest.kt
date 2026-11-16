package cn.wyu.timetable

import cn.wyu.timetable.net.AcademicReadClient

import cn.wyu.timetable.net.AcademicContent
import cn.wyu.timetable.net.CookieJar
import cn.wyu.timetable.net.HttpEngine
import org.junit.Assert.*
import org.junit.Test

class AcademicContentTest {
    @Test fun readsExplicitExamStateWithoutGuessingFromNumericCodesOrScores() {
        val grades = AcademicContent.grades("""{"total":4,"rows":[
            {"kcmc":"甲","ksxzmc":"已缓考","zcj":80},
            {"kcmc":"乙","zcj":"缓考"},
            {"kcmc":"丙","ksxzmc":"补考","zcj":60},
            {"kcmc":"丁","ksxzdm":"2","zcj":0}]}""")
        assertEquals(listOf("已缓考", "缓考", "补考", ""), grades.map { it.examTag })
        assertEquals(listOf(true, false, true, true), grades.map(cn.wyu.timetable.data.GradePresentation::isPublished))
        assertEquals("已缓考", cn.wyu.timetable.data.Exam("m", "202601", "甲", "已缓考", "", "", "").intrinsicTag)
    }

    @Test fun readsRunningResultPairedWithScoreColumnAndNestedFormatterTitles() {
        val columns = AcademicContent.fitnessColumns("""<script>var columns=[
            {field:'cpfs',title:'1000/800米跑评分',formatter:function(v,row){ if(v<60){return '待补测';} return v;}},
            {title:'标准总分等级',field:'bzzfdj',formatter:function(v){return '<span>'+v+'</span>';}}];</script>""")
        assertEquals("1000/800米跑评分", columns["cpfs"])
        assertEquals("标准总分等级", columns["bzzfdj"])
        val record = AcademicContent.fitness("""{"total":1,"rows":[{"cp":"4:08","cpfs":78,"bzzf":85,"bzzfdj":"良好"}]}""", columns).single()
        val card = cn.wyu.timetable.data.FitnessPresentation.of(record)
        assertEquals("85", card.total); assertEquals("良好", card.grade)
        val running = card.outdoor.single { it.name == "1000/800米跑" }
        assertEquals("04'08″", running.value); assertTrue(running.details.contains("78"))
    }

    @Test fun combinedRunningCaptionStillKeepsTheActualTimeBesideItsScore() {
        val record = AcademicContent.fitness("""{"total":1,"rows":[{"cp_cj":"3′58″","cp_score":90,"bzzfdj":"优秀"}]}""",
            mapOf("cp_score" to "1000/800米跑")).single()
        val card = cn.wyu.timetable.data.FitnessPresentation.of(record)
        assertEquals("优秀", card.grade)
        assertEquals("03'58″", card.outdoor.single().value)
        assertTrue(card.outdoor.single().details.contains("90"))
    }

    @Test fun runningUsesExplicitResultColumnInsteadOfCombiningBaseValueAndResultAliases() {
        val record = AcademicContent.fitness("""{"total":1,"rows":[{"cp":95,"cp_cj":"4:08","cpResult":"4:10","cpfs":78}]}""",
            mapOf("cpfs" to "1000/800米跑评分", "cp_cj" to "1000/800米跑成绩")).single()
        val running = cn.wyu.timetable.data.FitnessPresentation.of(record).outdoor.single()
        assertEquals("04'08″", running.value)
        assertEquals("评分 78", running.details)
        assertFalse(record.fields.any { it.second == "95" || it.second == "4:10" })
    }

    @Test fun sparseRowsUseOnlyTheirOwnResultAndNeverConvertAScoreIntoRunningTime() {
        val records = AcademicContent.fitness("""{"total":3,"rows":[
            {"cp_cj":"3′58″","cpfs":90},{"cp":"4:08","cpfs":78},{"cpfs":85}]}""",
            mapOf("cpfs" to "1000/800米跑评分"))
        assertEquals(listOf("03'58″", "04'08″", "—"), records.map {
            cn.wyu.timetable.data.FitnessPresentation.of(it).outdoor.single().value
        })
        assertTrue(records.last().fields.single().first.endsWith("评分"))
    }

    @Test fun portalRawRunningSecondsBecomeMinutesAndSecondsWhileScoresRemainSeparate() {
        val columns = mapOf("cpfs" to "1000/800米跑评分", "cpdj" to "1000/800米跑等级")
        val records = AcademicContent.fitness("""{"gender":"MALE","total":2,"rows":[
            {"cp":222,"cpfs":80,"cpdj":"良好"},{"cp":232,"cpfs":78,"cpdj":"及格"}]}""", columns)
        val running = records.map { cn.wyu.timetable.data.FitnessPresentation.of(it).outdoor.single() }
        assertEquals(listOf("03'42″", "03'52″"), running.map { it.value })
        assertEquals(listOf("1000米跑", "1000米跑"), running.map { it.name })
        assertEquals("评分 80 · 等级 良好", running.first().details)
        assertEquals("222", records.first().fields.single { it.first.endsWith("成绩") }.second)
    }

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
            <th field="xh">学号</th></tr></table><script>var cols=[{title:'体重指数',field:'bmi'}]</script>""")
        val record = AcademicContent.fitness("""{"total":1,"rows":[{"p50":"7.8","bmi":"20.3","xh":"private"}]}""", columns).single()
        assertTrue(record.fields.contains("50米跑成绩" to "7.8"))
        assertTrue(record.fields.contains("体重指数" to "20.3"))
        assertFalse(record.fields.any { it.second == "private" })
    }

}
