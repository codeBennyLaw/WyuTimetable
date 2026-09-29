package cn.wyu.timetable

import cn.wyu.timetable.net.BulkCourse
import cn.wyu.timetable.net.HttpEngine
import cn.wyu.timetable.net.TaskMetadata
import cn.wyu.timetable.net.withTask
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskMetadataTest {
    private fun row(task: String, group: String, selection: String) = JSONObject()
        .put("kcrwdm", task).put("jxbdm", group).put("xzfsmc", selection)

    private fun course(task: String, group: String, retake: Boolean = false) =
        BulkCourse(1, 1, 2, "同名课", "", "", "08:00", "09:40", setOf(1),
            JSONObject().put("kcrwdm", task).put("jxbdm", group).toString(), isRetake = retake)

    private fun decode(vararg rows: JSONObject) = TaskMetadata.decode(
        JSONObject().put("rows", JSONArray().apply { rows.forEach { put(it) } }).toString(), "202601")

    @Test fun selectionMethodDecidesRetakeAndClassMatchesBothIds() {
        val tasks = decode(row("123", "A", "重修报名")
            .put("kcdlmc", "专业课").put("khfsmc", "考试").put("xdfsmc", "必修"),
            row("123", "B", "预置").put("xdfsmc", "重修"))
        val retake = course("123", "A").withTask(tasks)
        assertTrue(retake.isRetake)
        assertEquals("专业课", retake.courseType)
        assertEquals("考试", retake.assessmentMethod)
        assertFalse(course("123", "B", true).withTask(tasks).isRetake)
        assertEquals(course("123", "C"), course("123", "C").withTask(tasks))
        assertEquals(course("else", "A"), course("else", "A").withTask(tasks))
    }

    @Test fun missingMetadataDoesNotEraseExistingValuesAndUnknownSelectionDoesNotClearRetake() {
        val tasks = decode(row("123", "A", "").put("kcdlmc", "").put("khfsmc", ""))
        val original = course("123", "A", true).copy(courseType = "原大类", assessmentMethod = "原考核")
        assertEquals(original, original.withTask(tasks))
        val nullValue = decode(row("456", "A", "").put("xzfsmc", JSONObject.NULL)
            .put("kcdlmc", JSONObject.NULL).put("khfsmc", JSONObject.NULL))
        assertEquals(course("456", "A", true), course("456", "A", true).withTask(nullValue))
    }

    @Test fun conflictingTaskOrSemesterCannotSilentlyAttachToOtherCourse() {
        assertEquals(emptyMap<Pair<String, String>, TaskMetadata>(),
            decode(row("123", "A", "预置"), row("123", "A", "重修报名")))
        assertThrows(IllegalArgumentException::class.java) {
            decode(row("123", "A", "重修报名").put("xnxqdm", "202502"))
        }
    }

    @Test fun sessionExpiryAndMalformedResponseAreNotTreatedAsEmptyResults() {
        assertThrows(HttpEngine.SessionExpired::class.java) {
            TaskMetadata.decode("{\"code\":-401}", "202601")
        }
        assertThrows(IllegalArgumentException::class.java) {
            TaskMetadata.decode("{\"code\":0}", "202601")
        }
    }
}
