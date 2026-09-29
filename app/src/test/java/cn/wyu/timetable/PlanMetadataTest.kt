package cn.wyu.timetable

import cn.wyu.timetable.net.BulkCourse
import cn.wyu.timetable.net.PlanMetadata
import cn.wyu.timetable.net.withPlan
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class PlanMetadataTest {
    @Test fun plannedCourseMatchesCodeAndSemesterWithoutMarkingRetake() {
        val rows = JSONArray().put(JSONObject().put("xnxqdm1", "202601")
            .put("kcdm", "001").put("kcdlmc", "专业基础课").put("khfsmc", "考试"))
            .put(JSONObject().put("xnxqdm1", "202502")
                .put("kcdm", "002").put("kcdlmc", "别的学期"))
        val plan = PlanMetadata.decode(JSONObject().put("rows", rows).toString(), "202601")
        fun course(code: String) = BulkCourse(1, 1, 2, "同名", "", "", "08:15", "09:50", setOf(1),
            JSONObject().put("kcdm", code).toString())
        val matched = course("001").withPlan(plan)
        assertEquals("专业基础课", matched.courseType)
        assertEquals("考试", matched.assessmentMethod)
        assertEquals(false, matched.isRetake)
        assertEquals(course("002"), course("002").withPlan(plan))
    }

    @Test fun conflictingPlanDefinitionsAreIgnored() {
        val rows = JSONArray().put(JSONObject().put("xnxqdm1", "202601")
            .put("kcdm", "001").put("khfsmc", "考试"))
            .put(JSONObject().put("xnxqdm1", "202601")
                .put("kcdm", "001").put("khfsmc", "考查"))
        assertEquals(emptyMap<String, PlanMetadata>(),
            PlanMetadata.decode(JSONObject().put("rows", rows).toString(), "202601"))
    }
}
