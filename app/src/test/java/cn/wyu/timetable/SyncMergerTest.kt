package cn.wyu.timetable

import cn.wyu.timetable.data.StoredCourse
import cn.wyu.timetable.sync.SyncMerger
import cn.wyu.timetable.sync.CourseKeys
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncMergerTest {

    private fun course(id: Long, identity: String, hash: String, state: String = StoredCourse.STATE_UNTOUCHED) =
        StoredCourse(
            id = id, semester = "202601", week = 1, dayOfWeek = 1,
            periodStart = 1, periodEnd = 2, periods = setOf(1, 2),
            name = "课$id", identityKey = identity, contentHash = hash, userState = state
        )

    @Test
    fun unchangedRowsAreKept() {
        val existing = listOf(course(1, "a", "h1"))
        val incoming = listOf(course(0, "a", "h1").copy(name = "课1"))
        val plan = SyncMerger.merge(existing, incoming)
        assertTrue(plan.insert.isEmpty() && plan.update.isEmpty() && plan.deleteIds.isEmpty())
    }

    @Test
    fun changedRowsAreUpdated() {
        val existing = listOf(course(1, "a", "h1"))
        val incoming = listOf(course(0, "a", "h2").copy(teacher = "新老师"))
        val plan = SyncMerger.merge(existing, incoming)
        assertEquals(1, plan.update.size)
        assertEquals("新老师", plan.update.first().teacher)
    }

    @Test
    fun assessmentMethodIsUpdatedButUserEditsStay() {
        val old = course(1, "a", "h1").copy(assessmentMethod = "考查")
        val fresh = course(0, "a", "h2").copy(name = old.name, assessmentMethod = "考试")
        assertEquals("考试", SyncMerger.merge(listOf(old), listOf(fresh)).update.single().assessmentMethod)
        assertTrue(SyncMerger.merge(listOf(old.copy(userState = StoredCourse.STATE_EDITED)),
            listOf(fresh)).update.isEmpty())
    }

    @Test
    fun vanishedRowsAreDeleted() {
        val existing = listOf(course(1, "a", "h1"))
        val plan = SyncMerger.merge(existing, emptyList())
        assertEquals(listOf(1L), plan.deleteIds)
    }

    @Test
    fun editedRowsSurviveServerChanges() {
        val existing = listOf(course(1, "a", "h1", StoredCourse.STATE_EDITED).copy(name = "我的改名"))
        val incoming = listOf(course(0, "a", "h2"))
        val plan = SyncMerger.merge(existing, incoming)
        assertTrue(plan.update.isEmpty() && plan.deleteIds.isEmpty() && plan.insert.isEmpty())
    }

    @Test
    fun deletedTombstonesAreNotResurrected() {
        val existing = listOf(course(1, "a", "h1", StoredCourse.STATE_DELETED))
        val incoming = listOf(course(0, "a", "h1"))
        val plan = SyncMerger.merge(existing, incoming)
        assertTrue(plan.insert.isEmpty() && plan.update.isEmpty())
    }

    @Test
    fun sourceIdentitySeparatesSameNameTeachingGroups() {
        val rawA = JSONObject().put("kcrwdm", "K1").put("jxbdm", "G1").toString()
        val rawB = JSONObject().put("kcrwdm", "K1").put("jxbdm", "G2").toString()
        assertTrue(CourseKeys.portalVariant(rawA) != CourseKeys.portalVariant(rawB))
        val a = course(0, CourseKeys.sourceIdentity("202601", 1, 1, 1, "同名", rawA), "a").copy(raw = rawA)
        val b = course(0, CourseKeys.sourceIdentity("202601", 1, 1, 1, "同名", rawB), "b").copy(raw = rawB)
        assertEquals(2, SyncMerger.merge(emptyList(), listOf(a, b)).insert.size)
    }

    @Test
    fun legacyEditedRowMigratesKeyWithoutReplacingUserContent() {
        val raw = JSONObject().put("kcrwdm", "K1").put("jxbdm", "G1").toString()
        val old = course(1, CourseKeys.identity("202601", 1, "", 1, 1, "原名"), "old", StoredCourse.STATE_EDITED)
            .copy(name = "我的改名", raw = raw)
        val fresh = course(0, CourseKeys.sourceIdentity("202601", 1, 1, 1, "服务器名", raw), "new")
            .copy(name = "服务器名", raw = raw)
        val plan = SyncMerger.merge(listOf(old), listOf(fresh))
        assertEquals(1, plan.update.size)
        assertEquals("我的改名", plan.update.single().name)
        assertEquals(fresh.identityKey, plan.update.single().identityKey)
    }

    @Test
    fun legacyDeletedRowWithNewDateDoesNotResurrect() {
        val raw = JSONObject().put("kcrwdm", "K1").put("jxbdm", "G1").toString()
        val old = course(1, CourseKeys.identity("202601", 1, "", 1, 1, "原名"), "old", StoredCourse.STATE_DELETED)
            .copy(name = "原名", raw = raw)
        val fresh = course(0, CourseKeys.sourceIdentity("202601", 1, 1, 1, "原名", raw), "new")
            .copy(name = "原名", raw = raw, date = "2026-08-31")
        val plan = SyncMerger.merge(listOf(old), listOf(fresh))
        assertTrue(plan.insert.isEmpty() && plan.deleteIds.isEmpty())
        assertEquals(StoredCourse.STATE_DELETED, plan.update.single().userState)
        assertEquals(fresh.identityKey, plan.update.single().identityKey)
        assertEquals(old.id, plan.update.single().id)
    }

    @Test(expected = IllegalArgumentException::class)
    fun legacyOverrideWithoutIdsCannotGuessBetweenNewGroups() {
        val old = course(1, CourseKeys.identity("202601", 1, "", 1, 1, "同名"), "old", StoredCourse.STATE_EDITED)
            .copy(name = "用户改名")
        val incoming = listOf("G1", "G2").map { group ->
            val raw = JSONObject().put("kcrwdm", "K1").put("jxbdm", group).toString()
            course(0, CourseKeys.sourceIdentity("202601", 1, 1, 1, "同名", raw), group)
                .copy(name = "同名", raw = raw)
        }
        SyncMerger.merge(listOf(old), incoming)
    }

    @Test
    fun stableCourseCountIgnoresRenameAndTeachingGroups() {
        val a = JSONObject().put("kcrwdm", "K1").put("jxbdm", "G1").toString()
        val b = JSONObject().put("kcrwdm", "K1").put("jxbdm", "G2").toString()
        val c = JSONObject().put("kcrwdm", "K2").put("jxbdm", "G3").toString()
        assertEquals(CourseKeys.courseCountKey(a, "同名"), CourseKeys.courseCountKey(b, "我的改名"))
        assertTrue(CourseKeys.courseCountKey(a, "同名") != CourseKeys.courseCountKey(c, "同名"))
        assertEquals("name:手动课", CourseKeys.courseCountKey("", "手动课"))
    }

    @Test
    fun identicalIncomingRowsAreSafelyDeduplicated() {
        val a = course(0, "same", "a")
        assertEquals(1, SyncMerger.merge(emptyList(), listOf(a, a)).insert.size)
    }

    @Test
    fun updatedCalendarChangesUntouchedDateWithoutChangingIdentity() {
        val raw = JSONObject().put("kcrwdm", "K1").put("jxbdm", "G1").toString()
        val key = CourseKeys.sourceIdentity("202601", 1, 1, 1, "课", raw)
        val old = course(1, key, "hash").copy(raw = raw, date = "2026-08-31")
        val fresh = old.copy(id = 0, date = "2026-09-07")
        val plan = SyncMerger.merge(listOf(old), listOf(fresh))
        assertEquals("2026-09-07", plan.update.single().date)
        assertTrue(plan.insert.isEmpty() && plan.deleteIds.isEmpty())
    }

    @Test(expected = IllegalArgumentException::class)
    fun ambiguousDuplicateIncomingIsRejected() {
        val a = course(0, "same", "a")
        val b = course(0, "same", "b")
        SyncMerger.merge(emptyList(), listOf(a, b))
    }

    @Test
    fun newServerRowsAreInserted() {
        val plan = SyncMerger.merge(emptyList(), listOf(course(0, "b", "h9")))
        assertEquals(1, plan.insert.size)
    }
}
