package cn.wyu.timetable

import cn.wyu.timetable.data.AgendaTags
import cn.wyu.timetable.data.ManualAgenda
import org.junit.Assert.*
import org.junit.Test

class AgendaTagsTest {
    @Test fun scheduleChangesPrecedeTeachingFormatAndTagsStayUnique() {
        val event = cn.wyu.timetable.data.AgendaEvent("2026-10-14", "实验课", "实验楼", 1, 2,
            false, swapped = true, retake = true, customTags = listOf("重修", "", "复习", "复习"))
        assertEquals(listOf("课程", "调课", "重修", "实验", "复习"), event.labels)
        assertEquals(listOf("课程", "调课", "重修", "线上", "复习"), event.copy(location = "").labels)
        assertEquals(listOf("考试", "缓考", "复习"), event.copy(exam = true, swapped = false,
            retake = false, deferred = true, customTags = listOf("考试", "复习", "缓考")).labels)
    }
    @Test fun manualDefaultComesFirstWithoutReorderingOtherTags() {
        val task = ManualAgenda(1, "讨论", "2026-10-14", "09:00", "10:00",
            tags = listOf("工作", "日程", "讨论"))
        assertEquals(listOf("日程", "工作", "讨论"), cn.wyu.timetable.data.AgendaEvent.from(task)!!.labels)
        assertEquals(listOf("工作", "讨论"), cn.wyu.timetable.data.AgendaEvent.from(
            task.copy(tags = listOf("工作", "讨论")))!!.labels)
    }
    @Test fun savedReferencesAndDraftSelectionsPreventDeletion() {
        val task = ManualAgenda(1, "讨论", "2026-10-13", "09:00", "10:00", tags = listOf("工作", "工作"))
        val usage = AgendaTags.usage(listOf(task, task.copy(id = 2)))
        assertEquals(2, usage["工作"])
        assertFalse(AgendaTags.canDelete("工作", usage, emptyList()))
        assertFalse(AgendaTags.canDelete("草稿", usage, listOf("草稿")))
        assertTrue(AgendaTags.canDelete("未使用", usage, emptyList()))
        assertTrue(AgendaTags.canDelete("工作", AgendaTags.usage(emptyList()), emptyList()))
    }
    @Test fun defaultTagCanBeUnselectedButNeverDeletedFromLibrary() {
        assertEquals(listOf("日程"), AgendaTags.initialSelection(null))
        assertFalse(AgendaTags.canDelete("日程", emptyMap(), emptyList()))
        val task = ManualAgenda(1, "讨论", "2026-10-13", "09:00", "10:00", tags = emptyList())
        assertTrue(AgendaTags.initialSelection(task).isEmpty())
        assertTrue(cn.wyu.timetable.data.AgendaEvent.from(task)!!.labels.isEmpty())
        assertEquals(listOf("日程"), cn.wyu.timetable.data.AgendaEvent.from(task.copy(tags = listOf("日程")))!!.labels)
    }
}
