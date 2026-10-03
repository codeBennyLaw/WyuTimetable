package cn.wyu.timetable.update

import android.content.Context
import android.os.Build
import cn.wyu.timetable.BuildConfig
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.time.Instant

/** 私有仓库 Release。凭据只用于 api.github.com，下载重定向时不转发。 */
object ReleaseUpdates {
    const val REPOSITORY = "https://github.com/codeBennyLaw/WyuTimetable"
    private const val API = "https://api.github.com/repos/codeBennyLaw/WyuTimetable"
    private const val MAX_APK_SIZE = 100L * 1024 * 1024

    data class Update(val version: String, val notes: String, val assetId: Long,
        val size: Long, val digest: String, val publishedAt: Instant?)

    sealed interface Check {
        data class Available(val update: Update) : Check
        data object Current : Check
    }

    data class ReleaseNote(val version: String, val notes: String)

    /** 获取全部已发布 Release 的文字说明，按 GitHub 返回的时间倒序分页读取。 */
    fun releaseNotes(): List<ReleaseNote> {
        check(BuildConfig.GITHUB_RELEASE_TOKEN.isNotBlank()) { "未配置仓库访问凭据" }
        val result = mutableListOf<ReleaseNote>()
        var page = 1
        while (true) {
            val connection = request("$API/releases?per_page=100&page=$page", "application/vnd.github+json")
            val releases = try {
                JSONArray(connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() })
            } finally { connection.disconnect() }
            for (index in 0 until releases.length()) {
                val release = releases.optJSONObject(index) ?: continue
                if (release.optBoolean("draft")) continue
                val version = release.optString("tag_name").ifBlank { release.optString("name") }
                result += ReleaseNote(version, release.optString("body"))
            }
            if (releases.length() < 100) return result
            page++
        }
    }

    fun check(): Check {
        if (BuildConfig.GITHUB_RELEASE_TOKEN.isBlank()) return Check.Current
        return try {
            val connection = request("$API/releases/latest", "application/vnd.github+json")
            val release = try {
                JSONObject(connection.inputStream.use { it.readBytes().toString(Charsets.UTF_8) })
            } finally { connection.disconnect() }
            val version = release.optString("tag_name").removePrefix("v")
            if (!isNewer(version, BuildConfig.VERSION_NAME)) return Check.Current
            val assets = release.optJSONArray("assets") ?: return Check.Current
            val releaseAssets = (0 until assets.length()).mapNotNull { assets.optJSONObject(it) }
            val asset = releaseAssets.firstOrNull { it.optString("name") == releaseApkName(version) }
                ?: return Check.Current
            val digest = asset.optString("digest").removePrefix("sha256:")
            val size = asset.optLong("size")
            if (digest.length != 64 || !digest.all { it in "0123456789abcdefABCDEF" } ||
                size !in 1..MAX_APK_SIZE || asset.optLong("id") <= 0) return Check.Current
            val publishedAt = runCatching { Instant.parse(release.optString("published_at")) }.getOrNull()
            Check.Available(Update(version, release.optString("body"), asset.getLong("id"),
                size, digest.lowercase(), publishedAt))
        } catch (_: Exception) { Check.Current }
    }

    /** 只接受与 Release 标签版本匹配的 APK，不回退到未标版本的附件。 */
    private fun releaseApkName(version: String) =
        "WyuTimetable-release-v-${version.replace('.', '-')}.apk"

    /** 只有明确拿到比本机高的版本，才认为有更新。 */
    internal fun isNewer(remote: String, local: String): Boolean {
        fun parse(value: String): List<Int>? {
            val parts = value.split('.')
            if (parts.isEmpty() || parts.size > 4 || parts.any { it.isEmpty() || !it.all(Char::isDigit) }) return null
            return parts.map { it.toIntOrNull() ?: return null }
        }
        val a = parse(remote) ?: return false
        val b = parse(local) ?: return false
        return (0 until maxOf(a.size, b.size)).firstNotNullOfOrNull { index ->
            val delta = a.getOrElse(index) { 0 }.compareTo(b.getOrElse(index) { 0 })
            if (delta == 0) null else delta > 0
        } ?: false
    }

    fun download(context: Context, update: Update, onProgress: (Int) -> Unit): File {
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        val target = File(dir, releaseApkName(update.version))
        val part = File(dir, "app-release.part.apk")
        part.delete()
        try {
            val response = request("$API/releases/assets/${update.assetId}", "application/octet-stream")
            try {
                response.inputStream.use { input ->
                    part.outputStream().buffered().use { output ->
                        val digest = MessageDigest.getInstance("SHA-256")
                        val buffer = ByteArray(64 * 1024)
                        var received = 0L
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            received += count
                            if (received > MAX_APK_SIZE || received > update.size) error("文件大小不符")
                            digest.update(buffer, 0, count)
                            output.write(buffer, 0, count)
                            onProgress((received * 100 / update.size).toInt().coerceAtMost(99))
                        }
                        val actual = digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
                        if (received != update.size || actual != update.digest) error("下载校验失败")
                    }
                }
            } finally {
                response.disconnect()
            }
            // 防止服务端返回了同名但非本应用的安装包。
            val info = context.packageManager.getPackageArchiveInfo(part.absolutePath, 0)
            @Suppress("DEPRECATION")
            val versionCode = if (Build.VERSION.SDK_INT >= 28) info?.longVersionCode else info?.versionCode?.toLong()
            if (info?.packageName != context.packageName || versionCode == null ||
                versionCode <= BuildConfig.VERSION_CODE) error("安装包版本或包名不符")
            target.delete()
            if (!part.renameTo(target)) error("保存安装包失败")
            return target
        } catch (e: Exception) {
            part.delete()
            throw e
        }
    }

    private fun request(address: String, accept: String): HttpURLConnection {
        var next = address
        repeat(5) { index ->
            val url = URL(next)
            require(url.protocol == "https")
            val connection = url.openConnection() as HttpURLConnection
            connection.connectTimeout = 10_000
            connection.readTimeout = 30_000
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("Accept", accept)
            connection.setRequestProperty("User-Agent", "WyuTimetable/${BuildConfig.VERSION_NAME}")
            connection.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            if (index == 0 && url.host == "api.github.com") {
                connection.setRequestProperty("Authorization", "Bearer ${BuildConfig.GITHUB_RELEASE_TOKEN}")
            }
            val status = connection.responseCode
            if (status == 301 || status == 302 || status == 303 || status == 307 || status == 308) {
                next = URL(url, connection.getHeaderField("Location") ?: error("缺少下载地址")).toString()
                connection.disconnect()
            } else if (status in 200..299) {
                return connection
            } else {
                connection.disconnect()
                error("GitHub HTTP $status")
            }
        }
        error("下载跳转次数过多")
    }
}
