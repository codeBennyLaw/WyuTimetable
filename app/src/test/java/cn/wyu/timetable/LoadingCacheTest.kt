package cn.wyu.timetable

import cn.wyu.timetable.data.PreferenceCache
import cn.wyu.timetable.net.PlanMetadata
import cn.wyu.timetable.net.PlanMetadataSnapshot
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class LoadingCacheTest {
    @Test fun preferenceReadsShareOneSnapshotAndKeepCallerDefaults() {
        var loads = 0
        val cache = PreferenceCache({ loads++; mapOf("theme" to "dark") }, { _, _ -> })
        assertEquals("dark", cache.get("theme", "system"))
        assertEquals("first", cache.get("missing", "first"))
        assertEquals("second", cache.get("missing", "second"))
        assertEquals(1, loads)
    }

    @Test fun changedPreferencesPersistAndFailedWritesKeepOldValue() {
        val stored = mutableMapOf("theme" to "dark")
        var writes = 0
        val cache = PreferenceCache({ stored }, { key, value ->
            if (value == "failed") throw IllegalStateException("write failed")
            writes++; stored[key] = value
        })
        assertEquals("dark", cache.get("theme", "system"))
        cache.put("theme", "dark")
        assertEquals(0, writes)
        cache.put("theme", "light")
        assertEquals("light", stored["theme"])
        assertEquals("light", cache.get("theme", "system"))
        assertThrows(IllegalStateException::class.java) { cache.put("theme", "failed") }
        assertEquals("light", cache.get("theme", "system"))
        cache.put("new", "value")
        assertEquals("value", cache.get("new", "default"))
    }

    @Test fun writesBeforeFirstReadAreIncludedInSnapshot() {
        val stored = mutableMapOf<String, String>()
        val cache = PreferenceCache({ stored }, { key, value -> stored[key] = value })
        cache.put("theme", "dark")
        assertEquals("dark", cache.get("theme", "system"))
    }

    @Test fun simultaneousFirstReadsOnlyLoadOnce() {
        val pool = Executors.newFixedThreadPool(4)
        val start = CountDownLatch(1)
        val loads = AtomicInteger()
        val cache = PreferenceCache({ loads.incrementAndGet(); mapOf("theme" to "dark") }, { _, _ -> })
        try {
            val reads = (1..8).map { pool.submit<String> { start.await(); cache.get("theme", "system") } }
            start.countDown()
            reads.forEach { assertEquals("dark", it.get(5, TimeUnit.SECONDS)) }
            assertEquals(1, loads.get())
        } finally { pool.shutdownNow() }
    }

    private val plan = """{"rows":[
        {"xnxqdm1":"202502","kcdm":"A","kcdlmc":"必修","khfsmc":"考试"},
        {"xnxqdm1":"202601","kcdm":"A","kcdlmc":"选修","khfsmc":"考查"}
    ]}"""

    @Test fun batchPlanLoadsOnceButKeepsSemestersSeparate() {
        var loads = 0
        val snapshot = PlanMetadataSnapshot { loads++; plan }
        assertEquals(PlanMetadata("必修", "考试"), snapshot.forSemester("202502")["A"])
        assertEquals(PlanMetadata("选修", "考查"), snapshot.forSemester("202601")["A"])
        assertEquals(1, loads)
        val nextBatch = PlanMetadataSnapshot { loads++; plan }
        nextBatch.forSemester("202502")
        assertEquals(2, loads)
    }

    @Test fun invalidPlanResponseIsNotCachedAndCanBeRetried() {
        var loads = 0
        val snapshot = PlanMetadataSnapshot { if (++loads == 1) "{\"code\":\"500\"}" else plan }
        assertThrows(IllegalArgumentException::class.java) { snapshot.forSemester("202502") }
        assertEquals(PlanMetadata("必修", "考试"), snapshot.forSemester("202502")["A"])
        assertEquals(2, loads)
    }
}
