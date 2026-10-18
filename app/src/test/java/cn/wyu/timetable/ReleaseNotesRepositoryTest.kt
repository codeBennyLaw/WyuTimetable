package cn.wyu.timetable

import cn.wyu.timetable.update.ReleaseNotesRepository
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

class ReleaseNotesRepositoryTest {
    private val pageSize = ReleaseNotesRepository.PAGE_SIZE
    private fun body(count: Int, prefix: String = "v1", draft: Boolean = false) = JSONArray().apply {
        repeat(count) { index -> put(JSONObject().put("id", index + 1).put("tag_name", "$prefix.$index")
            .put("body", "## 更新\n\n- **完整说明**").put("draft", draft)
            .put("published_at", "2026-10-17T10:13:46Z")) }
    }.toString()

    @Test fun firstLoadFetchesOnlyOnePageAndOlderVersionsRemainAvailableOnDemand() {
        val requests = mutableListOf<Int>()
        val repository = ReleaseNotesRepository({ 0L }) { page, _ ->
            requests += page
            ReleaseNotesRepository.Response(body(if (page == 1) pageSize else 3))
        }
        val first = repository.load(1)
        assertEquals(pageSize, first.notes.size)
        assertEquals(2, first.nextPage)
        assertEquals(listOf(1), requests)
        assertSame(first, repository.load(1))
        assertNull(repository.load(2).nextPage)
        assertEquals(listOf(1, 2), requests)
    }

    @Test fun expiredPagesUseTheirOwnEtagsAnd304RefreshesOnlyTheRequestedPage() {
        var time = 0L
        val requests = mutableListOf<Pair<Int, String?>>()
        val repository = ReleaseNotesRepository({ time }) { page, etag ->
            requests += page to etag
            if (etag != null) ReleaseNotesRepository.Response(notModified = true)
            else ReleaseNotesRepository.Response(body(pageSize), "etag-$page")
        }
        val first = repository.load(1)
        repository.load(2)
        time = 120_001
        assertSame(first, repository.load(1))
        assertSame(first, repository.load(1))
        repository.load(2)
        assertEquals(listOf(1 to null, 2 to null, 1 to "etag-1", 2 to "etag-2"), requests)
    }

    @Test fun failedOlderPageCanBeRetriedWithoutDroppingTheFirstPage() {
        var failures = 1
        val repository = ReleaseNotesRepository({ 0L }) { page, _ ->
            if (page == 2 && failures-- > 0) error("网络暂时不可用")
            ReleaseNotesRepository.Response(body(if (page == 1) pageSize else 1))
        }
        val first = repository.load(1)
        assertTrue(runCatching { repository.load(2) }.isFailure)
        assertSame(first, repository.load(1))
        assertEquals(1, repository.load(2).notes.size)
    }

    @Test fun changedFirstPageInvalidatesCachedOlderPagesButKeepsConditionalRequestsCorrect() {
        var time = 0L
        val requests = mutableListOf<Pair<Int, String?>>()
        val repository = ReleaseNotesRepository({ time }) { page, etag ->
            requests += page to etag
            ReleaseNotesRepository.Response(body(pageSize, if (time == 0L) "v1" else "v2"), "etag-$page-$time")
        }
        repository.load(1)
        repository.load(2)
        time = 120_001
        assertEquals("v2.0", repository.load(1).notes.first().version)
        repository.load(2)
        assertEquals(1 to "etag-1-0", requests[2])
        assertEquals(2 to null, requests[3])
    }

    @Test fun draftOnlyPagesDoNotHideLaterHistoryAndPublishedDatesAndFullMarkdownSurvive() {
        val markdown = "# 新增\n\n" + "- **长说明**与 `代码`。\n".repeat(300)
        val repository = ReleaseNotesRepository({ 0L }) { page, _ ->
            val json = if (page == 1) body(pageSize, draft = true) else JSONArray().put(JSONObject()
                .put("id", 33).put("tag_name", "").put("name", "v2.3.4")
                .put("body", markdown).put("published_at", "2026-10-17T10:13:46Z")).toString()
            ReleaseNotesRepository.Response(json)
        }
        assertTrue(repository.load(1).notes.isEmpty())
        assertEquals(2, repository.load(1).nextPage)
        val release = repository.load(2).notes.single()
        assertEquals("v2.3.4", release.version)
        assertEquals(markdown, release.notes)
        assertEquals(33L, release.id)
        assertEquals(Instant.parse("2026-10-17T10:13:46Z"), release.publishedAt)
    }

    @Test fun malformedResponsesDoNotPoisonThePreviousEtagAndInvalidDatesAreOptional() {
        var time = 0L
        var calls = 0
        val etags = mutableListOf<String?>()
        val repository = ReleaseNotesRepository({ time }) { _, etag ->
            etags += etag
            when (calls++) {
                0 -> ReleaseNotesRepository.Response("[{\"tag_name\":\"v1\",\"published_at\":\"invalid\"}]", "first")
                1 -> ReleaseNotesRepository.Response("invalid JSON", "broken")
                else -> ReleaseNotesRepository.Response(notModified = true)
            }
        }
        val first = repository.load(1)
        assertNull(first.notes.single().publishedAt)
        time = 120_001
        assertTrue(runCatching { repository.load(1) }.isFailure)
        assertSame(first, repository.load(1))
        assertEquals(listOf(null, "first", "first"), etags)
        assertTrue(runCatching { repository.load(0) }.isFailure)
    }
}
