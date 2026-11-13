package cn.wyu.timetable

import cn.wyu.timetable.data.AgendaTags
import cn.wyu.timetable.data.ManualAgenda
import org.junit.Assert.*
import org.junit.Test

class AgendaTagsTest {
    @Test fun courseAttributesSelectCourseAndRemovingCourseClearsOnlyItsAttributes() {
        listOf("调课", "重修", "免听", "实验").forEach { attribute ->
            val base = listOf("线上", "复习")
            val selected = AgendaTags.toggle(base, attribute)
            assertEquals(base + listOf("课程", attribute), selected)
            assertEquals(base + "课程", AgendaTags.toggle(selected, attribute))
            assertEquals(base, AgendaTags.toggle(selected, "课程"))
            assertNull(AgendaTags.validationError(selected))
        }
        assertEquals(listOf("线上"), AgendaTags.toggle(emptyList(), "线上"))
        assertEquals(listOf("考试", "线上"), AgendaTags.toggle(listOf("考试"), "线上"))
    }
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

    @Test fun cancellingPendingSelectionMustNotReleaseTheOuterFormsReferences() {
        val form = listOf("草稿标签")
        assertFalse(AgendaTags.canDelete("草稿标签", emptyMap(), emptyList(), form))
        assertFalse(AgendaTags.canDelete("草稿标签", emptyMap(), form, emptyList()))
        assertTrue(AgendaTags.canDelete("未使用", emptyMap(), emptyList(), form))
        assertTrue(AgendaTags.canDelete("草稿标签", emptyMap(), emptyList(), emptyList()))
    }

    @Test fun conflictingBuiltInsAreUnavailableUntilTheirSelectedPeerIsRemoved() {
        listOf(listOf("日程", "课程", "考试"), listOf("缓考", "已缓考", "补考")).forEach { group ->
            group.forEach { selected -> group.filterNot { it == selected }.forEach { other ->
                assertNotNull(AgendaTags.unavailableReason(other, listOf(selected)))
                assertEquals(listOf(selected), AgendaTags.toggle(listOf(selected), other))
                val expected = if (other in listOf("缓考", "已缓考", "补考")) listOf("考试", other) else listOf(other)
                assertEquals(expected, AgendaTags.toggle(AgendaTags.toggle(listOf(selected), selected), other))
            } }
        }
    }

    @Test fun customTagsAndCompatibleBuiltInsCanAlwaysBeSelectedTogether() {
        val selection = listOf("课程", "重修", "免听", "线上", "实验", "自建甲")
        assertNull(AgendaTags.validationError(selection))
        assertNull(AgendaTags.unavailableReason("自建乙", selection))
        assertEquals(selection + "自建乙", AgendaTags.toggle(selection, "自建乙"))
        assertEquals(selection.dropLast(1), AgendaTags.toggle(selection, "自建甲"))
        assertNull(AgendaTags.unavailableReason("重修", listOf("课程")))
    }

    @Test fun legacyConflictingSelectionsRemainRemovableWithoutLosingOtherTags() {
        val legacy = listOf("日程", "课程", "自建")
        assertNull(AgendaTags.unavailableReason("日程", legacy))
        assertEquals(listOf("课程", "自建"), AgendaTags.toggle(legacy, "日程"))
    }

    @Test fun everyBuiltInLabelIsAvailableAndImmutableEvenWhenUnselected() {
        val library = AgendaTags.library(listOf("自定义", "课程"), mapOf("导入的标签" to 2), listOf("草稿标签"))
        assertEquals(AgendaTags.BUILT_IN, library.take(AgendaTags.BUILT_IN.size))
        assertEquals(listOf("自定义", "导入的标签", "草稿标签"), library.filter { it !in AgendaTags.BUILT_IN })
        assertEquals(library.distinct(), library)
        AgendaTags.BUILT_IN.forEach { assertFalse(AgendaTags.canDelete(it, emptyMap(), emptyList())) }
        assertTrue(AgendaTags.BUILT_IN.containsAll(listOf("课程", "考试", "缓考", "已缓考", "补考", "调课", "重修", "免听", "线上", "实验")))
    }

    @Test fun genericScheduleCannotMixWithAnyOtherBuiltInInEitherOrder() {
        for (tag in AgendaTags.BUILT_IN.filterNot { it == "日程" }) {
            for ((selected, next) in listOf("日程" to tag, tag to "日程")) {
                assertNotNull("$selected / $next", AgendaTags.unavailableReason(next, listOf(selected)))
                assertEquals(listOf(selected), AgendaTags.toggle(listOf(selected), next))
                assertNotNull(AgendaTags.validationError(listOf(selected, next)))
            }
        }
        assertNull(AgendaTags.validationError(listOf("日程", "课程设计", "复习")))
    }

    @Test fun courseAttributesAndExamStatesRejectEachOtherRegardlessOfWhichWasSelectedFirst() {
        val courses = listOf("课程", "调课", "重修", "免听", "实验")
        val exams = listOf("考试", "缓考", "已缓考", "补考")
        for (course in courses) for (exam in exams) {
            for ((selected, next) in listOf(course to exam, exam to course)) {
                assertNotNull("$selected / $next", AgendaTags.unavailableReason(next, listOf(selected, "自建")))
                assertEquals(listOf(selected, "自建"), AgendaTags.toggle(listOf(selected, "自建"), next))
                assertNotNull(AgendaTags.validationError(listOf(selected, next)))
            }
        }
        assertNull(AgendaTags.validationError(courses + listOf("自建甲", "自建乙")))
    }

    @Test fun onlineCanCombineWithExamsAndEveryExamStateInEitherSelectionOrder() {
        for (exam in listOf("考试", "缓考", "已缓考", "补考")) {
            for ((selected, next) in listOf("线上" to exam, exam to "线上")) {
                assertNull(AgendaTags.unavailableReason(next, listOf(selected)))
                val expected = if (next in listOf("缓考", "已缓考", "补考")) listOf(selected, "考试", next) else listOf(selected, next)
                assertEquals(expected, AgendaTags.toggle(listOf(selected), next))
                assertNull(AgendaTags.validationError(listOf(selected, next)))
            }
            val selection = listOf("考试", exam, "线上", "复习").distinct()
            assertNull(AgendaTags.validationError(selection))
            assertNotNull(AgendaTags.unavailableReason("课程", selection))
        }
        assertNotNull(AgendaTags.validationError(listOf("线上", "缓考", "补考")))
    }

    @Test fun examCanCarryOneStateAndRemovingItUnlocksTheOtherStates() {
        val states = listOf("缓考", "已缓考", "补考")
        for (state in states) {
            val selected = listOf("考试", state, "复习")
            assertNull(AgendaTags.validationError(selected))
            for (other in states.filterNot { it == state }) {
                assertNotNull(AgendaTags.unavailableReason(other, selected))
                assertEquals(selected, AgendaTags.toggle(selected, other))
                val removed = AgendaTags.toggle(selected, state)
                assertEquals(listOf("考试", "复习"), removed)
                assertNull(AgendaTags.unavailableReason(other, removed))
                assertNull(AgendaTags.validationError(AgendaTags.toggle(removed, other)))
            }
        }
    }

    @Test fun legacyConflictsMustBeFixedBeforeConfirmationButRemainVisibleAndRemovable() {
        val legacy = listOf("日程", "课程", "考试", "缓考", "已缓考", "自建")
        val task = ManualAgenda(1, "旧日程", "2026-10-13", "09:00", "10:00", tags = legacy)
        assertEquals(legacy, AgendaTags.initialSelection(task))
        assertEquals(legacy, cn.wyu.timetable.data.AgendaEvent.from(task)!!.labels)
        assertNotNull(AgendaTags.validationError(legacy))
        legacy.forEach { assertNull(AgendaTags.unavailableReason(it, legacy)) }
        val fixed = listOf("日程", "课程", "已缓考").fold(legacy) { tags, remove -> AgendaTags.toggle(tags, remove) }
        assertEquals(listOf("考试", "缓考", "自建"), fixed)
        assertNull(AgendaTags.validationError(fixed))
    }

    @Test fun emptySelectionsStandaloneAttributesAndCustomNamesRemainValid() {
        listOf(emptyList(), listOf("缓考"), listOf("重修", "免听"),
            listOf("课程设计", "期末考试复习"), listOf("考试", "考试", "补考", "复习", "复习"))
            .forEach { assertNull(AgendaTags.validationError(it)) }
        assertNull(AgendaTags.unavailableReason("考试", listOf("课程设计")))
        assertNull(AgendaTags.unavailableReason("课程", listOf("期末考试复习")))
        assertEquals(listOf("考试", "补考"), AgendaTags.toggle(emptyList(), "补考"))
    }

    @Test fun choosingAnExamStateAlsoSelectsExamAndRemovingTheStateKeepsExam() {
        listOf("缓考", "已缓考", "补考").forEach { state ->
            val base = listOf("线上", "复习")
            val selected = AgendaTags.toggle(base, state)
            assertEquals(base + listOf("考试", state), selected)
            assertNull(AgendaTags.validationError(selected))
            assertEquals(base + "考试", AgendaTags.toggle(selected, state))
            assertEquals(listOf("考试", state), AgendaTags.toggle(listOf("考试"), state))
            assertEquals(base + "考试", AgendaTags.toggle(selected, "考试").let { AgendaTags.toggle(it, "考试") })
        }
    }

    @Test fun removingExamClearsItsStateWithoutRemovingOnlineOrCustomLabels() {
        listOf("缓考", "已缓考", "补考").forEach { state ->
            val base = listOf("线上", "自建标签", "考试复习")
            val selected = AgendaTags.toggle(base, state)
            assertEquals(base, AgendaTags.toggle(selected, "考试"))
            assertEquals(listOf("线上", "自建标签", "考试", state), AgendaTags.toggle(selected, "考试复习"))
            listOf("日程", "课程", "重修", "免听", "实验").forEach { conflict ->
                assertEquals(listOf(conflict), AgendaTags.toggle(listOf(conflict), state))
            }
        }
    }
}
