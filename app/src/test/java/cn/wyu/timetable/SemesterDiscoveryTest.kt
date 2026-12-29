package cn.wyu.timetable

import cn.wyu.timetable.net.SemesterDiscovery
import cn.wyu.timetable.net.SemesterDiscovery.Option
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

class SemesterDiscoveryTest {
    private val today = LocalDate.parse("2026-12-02")

    @Test fun ignoresPortalTermsBeforeEnrollmentAndAfterCurrentSemester() {
        val options = listOf(
            Option("203102", "2031-2032-2"),
            Option("202601", "2026-2027-1"),
            Option("202302", "2023-2024-2"),
            Option("202403", "2024-2025-03"),
            Option("202401", "2024-2025-1"),
            Option("202303", "2024年夏季学期"),
            Option("202402", "2024-2025-2")
        )
        val login = SemesterDiscovery.loginTimetableOptions("3124000000", today, options, emptyList())
        assertEquals(listOf("202303", "202401", "202402", "202403", "202501", "202502", "202601"),
            login.map { it.code })
        assertEquals("2024-2025学年夏季学期", login.first { it.code == "202403" }.label)
    }

    @Test fun fallsBackFromEnrollmentWhenSelectorIsMissingAndKeepsCachedTerms() {
        val codes = SemesterDiscovery.loginTimetableOptions("3124000000", today, emptyList(), listOf("202202"))
        assertEquals(listOf("202303", "202401", "202402", "202403", "202501", "202502", "202503", "202601", "202202"),
            codes.map { it.code })
        val fallback = SemesterDiscovery.loginTimetableOptions("teacher", today, emptyList(), emptyList())
        assertEquals(SemesterDiscovery.candidateCodes(today).toSet(), fallback.map { it.code }.toSet())
    }

    @Test fun prefersTimetableSelectorAndChecksTermsOmittedByThePortal() {
        val html = """<select name="other"><option value="202401">其他选项</option></select>
            <SELECT ID = 'xnxqdm'><option value="202401">2024-2025-1</option>
            <option value="202402">2024-2025-2</option></SELECT>"""
        val options = SemesterDiscovery.parseOptions(html)
        val candidates = SemesterDiscovery.loginTimetableOptions("3124000000", today, options, listOf("202503"))
        assertEquals(listOf("2024-2025-1", "2024-2025-2"), options.map { it.label })
        assertEquals(listOf("202401", "202402", "202501", "202502", "202503", "202601"), candidates.map { it.code })
    }
}
