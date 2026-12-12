package cn.wyu.timetable

import cn.wyu.timetable.data.GradeScoreEdits
import org.junit.Assert.*
import org.junit.Test

class GradeScoreEditsTest {
    @Test fun acceptsUnpublishedScoresNumbersAndGradeNames() {
        listOf("", "  ", "0", "100", "89.5", "优秀", "不及格", "通过").forEach {
            assertNull(it, GradeScoreEdits.validationError(it))
        }
        listOf("-1", "100.1", "NaN", "Infinity", "成绩", "--").forEach {
            assertNotNull(it, GradeScoreEdits.validationError(it))
        }
    }
}
