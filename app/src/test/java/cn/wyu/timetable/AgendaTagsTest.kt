package cn.wyu.timetable

import cn.wyu.timetable.data.AgendaTags
import cn.wyu.timetable.data.ManualAgenda
import org.junit.Assert.*
import org.junit.Test

class AgendaTagsTest {
    @Test fun savedReferencesAndDraftSelectionsPreventDeletion() {
        val task = ManualAgenda(1, "讨论", "2026-10-13", "09:00", "10:00", tags = listOf("工作", "工作"))
        val usage = AgendaTags.usage(listOf(task, task.copy(id = 2)))
        assertEquals(2, usage["工作"])
        assertFalse(AgendaTags.canDelete("工作", usage, emptyList()))
        assertFalse(AgendaTags.canDelete("草稿", usage, listOf("草稿")))
        assertTrue(AgendaTags.canDelete("未使用", usage, emptyList()))
        assertTrue(AgendaTags.canDelete("工作", AgendaTags.usage(emptyList()), emptyList()))
    }
}
