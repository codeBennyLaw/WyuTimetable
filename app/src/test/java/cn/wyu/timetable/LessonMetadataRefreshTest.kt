package cn.wyu.timetable

import cn.wyu.timetable.data.StoredCourse
import cn.wyu.timetable.net.TimetableParser
import cn.wyu.timetable.net.parseBulk
import cn.wyu.timetable.sync.CourseKeys
import cn.wyu.timetable.sync.PortalCourseExpansion
import cn.wyu.timetable.net.PortalWeekCalendar
import cn.wyu.timetable.sync.SyncMerger
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class LessonMetadataRefreshTest {
    private fun portal() = JSONObject().apply {
        put("xnxqdm","202601");put("kcrwdm","android-task");put("jxbdm","class-a")
        put("kcmc","Android开发技术");put("xq",5);put("zc","11");put("ps",3);put("pe",4)
        put("jcdm2","03,04");put("qssj","10:10");put("jssj","11:45")
        put("teaxm","余国雄");put("teaxms","司徒伟俊,余国雄")
        put("zdjxcdmc","北主楼401");put("jxcdmc","北主楼401,北主楼604")
    }
    @Test fun semesterAndWeekParsersBothPreferTheSpecificLessonFields() {
        val row=portal()
        val bulk=TimetableParser.parseBulk(JSONArray().put(row),"202601").single()
        val weekly=TimetableParser.mapCourse(row,mapOf(5 to "2026-11-13"))!!
        assertEquals("余国雄",bulk.teacher);assertEquals("北主楼401",bulk.location)
        assertEquals(bulk.teacher,weekly.teacher);assertEquals(bulk.location,weekly.location)
    }
    @Test fun missingBlankAndNullSpecificFieldsStillUseTheOlderPortalFields() {
        for(value in listOf(null,"", "   ",JSONObject.NULL)) {
            val row=portal().apply {
                if(value==null){remove("teaxm");remove("zdjxcdmc")}else{put("teaxm",value);put("zdjxcdmc",value)}
            }
            val bulk=TimetableParser.parseBulk(JSONArray().put(row),"202601").single()
            assertEquals("司徒伟俊,余国雄",bulk.teacher);assertEquals("北主楼401/604",bulk.location)
        }
    }
    @Test fun teacherAndRoomChangesUpdateTheExistingRowEvenWithAnUnchangedCachedHash() {
        val fresh=PortalCourseExpansion.expand("202601",TimetableParser.parseBulk(JSONArray().put(portal()),"202601"),
            PortalWeekCalendar(LocalDate.of(2026,8,31),false)).single()
        val old=fresh.copy(id=42,teacher="司徒伟俊,余国雄",location="北主楼401/604")
        val plan=SyncMerger.merge(listOf(old),listOf(fresh))
        assertTrue(plan.insert.isEmpty());assertTrue(plan.deleteIds.isEmpty())
        val saved=plan.update.single()
        assertEquals(42L,saved.id);assertEquals(old.identityKey,saved.identityKey)
        assertEquals("余国雄",saved.teacher);assertEquals("北主楼401",saved.location)
        assertEquals("2026-11-13",saved.date)
        assertTrue(SyncMerger.merge(listOf(saved),listOf(fresh)).update.isEmpty())
    }
    @Test fun localEditsAndDeletedLessonsKeepTheirExistingProtection() {
        val fresh=StoredCourse(semester="202601",week=11,dayOfWeek=5,periodStart=3,periodEnd=4,
            periods=setOf(3,4),name="Android开发技术",teacher="余国雄",location="北主楼401",identityKey="v2:fixture")
        for(state in listOf(StoredCourse.STATE_EDITED,StoredCourse.STATE_DELETED)) {
            val old=fresh.copy(id=42,userState=state,teacher="我的教师",location="我的教室")
            val plan=SyncMerger.merge(listOf(old),listOf(fresh))
            assertTrue(plan.update.isEmpty());assertTrue(plan.insert.isEmpty());assertTrue(plan.deleteIds.isEmpty())
        }
    }
}
