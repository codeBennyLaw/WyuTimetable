package cn.wyu.timetable

import cn.wyu.timetable.update.ReleaseNotesRepository
import cn.wyu.timetable.update.ReleaseUpdates
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.net.SocketTimeoutException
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
        val repository = ReleaseNotesRepository { page ->
            requests += page
            body(if (page == 1) pageSize else 3)
        }
        val first = repository.load(1)
        assertEquals(pageSize, first.notes.size)
        assertEquals(2, first.nextPage)
        assertEquals(listOf(1), requests)
        assertNull(repository.load(2).nextPage)
        assertEquals(listOf(1, 2), requests)
    }

    @Test fun failedOlderPageCanBeRetriedWithoutDroppingTheFirstPage() {
        var failures = 1
        val repository = ReleaseNotesRepository { page ->
            if (page == 2 && failures-- > 0) throw SocketTimeoutException()
            body(if (page == 1) pageSize else 1)
        }
        val first = repository.load(1)
        assertTrue(runCatching { repository.load(2) }.isFailure)
        assertEquals(first, repository.load(1))
        assertEquals(1, repository.load(2).notes.size)
    }

    @Test fun editedBodiesOnTheFirstAndOlderPagesAppearOnTheNextReadWithoutChangingVersions() {
        val published = mutableMapOf(1 to "原始说明", 2 to "旧版说明")
        val requests = mutableListOf<Int>()
        val repository = ReleaseNotesRepository { page ->
            requests += page
            body(if (page == 1) pageSize else 1, "v$page", notes = published.getValue(page))
        }
        val first = repository.load(1)
        val older = repository.load(2).notes.single()
        published[2] = "旧版说明已编辑"
        assertEquals(first, repository.load(1))
        assertEquals(older.copy(notes = "旧版说明已编辑"), repository.load(2).notes.single())

        published[1] = "原始说明已编辑"
        assertEquals(first.notes.first().copy(notes = "原始说明已编辑"), repository.load(1).notes.first())
        assertEquals(older.copy(notes = "旧版说明已编辑"), repository.load(2).notes.single())
        assertEquals(listOf(1, 2, 1, 2, 1, 2), requests)
    }

    @Test fun draftOnlyPagesDoNotHideLaterHistoryAndPublishedDatesAndFullMarkdownSurvive() {
        val markdown = "# 新增\n\n" + "- **长说明**与 `代码`。\n".repeat(300)
        val repository = ReleaseNotesRepository { page ->
            if (page == 1) body(pageSize, draft = true) else JSONArray().put(JSONObject()
                .put("id", 33).put("tag_name", "").put("name", "v2.3.4")
                .put("body", markdown).put("published_at", "2026-10-17T10:13:46Z")).toString()
        }
        assertTrue(repository.load(1).notes.isEmpty())
        assertEquals(2, repository.load(1).nextPage)
        val release = repository.load(2).notes.single()
        assertEquals("v2.3.4", release.version)
        assertEquals(markdown, release.notes)
        assertEquals(33L, release.id)
        assertEquals(Instant.parse("2026-10-17T10:13:46Z"), release.publishedAt)
    }

    @Test fun malformedResponsesKeepTheLastSuccessfulNotesAndInvalidDatesAreOptional() {
        val firstResponse = "[{\"tag_name\":\"v1\",\"published_at\":\"invalid\"}]"
        var calls = 0
        val repository = ReleaseNotesRepository { _ ->
            if (calls++ == 1) "invalid JSON" else firstResponse
        }
        val first = repository.load(1)
        assertNull(first.notes.single().publishedAt)
        assertEquals(first.copy(offline = true, failure = ReleaseUpdates.CheckFailure.INVALID_METADATA), repository.load(1))
        assertEquals(first, repository.load(1))
        assertTrue(runCatching { repository.load(0) }.isFailure)
    }

    @Test fun firstOfflineOpenFailsAndTheNextSuccessfulReadCreatesTheCache() {
        val file = files.root.resolve("stored-notes.json")
        var requests = 0
        val repository = ReleaseNotesRepository(file) {
            if (++requests == 1) throw SocketTimeoutException()
            body(1, "v5.0", notes = "GitHub 编辑后的说明")
        }
        assertThrows(SocketTimeoutException::class.java) { repository.load(1) }
        assertFalse(file.exists())
        val online = repository.load(1)
        assertFalse(online.offline)
        assertEquals("GitHub 编辑后的说明", online.notes.single().notes)
        assertTrue(file.exists())
        assertEquals(2, requests)
    }

    @Test fun offlineRestartReadsAllPersistedPagesAndKeepsEditsToTheSameRelease() {
        val file = files.root.resolve("stored-notes.json")
        var latest = "最初的说明"
        val repository = ReleaseNotesRepository(file) { page ->
            if (page == 1) body(pageSize, notes = latest) else body(1, "v0", notes = "更早的说明")
        }
        repository.load(1)
        val earlier = repository.load(2).notes.single()
        latest = "GitHub 编辑后的说明"
        repository.load(1)
        val offline = ReleaseNotesRepository(file) { throw SocketTimeoutException() }.load(1)
        assertTrue(offline.offline)
        assertEquals(ReleaseUpdates.CheckFailure.TIMEOUT, offline.failure)
        assertNull(offline.nextPage)
        assertEquals(pageSize + 1, offline.notes.size)
        assertEquals(latest, offline.notes.first().notes)
        assertEquals(earlier, offline.notes.last())
    }

    @Test fun paginationShiftDropsTheObsoleteCachedTail() {
        val file = files.root.resolve("stored-notes.json")
        var latest = "v1"
        val repository = ReleaseNotesRepository(file) { page ->
            if (page == 1) body(pageSize, latest) else body(1, "v0")
        }
        repository.load(1)
        repository.load(2)
        latest = "v2"
        val current = repository.load(1)
        val offline = ReleaseNotesRepository(file) { throw SocketTimeoutException() }.load(1)
        assertEquals(current.notes, offline.notes)
    }

    @Test fun offlineUpgradeCanReadThePreviousDeviceCache() {
        val file = files.root.resolve("stored-notes.json")
        file.writeText(JSONObject().put("notes", JSONArray(body(1))).put("etag", "old-etag").toString())
        val offline = ReleaseNotesRepository(file) { throw SocketTimeoutException() }.load(1)
        assertTrue(offline.offline)
        assertEquals("v1.0", offline.notes.single().version)
    }
}
