package cn.wyu.timetable.update

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.time.Instant

/** 每次读取都请求 GitHub，离线时可浏览本机最近成功读取的日志。 */
internal class ReleaseNotesRepository(
    private val cacheFile: File? = null,
    private val fetch: (page: Int) -> String
) {
    companion object {
        const val PAGE_SIZE = 100
    }

    private val cache by lazy { readCache() }

    @Synchronized fun load(page: Int): ReleaseUpdates.NotesPage {
        require(page > 0)
        val updated = try {
            parse(JSONArray(fetch(page)), page)
        } catch (error: Exception) {
            if (page != 1 || error is InterruptedException || Thread.currentThread().isInterrupted) throw error
            val notes = generateSequence(cache[1]) { it.nextPage?.let(cache::get) }.flatMap { it.notes.asSequence() }.toList()
            if (notes.isEmpty()) throw error
            return ReleaseUpdates.NotesPage(notes, nextPage = null, offline = true, failure = ReleaseUpdates.checkFailure(error))
        }
        val previous = cache[page]
        if (updated == previous) return updated
        // 版本增删或换序会移动后续分页，离线时不能再拼接旧的后续页。
        if (updated.nextPage != previous?.nextPage ||
            updated.notes.map { it.id to it.version } != previous?.notes?.map { it.id to it.version }) {
            cache.keys.removeAll { it > page }
        }
        cache[page] = updated
        saveCache()
        return updated
    }

    private fun readCache(): MutableMap<Int, ReleaseUpdates.NotesPage> = runCatching {
        val json = JSONObject(cacheFile?.readText() ?: return mutableMapOf())
        // 旧版只缓存第一页，仍然是设备曾从 GitHub 取得的有效日志。
        val pages = json.optJSONObject("pages") ?: JSONObject().put("1", json)
        pages.keys().asSequence().associateTo(mutableMapOf()) { key ->
            val page = key.toInt()
            val data = pages.getJSONObject(key)
            page to parse(data.getJSONArray("notes"), page)
                .copy(nextPage = if (data.optBoolean("hasMore")) page + 1 else null)
        }
    }.getOrElse { mutableMapOf() }

    private fun saveCache() {
        val file = cacheFile ?: return
        val temporary = File(file.parentFile, "${file.name}.tmp")
        runCatching {
            val pages = JSONObject()
            cache.forEach { (page, entry) ->
                val notes = JSONArray()
                entry.notes.forEach { note ->
                    notes.put(JSONObject().put("id", note.id).put("tag_name", note.version)
                        .put("body", note.notes).put("published_at", note.publishedAt?.toString()))
                }
                pages.put(page.toString(), JSONObject().put("notes", notes).put("hasMore", entry.nextPage != null))
            }
            temporary.writeText(JSONObject().put("pages", pages).toString())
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
