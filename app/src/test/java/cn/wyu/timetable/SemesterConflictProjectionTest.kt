package cn.wyu.timetable

import cn.wyu.timetable.conflict.SemesterConflictProjection
import cn.wyu.timetable.data.StoredCourse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SemesterConflictProjectionTest {
    private fun row(
        id: Long,
        week: Int,
        start: Int,
        end: Int,
        name: String,
        date: String = "",
        startTime: String = "",
        endTime: String = ""
    ) = StoredCourse(
        id = id, semester = "202601", week = week, dayOfWeek = 1,
        periodStart = start, periodEnd = end, periods = (start..end).toSet(),
        name = name, date = date, startTime = startTime, endTime = endTime
    )

    @Test
    fun partialSectionOverlapFormsOneConflictGroup() {
        val projection = SemesterConflictProjection(listOf(
            row(1, 1, 1, 2, "A"),
            row(2, 1, 2, 3, "B"),
            row(3, 1, 3, 4, "C")
        ))
        assertTrue(projection.hasConflicts)
        assertEquals(1, projection.groups.size)
        assertEquals(3, projection.groups.single().candidates.size)
    }

    @Test
    fun clockOverlapIsDetectedWhenSectionsDoNotIntersect() {
        val projection = SemesterConflictProjection(listOf(
            row(1, 1, 1, 1, "A", startTime = "08:30", endTime = "09:10"),
            row(2, 1, 4, 4, "B", startTime = "09:00", endTime = "09:40")
        ))
        assertTrue(projection.hasConflicts)
    }

    @Test
    fun differentWeeksAndDifferentDatesDoNotCreateFalseConflicts() {
        val rows = listOf(row(1, 1, 1, 2, "A"), row(2, 2, 1, 2, "B"))
        assertTrue(!SemesterConflictProjection(rows).hasConflicts)
        val dated = listOf(rows[0].copy(date = "2026-03-02"),
            rows[1].copy(week = 1, date = "2026-03-09"))
        assertTrue(!SemesterConflictProjection(dated).hasConflicts)
    }

    @Test
    fun weeklessCourseConflictsWithEachWeekButDifferentWeeksDoNotConflict() {
        val recurring = row(1, 0, 1, 2, "通用课程")
        val weekOne = row(2, 1, 1, 2, "第一周")
        val weekTwo = row(3, 2, 1, 2, "第二周")
        val snapshot = SemesterConflictProjection(listOf(recurring, weekOne, weekTwo))
        assertEquals(1, snapshot.groups.size)
        assertEquals(3, snapshot.groups.single().candidates.size)
        assertEquals(1, snapshot.week(1).size)
        assertEquals(1, snapshot.week(2).size)
    }

    @Test
    fun selectionSurvivesNewSnapshotAndMissingWeekDoesNotOverwritePreference() {
        val rows = listOf(
            row(1, 1, 1, 2, "A"), row(2, 1, 1, 2, "B"),
            row(3, 2, 1, 2, "A"),
            row(4, 3, 1, 2, "A"), row(5, 3, 1, 2, "B")
        )
        val group = SemesterConflictProjection(rows).groups.single()
        val saved = mutableMapOf(group.key to SemesterConflictProjection.candidateKey(rows[1]))
        val snapshot = SemesterConflictProjection(rows, saved)
        assertEquals("B", snapshot.week(1).single().course.name)
        assertEquals("A", snapshot.week(2).single().course.name)
        assertEquals("B", snapshot.week(3).single().course.name)
        assertEquals(SemesterConflictProjection.candidateKey(rows[1]), saved[group.key])
        val restarted = SemesterConflictProjection(rows.reversed(), saved)
        assertEquals("B", restarted.week(1).single().course.name)
        val next = restarted.nextSelection(group.key, 1, rows[1])
        assertEquals(SemesterConflictProjection.candidateKey(rows[0]), next)
        val switched = SemesterConflictProjection(rows, mapOf(group.key to next!!))
        assertEquals("A", switched.week(3).single().course.name)
        assertEquals(5, rows.size)
    }

    @Test
    fun partialOverlapKeepsOtherNonOverlappingCoursesVisible() {
        val rows = listOf(row(1, 1, 1, 2, "A"), row(2, 1, 2, 3, "B"), row(3, 1, 3, 4, "C"))
        val group = SemesterConflictProjection(rows).groups.single()
        val chooseA = SemesterConflictProjection(rows, mapOf(group.key to SemesterConflictProjection.candidateKey(rows[0])))
        assertEquals(setOf("A", "C"), chooseA.week(1).map { it.course.name }.toSet())
        assertTrue(chooseA.nextSelection(group.key, 1, rows[0]) != null)
        val chooseB = SemesterConflictProjection(rows, mapOf(group.key to SemesterConflictProjection.candidateKey(rows[1])))
        assertEquals(listOf("B"), chooseB.week(1).map { it.course.name })
    }

    @Test
    fun repeatedSwitchCanReachEveryCandidateInAPartialOverlapChain() {
        val rows = listOf(row(1, 1, 1, 2, "A"), row(2, 1, 2, 3, "B"), row(3, 1, 3, 4, "C"))
        val group = SemesterConflictProjection(rows).groups.single()
        val preferences = mutableMapOf(group.key to group.candidates.first())
        val visited = mutableSetOf<String>()
        repeat(group.candidates.size) {
            val snapshot = SemesterConflictProjection(rows, preferences)
            val current = snapshot.week(1).first().course
            val next = snapshot.nextSelection(group.key, 1, current)!!
            preferences[group.key] = next
            visited += next
        }
        assertEquals(group.candidates.toSet(), visited)
    }

    @Test
    fun recurringFallbackInOneWeekDoesNotSuppressPreferredOtherWeek() {
        val rows = listOf(row(1, 0, 1, 2, "A"), row(2, 2, 1, 2, "B"), row(3, 1, 3, 4, "C"))
        val group = SemesterConflictProjection(rows).groups.single()
        val snapshot = SemesterConflictProjection(rows, mapOf(group.key to SemesterConflictProjection.candidateKey(rows[1])))
        assertEquals(listOf("B"), snapshot.week(2).map { it.course.name })
        assertTrue(snapshot.all().any { it.course.id == 2L })
        assertEquals(snapshot.week(1).map { it.course.id }.toSet(), setOf(1L, 3L))
    }

    @Test
    fun sparseSectionsDoNotCoverTheGapAndTouchingClockIntervalsDoNotConflict() {
        val a = row(1, 1, 1, 3, "A").copy(periods = setOf(1, 3))
        val b = row(2, 1, 2, 2, "B")
        assertTrue(!SemesterConflictProjection(listOf(a, b)).hasConflicts)
        val c = row(3, 1, 5, 5, "C", startTime = "10:00", endTime = "11:00")
        val d = row(4, 1, 6, 6, "D", startTime = "11:00", endTime = "12:00")
        assertTrue(!SemesterConflictProjection(listOf(c, d)).hasConflicts)
    }

    @Test
    fun semesterDayAndSlotAreIndependentButRoomDateAndRowIdAreNotKeys() {
        val a = row(1, 1, 1, 2, "A")
        val b = row(2, 1, 1, 2, "B")
        val snapshot = SemesterConflictProjection(listOf(a, b, a.copy(id = 3, semester = "202602"),
            b.copy(id = 4, semester = "202602")))
        assertEquals(2, snapshot.groups.size)
        assertEquals(SemesterConflictProjection.candidateKey(a), SemesterConflictProjection.candidateKey(
            a.copy(id = 50, week = 8, date = "2026-04-06", location = "新教室", startTime = "09:00")))
        assertTrue(SemesterConflictProjection.candidateKey(a) != SemesterConflictProjection.candidateKey(a.copy(dayOfWeek = 2)))
    }

    @Test
    fun stablePortalVariantsSeparateSameNameClassesAndSurviveTeacherRename() {
        val a = row(1, 1, 1, 2, "同名课程").copy(raw = "class-A")
        val b = row(2, 1, 1, 2, "同名课程").copy(raw = "class-B")
        val snapshot = SemesterConflictProjection(listOf(a, b), stableVariant = { it.raw })
        assertTrue(snapshot.hasConflicts)
        assertEquals(2, snapshot.groups.single().candidates.size)
        assertEquals(SemesterConflictProjection.candidateKey(a, a.raw),
            SemesterConflictProjection.candidateKey(a.copy(teacher = "新教师", name = "新名称"), a.raw))
    }

    @Test
    fun deletedRowsAreNotCandidatesAndOutputRetainsSourceId() {
        val a = row(42, 1, 1, 2, "A")
        val b = row(50, 1, 1, 2, "B").copy(userState = StoredCourse.STATE_DELETED)
        val snapshot = SemesterConflictProjection(listOf(a, b))
        assertTrue(!snapshot.hasConflicts)
        assertEquals(42L, snapshot.week(1).single().course.toCourse().sourceId)
    }

    @Test
    fun everyProjectedWeekIsPairwiseNonOverlappingRegardlessOfInputOrder() {
        val rows = (1..30).map { i -> row(i.toLong(), 1 + i % 3, 1 + i % 8, 2 + i % 8, "Course$i") }
        val a = SemesterConflictProjection(rows)
        val b = SemesterConflictProjection(rows.reversed())
        assertEquals(a.groups, b.groups)
        for (week in 1..3) {
            val displayed = a.week(week).map { it.course }
            assertEquals(displayed, b.week(week).map { it.course })
            for (i in displayed.indices) for (j in i + 1 until displayed.size) {
                assertTrue(!SemesterConflictProjection.overlap(displayed[i], displayed[j]))
            }
        }
    }
}
