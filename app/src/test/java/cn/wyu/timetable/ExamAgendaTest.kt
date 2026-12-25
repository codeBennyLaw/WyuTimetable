package cn.wyu.timetable

import cn.wyu.timetable.data.AgendaCountdown
import cn.wyu.timetable.data.AgendaEvent
import cn.wyu.timetable.data.Exam
import cn.wyu.timetable.data.ExamClassification
import cn.wyu.timetable.net.ExamParser
import cn.wyu.timetable.sync.ExamChanges
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class ExamAgendaTest {
    private val monday = LocalDate.of(2026, 3, 2)

    @Test fun derivesDateAndDeferredExamFromPortalRows() {
        val body = """{"total":1,"rows":[{"kcmc":"高数","zc":"2","xq":"3","kssj":"15:00:00--17:00:00","kslbmc":"缓考","kscdmc":"A101"}]}"""
        val exam = ExamParser.decode(body, "202502", monday).single()
        assertEquals("2026-03-11", exam.date)
        assertEquals("15:00", exam.startTime)
        assertEquals("17:00", exam.endTime)
        assertEquals("A101", exam.location)
        assertTrue(exam.deferred)
        assertEquals(exam.id, ExamParser.decode(body, "202502", monday).single().id)
        assertNotEquals(exam.id, ExamParser.decode(body, "202602", monday).single().id)
    }

    @Test fun detectsDeferredFlagWhenPortalUsesBooleanColumn() {
        val body = """{"total":1,"rows":[{"kcmc":"软件工程","zc":"2","xq":"3","kssj":"15:00:00--17:00:00","kslbmc":"期末考试","sfhk":"1","kscdmc":"A101"}]}"""
        val exam = ExamParser.decode(body, "202502", monday).single()
        assertTrue(exam.deferred)
        assertTrue(exam.kind.contains("缓考"))
        assertTrue(AgendaEvent.from(exam)?.deferred == true)
    }

    @Test fun numericDeferralReferenceLinksOriginalToLaterMakeupInFreshAndCachedExams() {
        val body = """{"total":1,"rows":[{"kcmc":"软件工程","ksrq":"2026-06-06","kssj":"08:00--10:00",
            "kslbmc":"期末考试","sfhk":"1234567"}]}"""
        val original = ExamParser.decode(body, "202502").single()
        val later = Exam("later", "202601", "软件工程", "补考", "2026-08-27", "19:30", "21:30")
        assertTrue(original.kind.contains("缓考"))
        val cached = original.copy(kind = "期末考试")
        for (exam in listOf(original, cached)) {
            val tags = ExamClassification.tags(listOf(later, exam))
            assertEquals("已缓考", tags[exam.id])
            assertEquals("缓考", tags[later.id])
        }
        val ordinary = cached.copy(raw = """{"sfhk":"0","hk":"1234567","otherHkId":"1234567"}""")
        assertFalse(ordinary.deferred)
        assertEquals("补考", AgendaEvent.fromRecords(emptyList(), listOf(ordinary, later), emptyList()).last().examTag)
    }

    @Test fun ignoresUnrelatedKeysAndFreeTextWhenClassifyingDeferredExams() {
        val row = org.json.JSONObject("""{"kcmc":"缓考流程讲解","zc":"2","xq":"3","kssj":"15:00--17:00","kslbmc":"期末考试","otherHkId":"1","remark":"不参加缓考","sfhk":"否"}""")
        fun decode() = ExamParser.decode(org.json.JSONObject().put("total", 1)
            .put("rows", org.json.JSONArray().put(row)).toString(), "202502", monday).single()
        assertFalse(decode().deferred)
        for (value in listOf("null", "否", "0", "false", "待审批", "2")) {
            row.put("sfhk", value)
            assertFalse(value, decode().deferred)
        }
        for (key in listOf("sfhk", "is_Hk", "hk", "deferred", "是否缓考")) {
            row.remove("sfhk")
            row.put(key, true)
            assertTrue(key, decode().deferred)
            row.remove(key)
        }
    }

    @Test fun classifiesDeferredAndMakeupExamsAcrossSemesters() {
        val deferred = Exam("deferred", "202502", "软件工程", "期末考试",
            "2026-06-06", "08:00", "10:00")
        val postponed = Exam("postponed", "202601", "软件工程", "期末考试",
            "2026-08-27", "19:30", "21:30", raw = "{\"sfhk\":\"1\"}")
        val makeup = Exam("makeup", "202502", "数据库原理", "期末考试",
            "2026-06-07", "08:00", "10:00")
        val laterMakeup = Exam("later-makeup", "202601", "数据库原理", "期末考试",
            "2026-08-28", "08:00", "10:00")
        val tags = cn.wyu.timetable.data.ExamClassification.tags(
            listOf(deferred, postponed, makeup, laterMakeup),
            mapOf("202502" to setOf("软件工程", "数据库原理"), "202601" to setOf("软件工程", "数据库原理"))
        )
        assertEquals("已缓考", tags[deferred.id])
        assertEquals("缓考", tags[postponed.id])
        assertNull(tags[makeup.id])

        val tagsWithoutCurrentCourse = cn.wyu.timetable.data.ExamClassification.tags(
            listOf(makeup, laterMakeup),
            mapOf("202502" to emptySet(), "202601" to setOf("数据库原理"))
        )
        assertEquals("补考", tagsWithoutCurrentCourse[makeup.id])
    }

    @Test fun matchesExamNamesWithAttemptSuffixesAndDeferredAliases() {
        val old = Exam("old", "202502", "软件工程（48）", "期末考试",
            "2026-06-06", "08:00", "10:00")
        val next = Exam("next", "202601", "软件工程(48)", "期末考试",
            "2026-08-27", "19:30", "21:30", raw = "{\"s_f_h_k\":\"✓\"}")
        val tags = cn.wyu.timetable.data.ExamClassification.tags(
            listOf(old, next), mapOf("202502" to setOf("软件工程"), "202601" to setOf("软件工程"))
        )
        assertTrue(next.deferred)
        assertEquals("已缓考", tags[old.id])
        assertEquals("缓考", tags[next.id])
    }

    @Test fun keepsIntrinsicExamTagsWhenNoCrossSemesterMatchExists() {
        val deferred = Exam("deferred", "202601", "软件工程", "缓考",
            "2026-08-27", "19:30", "21:30")
        val makeup = Exam("makeup", "202601", "数据库原理", "补考",
            "2026-08-28", "08:00", "10:00")
        assertEquals(listOf("考试", "缓考"), AgendaEvent.from(deferred)!!.labels)
        assertEquals(listOf("考试", "补考"), AgendaEvent.from(makeup)!!.labels)
    }

    @Test fun calculusPartsDoNotShareDeferredOrMakeupStatesAcrossSemesters() {
        val first = Exam("math-a1", "202401", "高等数学A(1)", "期末考试", "2025-01-10", "09:00", "11:00")
        val second = first.copy(id = "math-a2", semester = "202402", name = "高等数学A（2）", kind = "缓考", date = "2025-06-20")
        val tags = cn.wyu.timetable.data.ExamClassification.tags(listOf(first, second))
        assertNull("A(2)缓考不应将A(1)标记已缓考", tags[first.id])
        assertNotEquals(cn.wyu.timetable.data.ExamClassification.normalizeName(first.name),
            cn.wyu.timetable.data.ExamClassification.normalizeName(second.name))
        val samePart = second.copy(id = "math-a1-later", name = "高等数学A（1）")
        assertEquals("已缓考", cn.wyu.timetable.data.ExamClassification.tags(listOf(first, samePart))[first.id])
        assertNotEquals(cn.wyu.timetable.data.ExamClassification.normalizeName("高等数学(上)"),
            cn.wyu.timetable.data.ExamClassification.normalizeName("高等数学（下）"))
    }

    @Test fun rejectsIncompleteOrUnknownRows() {
        val incomplete = """{"total":2,"rows":[{"kcmc":"高数"}]}"""
        assertThrows(IllegalArgumentException::class.java) { ExamParser.decode(incomplete, "202502", monday) }
        val missingTime = """{"total":1,"rows":[{"kcmc":"高数","zc":2,"xq":3}]}"""
        assertThrows(IllegalArgumentException::class.java) { ExamParser.decode(missingTime, "202502", monday) }
        assertThrows(IllegalArgumentException::class.java) {
            ExamParser.decode("""{"code":-1,"total":0,"rows":[]}""", "202502")
        }
    }

    @Test fun reportsChangesWithoutTreatingRawFormattingAsChange() {
        val old = Exam("id", "202502", "高数", "期末考试", "2026-03-11", "15:00", "17:00", "A101")
        val revised = old.copy(location = "A102", raw = "new")
        assertTrue(ExamChanges.between(listOf(old), listOf(old.copy(raw = "other"))).hasChanges.not())
        val changes = ExamChanges.between(listOf(old), listOf(revised))
        assertEquals(listOf(revised), changes.changed)
        assertEquals(ExamChanges.fingerprint(listOf(revised)), ExamChanges.fingerprint(listOf(revised.copy(raw = "other"))))
    }

    @Test fun examWinsDuringOverlapAndNextStart() {
        val course = AgendaEvent("2026-03-11", "课程", "", 1000, 8000, false)
        val exam = AgendaEvent("2026-03-11", "考试", "", 2000, 6000, true)
        assertEquals("距离考试结束", AgendaCountdown.select(listOf(course, exam), 3000)?.label)
        assertEquals("距离考试开始", AgendaCountdown.select(listOf(course.copy(start = 2000), exam), 1000)?.label)
        assertEquals("距离这次下课", AgendaCountdown.select(listOf(course, exam), 7000)?.label)
        assertEquals("距离考试结束", AgendaCountdown.selectEnd(listOf(course, exam), 3000)?.label)
        assertEquals(3000L, AgendaCountdown.selectEnd(listOf(course, exam), 3000)?.remaining)
        assertEquals("距离考试开始", AgendaCountdown.selectNext(listOf(course, exam), 1000)?.label)
        assertNull(AgendaCountdown.selectNext(listOf(course, exam), 3000))
    }
}
