package cn.wyu.timetable

import cn.wyu.timetable.net.SemesterDiscovery
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class SemesterDiscoveryTest {

    /** Markup captured from the live portal (single-quoted attributes). */
    private val liveMarkup = """
        <select id='xnxqdm' name='xnxqdm' style='width:120px' onchange='sub()'>
        <option value='203102' >2031-2032-2</option>
        <option value='203101' >2031-2032-1</option>
        <option value='202601' selected>2026-2027-1</option>
        </select>
    """.trimIndent()

    @Test
    fun parsesLivePortalOptions() {
        val options = SemesterDiscovery.parseOptions(liveMarkup)
        assertEquals(3, options.size)
        assertEquals("203102", options[0].code)
        assertEquals("2031-2032-2", options[0].label)
    }

    @Test
    fun prettifiesPortalLabels() {
        assertEquals("2026-2027学年第一学期", SemesterDiscovery.prettifyLabel("2026-2027-1", "202601"))
        assertEquals("2031-2032学年第二学期", SemesterDiscovery.prettifyLabel("2031-2032-2", "203102"))
        assertEquals("2025-2026学年第二学期", SemesterDiscovery.prettifyLabel("", "202502"))
    }

    @Test
    fun candidateTermsCoverCurrentAndPreviousYears() {
        val codes = SemesterDiscovery.candidateCodes(LocalDate.parse("2026-09-21"))
        assertTrue(codes.first() == "202601")
        assertTrue(codes.contains("202502"))
        assertTrue(codes.contains("202402"))
        assertTrue(codes.size <= 6)
    }
}
