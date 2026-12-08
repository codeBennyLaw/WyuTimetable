package cn.wyu.timetable

import cn.wyu.timetable.update.ReleaseNotesRepository
import cn.wyu.timetable.update.ReleaseUpdates
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.Instant

class ReleaseNotesRepositoryTest {
    @get:Rule val files = TemporaryFolder()
    private val pageSize = ReleaseNotesRepository.PAGE_SIZE
    private fun body(count: Int, prefix: String = "v1", draft: Boolean = false,
        notes: String = "## 更新\n\n- **完整说明**") = JSONArray().apply {
        repeat(count) { index -> put(JSONObject().put("id", index + 1).put("tag_name", "$prefix.$index")
            .put("body", notes).put("draft", draft)
            .put("published_at", "2026-10-17T10:13:46Z")) }
    }.toString()

    @Test fun firstLoadFetchesOnlyOnePageAndOlderVersionsRemainAvailableOnDemand() {
        val requests = mutableListOf<Int>()
        val repository = ReleaseNotesRepository { page, _ ->
            requests += page
            ReleaseNotesRepository.Response(body(if (page == 1) pageSize else 3))
        }
        val first = repository.load(1)
        assertEquals(pageSize, first.notes.size)
        assertEquals(2, first.nextPage)
        assertEquals(listOf(1), requests)
        assertNull(repository.load(2).nextPage)
        assertEquals(listOf(1, 2), requests)
    }

    @Test fun everyReadSendsTheEtagForItsOwnPageAnd304ReusesTheResult() {
        val requests = mutableListOf<Pair<Int, String?>>()
        val repository = ReleaseNotesRepository { page, etag ->
            requests += page to etag
            if (etag != null) ReleaseNotesRepository.Response(notModified = true)
            else ReleaseNotesRepository.Response(body(pageSize), "etag-$page")
        }
        val first = repository.load(1)
        val older = repository.load(2)
        assertSame(first, repository.load(1))
        assertSame(older, repository.load(2))
        assertEquals(listOf(1 to null, 2 to null, 1 to "etag-1", 2 to "etag-2"), requests)
    }

    @Test fun failedOlderPageCanBeRetriedWithoutDroppingTheFirstPage() {
        var failures = 1
        val repository = ReleaseNotesRepository { page, etag ->
            when {
                etag != null -> ReleaseNotesRepository.Response(notModified = true)
                page == 2 && failures-- > 0 -> error("网络暂时不可用")
                else -> ReleaseNotesRepository.Response(body(if (page == 1) pageSize else 1), "etag-$page")
            }
        }
        val first = repository.load(1)
        assertTrue(runCatching { repository.load(2) }.isFailure)
        assertSame(first, repository.load(1))
        assertEquals(1, repository.load(2).notes.size)
    }

    @Test fun editedBodiesOnTheFirstAndOlderPagesAppearOnTheNextReadWithoutChangingVersions() {
        val published = mutableMapOf(1 to "原始说明", 2 to "旧版说明")
        val requests = mutableListOf<Pair<Int, String?>>()
        val repository = ReleaseNotesRepository { page, etag ->
            requests += page to etag
            val notes = published.getValue(page)
            if (etag == notes) ReleaseNotesRepository.Response(notModified = true)
            else ReleaseNotesRepository.Response(body(if (page == 1) pageSize else 1, "v$page", notes = notes), notes)
        }
        val first = repository.load(1)
        val older = repository.load(2).notes.single()
        published[2] = "旧版说明已编辑"
        assertSame(first, repository.load(1))
        assertEquals(older.copy(notes = "旧版说明已编辑"), repository.load(2).notes.single())

        published[1] = "原始说明已编辑"
        assertEquals(first.notes.first().copy(notes = "原始说明已编辑"), repository.load(1).notes.first())
        assertEquals(older.copy(notes = "旧版说明已编辑"), repository.load(2).notes.single())
        assertEquals(listOf(1 to null, 2 to null, 1 to "原始说明", 2 to "旧版说明",
            1 to "原始说明", 2 to "旧版说明已编辑"), requests)
    }

    @Test fun draftOnlyPagesDoNotHideLaterHistoryAndPublishedDatesAndFullMarkdownSurvive() {
        val markdown = "# 新增\n\n" + "- **长说明**与 `代码`。\n".repeat(300)
        val repository = ReleaseNotesRepository { page, _ ->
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
        var calls = 0
        val etags = mutableListOf<String?>()
        val repository = ReleaseNotesRepository { _, etag ->
            etags += etag
            when (calls++) {
                0 -> ReleaseNotesRepository.Response("[{\"tag_name\":\"v1\",\"published_at\":\"invalid\"}]", "first")
                1 -> ReleaseNotesRepository.Response("invalid JSON", "broken")
                else -> ReleaseNotesRepository.Response(notModified = true)
            }
        }
        val first = repository.load(1)
        assertNull(first.notes.single().publishedAt)
        assertEquals(first.copy(offline = true, failure = ReleaseUpdates.CheckFailure.INVALID_METADATA), repository.load(1))
        assertSame(first, repository.load(1))
        assertEquals(listOf(null, "first", "first"), etags)
        assertTrue(runCatching { repository.load(0) }.isFailure)
    }

    @Test fun firstOfflineOpenUsesBundledGitHubNotesThenRetriesWithoutAnEtag() {
        val requests = mutableListOf<String?>()
        val repository = ReleaseNotesRepository(bundledNotes = { body(1, "v5.0", notes = "随包发布说明") }) { _, etag ->
            requests += etag
            if (requests.size == 1) throw java.net.SocketTimeoutException()
            ReleaseNotesRepository.Response(body(1, "v5.0", notes = "GitHub 编辑后的说明"), "fresh")
        }
        val offline = repository.load(1)
        assertTrue(offline.offline)
        assertEquals(ReleaseUpdates.CheckFailure.TIMEOUT, offline.failure)
        assertEquals("随包发布说明", offline.notes.single().notes)
        assertNull(offline.nextPage)
        val online = repository.load(1)
        assertFalse(online.offline)
        assertEquals("GitHub 编辑后的说明", online.notes.single().notes)
        assertEquals(listOf(null, null), requests)
    }

    @Test fun offlineRestartKeepsTheLastGoodNotesAndConditionalRequests() {
        val file = files.root.resolve("stored-notes.json")
        val bundled = { body(1, notes = "旧的随包说明") }
        val first = ReleaseNotesRepository(file, bundled) { _, _ ->
            ReleaseNotesRepository.Response(body(pageSize, notes = "最近读取的说明"), "first")
        }.load(1)
        val etags = mutableListOf<String?>()
        val reopened = ReleaseNotesRepository(file, bundled) { _, etag ->
            etags += etag
            when (etags.size) {
                1 -> error("GitHub HTTP 503")
                2 -> ReleaseNotesRepository.Response(notModified = true)
                else -> ReleaseNotesRepository.Response(body(1, notes = "修改后的说明"), "edited")
            }
        }
        assertEquals(first.copy(nextPage = null, offline = true, failure = ReleaseUpdates.CheckFailure.OTHER), reopened.load(1))
        assertEquals(first, reopened.load(1))
        assertEquals("修改后的说明", reopened.load(1).notes.single().notes)
        assertEquals(listOf("first", "first", "first"), etags)
        val latest = ReleaseNotesRepository(file, bundled) { _, etag ->
            assertEquals("edited", etag)
            error("离线")
        }.load(1)
        assertEquals("修改后的说明", latest.notes.single().notes)
    }
}
