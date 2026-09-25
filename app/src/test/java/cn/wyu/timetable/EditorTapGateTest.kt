package cn.wyu.timetable

import cn.wyu.timetable.ui.EditorTapGate
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EditorTapGateTest {
    @Test
    fun editorTapIsDebouncedButConflictActionCanBypassGate() {
        val gate = EditorTapGate()
        assertTrue(gate.claim(1_000L, dialogOpen = false))
        assertFalse(gate.claim(1_100L, dialogOpen = false))
        assertTrue(gate.claim(1_351L, dialogOpen = false))
    }

    @Test
    fun openEditorNeverClaimsAnotherTap() {
        val gate = EditorTapGate()
        assertFalse(gate.claim(1_000L, dialogOpen = true))
        assertTrue(gate.claim(1_000L, dialogOpen = false))
    }
}
