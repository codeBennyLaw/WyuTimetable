package cn.wyu.timetable.update

import org.json.JSONArray
import java.time.Instant

/** 日志按页读取，由窗口连续加载全部；每页独立缓存，失败保留已加载内容。 */
internal class ReleaseNotesRepository(
    private val now: () -> Long,
    private val fetch: (page: Int, etag: String?) -> Response
) {
    companion object {
        const val PAGE_SIZE = 100
        private const val CACHE_MS = 2 * 60 * 1000L
    }

    data class Response(val body: String? = null, val etag: String? = null, val notModified: Boolean = false)
    private data class Cached(val page: ReleaseUpdates.NotesPage, val etag: String?, val loadedAt: Long)
    private val cache = mutableMapOf<Int, Cached>()

    @Synchronized fun clear() = cache.clear()

    @Synchronized fun load(page: Int): ReleaseUpdates.NotesPage {
        require(page > 0)
        val time = now()
        val previous = cache[page]
        if (previous != null && time - previous.loadedAt in 0 until CACHE_MS) return previous.page
        val response = fetch(page, previous?.etag)
        val result = if (response.notModified) checkNotNull(previous).page else parse(checkNotNull(response.body), page)
        // 新版本会挤动后续分页的位置，首屏变化后不继续混用旧的后续页。
        if (page == 1 && previous != null && result != previous.page) cache.clear()
        cache[page] = Cached(result, if (response.notModified) response.etag ?: previous?.etag else response.etag, time)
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
