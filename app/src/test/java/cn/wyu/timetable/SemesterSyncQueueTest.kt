package cn.wyu.timetable

import cn.wyu.timetable.sync.SemesterSyncQueue
import cn.wyu.timetable.sync.SemesterSyncTarget
import cn.wyu.timetable.sync.SyncAdmission
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SemesterSyncQueueTest {
    private val targets = listOf("A", "B", "C").map { SemesterSyncTarget(it, "Term $it") }
    private class Expired : Exception()

    @Test
    fun serialOrderDeduplicatesAndContinuesAfterFailure() {
        val events = mutableListOf<String>()
        val result = SemesterSyncQueue.run(
            targets + targets.first(),
            onProgress = { index, total, target -> events += "$index/$total:${target.code}" },
            isSessionExpired = { it is Expired }
        ) { target ->
            events += "start:${target.code}"
            if (target.code == "B") throw IllegalStateException("offline")
            events += "end:${target.code}"
        }
        assertEquals(listOf("1/3:A", "start:A", "end:A", "2/3:B", "start:B",
            "3/3:C", "start:C", "end:C"), events)
        assertEquals(listOf("A", "C"), result.succeeded)
        assertEquals("B", result.failures.single().semester.code)
        assertEquals("offline", result.failures.single().message)
        assertEquals(0, result.skipped)
        assertFalse(result.sessionExpired)
        assertTrue(result.message().contains("Term B：offline"))
    }

    @Test
    fun sessionExpiryStopsRemainingTermsButKeepsCommittedSuccess() {
        val called = mutableListOf<String>()
        val result = SemesterSyncQueue.run(targets, { _, _, _ -> }, { it is Expired }) {
            called += it.code
            if (it.code == "B") throw Expired()
        }
        assertEquals(listOf("A", "B"), called)
        assertEquals(listOf("A"), result.succeeded)
        assertTrue(result.sessionExpired)
        assertEquals(2, result.skipped)
        assertTrue(result.failures.isEmpty())
    }

    @Test
    fun emptyAndAllFailedBatchesHaveNoSuccesses() {
        val empty = SemesterSyncQueue.run(emptyList(), { _, _, _ -> }, { false }) { error("unreachable") }
        assertEquals(0, empty.total)
        val failed = SemesterSyncQueue.run(targets, { _, _, _ -> }, { false }) { error("offline") }
        assertEquals(3, failed.failures.size)
        assertTrue(failed.succeeded.isEmpty())
        assertEquals(0, failed.skipped)
    }

    @Test
    fun sharedAdmissionRejectsDoubleTapAndSingleBatchInterleaving() {
        val admission = SyncAdmission()
        assertTrue(admission.acquire())
        assertTrue(admission.isRunning)
        assertFalse(admission.acquire())
        assertFalse(admission.acquire())
        admission.release()
        assertFalse(admission.isRunning)
        assertTrue(admission.acquire())
        admission.release()
    }
}
