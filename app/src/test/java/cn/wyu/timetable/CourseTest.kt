package cn.wyu.timetable

import org.junit.Assert.assertEquals
import org.junit.Test

class CourseTest {
    @Test
    fun jsonRoundTripKeepsCourseFields() {
        val original = Course(2, 3, 4, "数据结构", "张老师", "A101", "数据结构\n张老师\nA101",
            sourceId = 42L, conflictGroup = "conflict.v1.test", conflictCount = 2)
        val restored = Course.fromJson(original.toJson())
        assertEquals(original, restored)
    }
}
