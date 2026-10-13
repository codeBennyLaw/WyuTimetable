package cn.wyu.timetable

import cn.wyu.timetable.data.StableTagColors
import org.junit.Assert.*
import org.junit.Test

class StableTagColorsTest {
    @Test fun addingRemovingAndReorderingDoesNotChangeExistingColors() {
        val reserved = setOf(0xffac7037.toInt(), 0xff176b87.toInt())
        val initial = StableTagColors.assign(emptyMap(), listOf("工作", "复习"), reserved)
        val added = StableTagColors.assign(initial, listOf("复习", "新标签", "工作"), reserved)
        initial.forEach { (tag, color) -> assertEquals(color, added[tag]) }
        assertEquals(added, StableTagColors.assign(added, listOf("工作"), reserved))
        assertEquals(added, StableTagColors.assign(added, listOf("工作", "复习", "新标签"), reserved))
        assertEquals(initial, StableTagColors.assign(emptyMap(), listOf("复习", "工作"), reserved))
    }

    @Test fun largeLibraryNeverReusesCustomOrBuiltInColors() {
        val reserved = setOf(0xffac7037.toInt(), 0xff5066a0.toInt())
        val colors = StableTagColors.assign(emptyMap(), (1..100).map { "标签$it" }, reserved)
        assertEquals(100, colors.values.toSet().size)
        assertTrue(colors.values.none { it in reserved })
    }
}
