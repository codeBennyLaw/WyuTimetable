package cn.wyu.timetable.update

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.time.Instant

/** 每次读取都向 GitHub 确认该页是否变化，未改变时复用已解析的正文。 */
internal class ReleaseNotesRepository(
    private val firstPageFile: File? = null,
    private val bundledNotes: () -> String? = { null },
    private val fetch: (page: Int, etag: String?) -> Response
) {
    companion object {
        const val PAGE_SIZE = 100
    }

    data class Response(val body: String? = null, val etag: String? = null, val notModified: Boolean = false)
    private data class Cached(val page: ReleaseUpdates.NotesPage, val etag: String?)
    private val cache = mutableMapOf<Int, Cached>()

    @Synchronized fun load(page: Int): ReleaseUpdates.NotesPage {
        require(page > 0)
        val previous = cache[page] ?: if (page == 1) readFirstPage()?.also { cache[page] = it } else null
        try {
            val response = fetch(page, previous?.etag)
            val updated = if (response.notModified) {
                val cached = checkNotNull(previous)
                cached.copy(etag = response.etag ?: cached.etag)
            } else Cached(parse(JSONArray(checkNotNull(response.body)), page), response.etag)
            cache[page] = updated
            if (page == 1 && (!response.notModified || updated != previous)) saveFirstPage(updated)
            return updated.page
        } catch (error: Exception) {
            if (page != 1 || error is InterruptedException || Thread.currentThread().isInterrupted) throw error
            val fallback = previous?.page?.takeIf { it.notes.isNotEmpty() }
                ?: runCatching { bundledNotes()?.let { parse(JSONArray(it), 1) } }.getOrNull()
            return fallback?.takeIf { it.notes.isNotEmpty() }?.copy(
                nextPage = null, offline = true, failure = ReleaseUpdates.checkFailure(error)) ?: throw error
        }
    }

    private fun readFirstPage(): Cached? = firstPageFile?.let { file ->
        runCatching {
            val json = JSONObject(file.readText())
            val page = parse(json.getJSONArray("notes"), 1)
                .copy(nextPage = if (json.optBoolean("hasMore")) 2 else null)
            Cached(page, json.optString("etag").ifBlank { null })
        }.getOrNull()
    }

    private fun saveFirstPage(entry: Cached) {
        val file = firstPageFile ?: return
        val temporary = File(file.parentFile, "${file.name}.tmp")
        runCatching {
            val notes = JSONArray()
            entry.page.notes.forEach { note ->
                notes.put(JSONObject().put("id", note.id).put("tag_name", note.version)
                    .put("body", note.notes).put("published_at", note.publishedAt?.toString()))
            }
            temporary.writeText(JSONObject().put("notes", notes).put("etag", entry.etag)
                .put("hasMore", entry.page.nextPage != null).toString())
            Files.move(temporary.toPath(), file.toPath(), REPLACE_EXISTING, ATOMIC_MOVE)
        }
        temporary.delete()
    }

    private fun parse(releases: JSONArray, page: Int): ReleaseUpdates.NotesPage {
        val notes = buildList {
            for (index in 0 until releases.length()) {
                val release = releases.optJSONObject(index) ?: continue
                if (release.optBoolean("draft")) continue
                val version = release.optString("tag_name").ifBlank { release.optString("name") }
                if (version.isBlank()) continue
                add(ReleaseUpdates.ReleaseNote(version, release.optString("body"), release.optLong("id"),
                    runCatching { Instant.parse(release.optString("published_at")) }.getOrNull()))
            }
        }
        // 按原始条数判断后续页，草稿或异常记录被过滤后也不能提前结束历史。
        return ReleaseUpdates.NotesPage(notes, if (releases.length() == PAGE_SIZE) page + 1 else null)
    }
}
