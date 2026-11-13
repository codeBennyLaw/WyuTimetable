package cn.wyu.timetable

import cn.wyu.timetable.data.FitnessPresentation
import cn.wyu.timetable.net.AcademicContent
import cn.wyu.timetable.net.FitnessGender
import cn.wyu.timetable.net.FitnessRecord
import org.junit.Assert.*
import org.junit.Test

class FitnessGenderTest {
    @Test fun profileUsesTheSelectedGenderAndNeverAnUncheckedRadioOrAnUnselectedOption() {
        assertEquals(FitnessGender.FEMALE, FitnessGender.fromProfile("""<select name="xb"><option value="1">男</option><option selected value="2">女</option></select>"""))
        assertEquals(FitnessGender.MALE, FitnessGender.fromProfile("""<input type="radio" name="xb" value="2"><input type="radio" name="xb" value="1" checked>"""))
        assertEquals(FitnessGender.UNKNOWN, FitnessGender.fromProfile("""<select name="xb"><option value="1">男</option><option value="2">女</option></select>"""))
        assertEquals(FitnessGender.UNKNOWN, FitnessGender.fromProfile("""<input name="xm" value="男"><input name="sfzh" value="1">"""))
        assertEquals(FitnessGender.FEMALE, FitnessGender.fromProfile("""<input name="xb" type="hidden" value="2">"""))
    }

    @Test fun cachedProfileGenderTakesPriorityOverRowAndIdentityFieldsNeverEnterMetrics() {
        val record = AcademicContent.fitness("""{"gender":"FEMALE","total":1,"rows":[{"xb":1,"xm":"private","sg":170}]}""", emptyMap()).single()
        assertEquals(FitnessGender.FEMALE, record.gender)
        assertEquals(listOf("身高" to "170"), record.fields)
        val fallback = AcademicContent.fitness("""{"total":1,"rows":[{"xbmc":"女","sg":170}]}""", emptyMap()).single()
        assertEquals(FitnessGender.FEMALE, fallback.gender)
    }

    @Test fun maleAndFemaleCardsSelectTheCorrespondingCombinedProjectsAndHideTheOppositeProject() {
        val fields = listOf("1000/800米跑成绩" to "4:08", "1000/800米跑评分" to "78",
            "引体向上（男）/仰卧起坐（女）成绩" to "12", "引体向上（男）/仰卧起坐（女）评分" to "80",
            "800米跑等级" to "良好", "1000米跑等级" to "及格", "总分" to "85", "总分等级" to "良好")
        val male = FitnessPresentation.of(FitnessRecord("样例", fields, FitnessGender.MALE))
        val female = FitnessPresentation.of(FitnessRecord("样例", fields, FitnessGender.FEMALE))
        assertEquals(listOf("1000米跑", "引体向上"), male.outdoor.map { it.name })
        assertEquals(listOf("800米跑", "仰卧起坐"), female.outdoor.map { it.name })
        assertEquals("04'08″", male.outdoor.first().value)
        assertTrue(female.outdoor.first().details.contains("良好"))
        assertFalse(male.outdoor.first().details.contains("良好"))
        assertEquals("良好", male.grade); assertEquals("85", female.total)
    }

    @Test fun oldCacheWithUnknownGenderKeepsOriginalProjectsAndDoesNotGuessGenderFromResults() {
        val fields = listOf("1000/800米跑成绩" to "222", "引体向上/仰卧起坐" to "40")
        val record = FitnessRecord("旧记录", fields)
        assertEquals(fields, record.fields)
        assertEquals(fields.map { it.first }, FitnessPresentation.personalFields(record).map { it.first })
        assertEquals("03'42″", FitnessPresentation.of(record).outdoor.first().value)
        assertEquals("40", FitnessPresentation.of(record).outdoor.last().value)
    }

    @Test fun aGenderSpecificResultTakesPriorityOverTheCombinedProjectWithoutConcatenatingTimes() {
        val fields = listOf("1000/800米跑成绩" to "4:08", "1000米跑" to "3:58", "800米跑成绩" to "3:40",
            "引体向上/仰卧起坐成绩" to "40", "引体向上成绩" to "12", "仰卧起坐" to "42")
        val male = FitnessPresentation.of(FitnessRecord("样例", fields, FitnessGender.MALE))
        val female = FitnessPresentation.of(FitnessRecord("样例", fields, FitnessGender.FEMALE))
        assertEquals(listOf("03'58″", "12"), male.outdoor.map { it.value })
        assertEquals(listOf("03'40″", "42"), female.outdoor.map { it.value })
    }
}
