package cn.wyu.timetable.update

import org.json.JSONArray
import java.time.Instant

/** 每次读取都向 GitHub 确认该页是否变化，未改变时复用已解析的正文。 */
internal class ReleaseNotesRepository(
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
        val previous = cache[page]
        val response = fetch(page, previous?.etag)
        val result = if (response.notModified) checkNotNull(previous).page else parse(checkNotNull(response.body), page)
        cache[page] = Cached(result, if (response.notModified) response.etag ?: previous?.etag else response.etag)
        return result
    }

    private fun parse(body: String, page: Int): ReleaseUpdates.NotesPage {
        val releases = JSONArray(body)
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
