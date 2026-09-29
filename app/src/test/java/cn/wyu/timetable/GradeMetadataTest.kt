package cn.wyu.timetable

import cn.wyu.timetable.net.BulkCourse
import cn.wyu.timetable.net.GradeMetadata
import cn.wyu.timetable.net.HttpEngine
import cn.wyu.timetable.net.withGrade
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class GradeMetadataTest {
    private fun course(task: String) = BulkCourse(1, 1, 2, "同名课程", "", "", "08:15", "09:50",
        setOf(1), JSONObject().put("kcrwdm", task).toString())

    @Test fun onlyMatchingTaskAndSemesterEnrichesCourse() {
        val rows = JSONArray()
            .put(JSONObject().put("xnxqdm", "202601").put("kcrwdm", "task-a")
                .put("kcdlmc", "专业基础课").put("ksxzmc", "重修考试").put("khfsmc", "考查"))
            .put(JSONObject().put("xnxqdm", "202502").put("kcrwdm", "task-b")
                .put("kcdlmc", "另一学期"))
        val metadata = GradeMetadata.decode(JSONObject().put("rows", rows).toString(), "202601")
        assertEquals("专业基础课", course("task-a").withGrade(metadata).courseType)
        assertEquals("考查", course("task-a").withGrade(metadata).assessmentMethod)
        assertEquals(true, course("task-a").withGrade(metadata).isRetake)
        assertEquals(course("task-b"), course("task-b").withGrade(metadata))
    }

    @Test fun codeOnlyAndMissingRecordsDoNotMakeUpAssessment() {
        val body = JSONObject().put("rows", JSONArray().put(JSONObject()
            .put("xnxqdm", "202601").put("kcrwdm", "a").put("khfsdm", "01"))).toString()
        val metadata = GradeMetadata.decode(body, "202601")
        assertEquals("", course("a").withGrade(metadata).assessmentMethod)
        assertEquals(false, course("a").withGrade(metadata).isRetake)
    }

    @Test fun sessionExpiryAndMalformedResponseAreNotEmptyGrades() {
        assertThrows(HttpEngine.SessionExpired::class.java) {
            GradeMetadata.decode("{\"code\":-401}", "202601")
        }
        assertThrows(IllegalArgumentException::class.java) {
            GradeMetadata.decode("{\"code\":0}", "202601")
        }
    }
}
