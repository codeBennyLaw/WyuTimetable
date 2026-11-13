package cn.wyu.timetable

import cn.wyu.timetable.data.FitnessDuration
import org.junit.Assert.*
import org.junit.Test

class FitnessDurationTest {
    @Test fun explicitMinuteSecondNotationsShareTheRequestedDisplay() {
        listOf("03'42″", "3:42", "03：42", "3′42″", "3'42\"", "3分42秒", "3分钟42秒", " 03’42” ").forEach {
            assertEquals(it, "03'42″", FitnessDuration.format("1000/800米跑成绩", it))
        }
        assertEquals("03'04″", FitnessDuration.format("800米跑", "3:4"))
        assertEquals("00'00″", FitnessDuration.format("1000米跑", "0:00"))
    }

    @Test fun explicitSecondsConvertWithoutRoundingAwayFractionalPrecision() {
        assertEquals("03'42″", FitnessDuration.format("1000米跑成绩", "222秒"))
        assertEquals("03'42.50″", FitnessDuration.format("800米跑成绩", "222.50s"))
        assertEquals("03'42.5″", FitnessDuration.format("长跑", "3:42.5"))
    }

    @Test fun portalNumericSecondsMatchTheTimesObservedOnThePhone() {
        for (value in listOf("222", "222.0", "222.00")) assertEquals("03'42″", FitnessDuration.format("1000/800米跑成绩", value))
        assertEquals("03'52″", FitnessDuration.format("1000米跑成绩", "232"))
        assertEquals("03'42.5″", FitnessDuration.format("800米跑成绩", "222.5"))
        assertEquals("00'00″", FitnessDuration.format("长跑成绩", "0"))
        assertEquals("00'03.42″", FitnessDuration.format("长跑成绩", "3.42"))
    }

    @Test fun invalidTimesAndNonResultsKeepTheirOriginalText() {
        listOf("03'60″", "3:99", "03:42:00", "待补测", "", "—").forEach {
            assertEquals(it, FitnessDuration.format("1000米跑成绩", it))
        }
        for (name in listOf("1000米跑评分", "800米跑等级", "1000米跑标准分", "50米跑成绩", "备注")) {
            assertEquals("3:42", FitnessDuration.format(name, "3:42"))
            assertEquals("222", FitnessDuration.format(name, "222"))
        }
    }
}
