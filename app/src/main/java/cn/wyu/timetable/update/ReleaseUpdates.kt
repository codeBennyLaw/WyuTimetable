package cn.wyu.timetable.update

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.telephony.TelephonyManager
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.BuildConfig
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap
import javax.net.ssl.SSLException

/** 两个私有发行版来源分别鉴权，重定向仅允许 HTTPS 且不携带认证。 */
object ReleaseUpdates {
    const val REPOSITORY = "https://github.com/codeBennyLaw/WyuTimetable"
    private const val API = "https://api.github.com/repos/codeBennyLaw/WyuTimetable"
    private const val GITEE_API = "https://gitee.com/api/v5/repos/BennyLaw/WyuTimetable"
    private const val MAX_APK_SIZE = 100L * 1024 * 1024
    private val notesRepository by lazy {
        val context = AppCore.context
        ReleaseNotesRepository(File(context.filesDir, "github-release-notes.json"), bundledNotes = {
            context.assets.open("github-release-notes.json").bufferedReader().use { it.readText() }
        }) { page, etag ->
            if (BuildConfig.GITHUB_RELEASE_TOKEN.isBlank())
                throw RequestFailure(CheckFailure.NOT_CONFIGURED, CheckFailure.NOT_CONFIGURED.label)
            val connection = request("$API/releases?per_page=${ReleaseNotesRepository.PAGE_SIZE}&page=$page",
                "application/vnd.github+json", etag, connectTimeout = 8_000, readTimeout = 12_000, revalidate = true)
            try {
                val unchanged = connection.responseCode == HttpURLConnection.HTTP_NOT_MODIFIED
                ReleaseNotesRepository.Response(
                    body = if (unchanged) null else connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() },
                    etag = connection.getHeaderField("ETag"), notModified = unchanged)
            } finally { connection.disconnect() }
        }
    }
    private data class Latest(val etag: String, val result: Check)
    private val latest = ConcurrentHashMap<Source, Latest>()

    enum class Source {
        GITHUB, GITEE;

        val fallback get() = if (this == GITHUB) GITEE else GITHUB
    }

    data class Update(val version: String, val notes: String, val assetId: Long,
        val size: Long, val digest: String, val publishedAt: Instant?,
        val source: Source = Source.GITHUB, val tag: String = "v$version", val releaseId: Long = 0)

    sealed interface Check {
        data class Available(val update: Update) : Check
        data object Current : Check
        data class Failed(val reason: CheckFailure, val newerVersion: String? = null) : Check
    }

    enum class CheckFailure(val label: String, val isWarning: Boolean = false) {
        TIMEOUT("检查超时"),
        CONNECTION("连接失败"),
        SECURE_CONNECTION("安全连接失败"),
        ACCESS("访问受限"),
        RATE_LIMIT("请求过频", isWarning = true),
        UNAVAILABLE("更新源不可用"),
        SERVER("更新服务异常"),
        INVALID_METADATA("更新信息异常"),
        MISSING_ASSET("安装包缺失", isWarning = true),
        NOT_CONFIGURED("更新未配置", isWarning = true),
        OTHER("检查失败")
    }

    private class RequestFailure(val reason: CheckFailure, message: String) : IOException(message)

    enum class DownloadFailure(val label: String, val isWarning: Boolean = false) {
        START("下载启动失败"),
        DETAILS("更新信息异常"),
        TIMEOUT("下载超时"),
        INTERRUPTED("下载中断"),
        CONNECTION("连接失败"),
        SECURE_CONNECTION("安全连接失败"),
        ACCESS("访问受限"),
        RATE_LIMIT("请求过频", true),
        MISSING("安装包不可用"),
        SERVER("下载服务异常"),
        SPACE("存储空间不足", true),
        WRITE("安装包未保存"),
        CORRUPTED("校验失败"),
        INVALID_APK("安装包无效"),
        PACKAGE("包名不匹配"),
        VERSION("版本不匹配"),
        SIGNATURE("安装签名不符"),
        OTHER("下载失败")
    }

    private class ArtifactFailure(val reason: DownloadFailure) : IllegalArgumentException(reason.label)

    internal fun downloadFailure(error: Throwable): DownloadFailure = when (error) {
        is ArtifactFailure -> error.reason
        is InterruptedException -> DownloadFailure.INTERRUPTED
        else -> when (checkFailure(error)) {
            CheckFailure.TIMEOUT -> DownloadFailure.TIMEOUT
            CheckFailure.CONNECTION -> DownloadFailure.CONNECTION
            CheckFailure.SECURE_CONNECTION -> DownloadFailure.SECURE_CONNECTION
            CheckFailure.ACCESS -> DownloadFailure.ACCESS
            CheckFailure.RATE_LIMIT -> DownloadFailure.RATE_LIMIT
            CheckFailure.UNAVAILABLE -> DownloadFailure.MISSING
            CheckFailure.SERVER -> DownloadFailure.SERVER
            else -> DownloadFailure.OTHER
        }
    }

    internal fun httpFailure(status: Int, remaining: String?, retryAfter: String?): CheckFailure = when {
        status == 429 || status == 403 && (remaining == "0" || !retryAfter.isNullOrBlank()) -> CheckFailure.RATE_LIMIT
        status == 401 || status == 403 -> CheckFailure.ACCESS
        status == 404 || status == 410 -> CheckFailure.UNAVAILABLE
        status == 408 || status == 504 -> CheckFailure.TIMEOUT
        status in 500..599 -> CheckFailure.SERVER
        else -> CheckFailure.OTHER
    }

    internal fun checkFailure(error: Throwable): CheckFailure = when (error) {
        is RequestFailure -> error.reason
        is SocketTimeoutException -> CheckFailure.TIMEOUT
        is SSLException -> CheckFailure.SECURE_CONNECTION
        is JSONException -> CheckFailure.INVALID_METADATA
        is IOException -> CheckFailure.CONNECTION
        else -> CheckFailure.OTHER
    }

    data class ReleaseNote(val version: String, val notes: String, val id: Long = 0, val publishedAt: Instant? = null)
    data class NotesPage(val notes: List<ReleaseNote>, val nextPage: Int?, val offline: Boolean = false,
        val failure: CheckFailure? = null)

    internal fun credentialSource(address: String): Source? = when {
        address.startsWith("$API/") -> Source.GITHUB
        address.startsWith("$GITEE_API/") -> Source.GITEE
        else -> null
    }

    /** 每页最多一百个版本，打开日志时逐页向 GitHub 确认是否有变化。 */
    fun releaseNotes(page: Int = 1): NotesPage = notesRepository.load(page)

    fun check(context: Context): Check {
        val country = runCatching {
            val connection = request("https://www.cloudflare.com/cdn-cgi/trace", "text/plain",
                connectTimeout = 1_500, readTimeout = 1_500)
            try {
                connection.inputStream.bufferedReader().useLines { lines ->
                    lines.take(32).firstOrNull { it.startsWith("loc=") }?.removePrefix("loc=")?.trim()
                }
            } finally { connection.disconnect() }
        }.getOrNull()
        val carrierCountry = if (country.isNullOrBlank()) runCatching {
            context.getSystemService(TelephonyManager::class.java)?.networkCountryIso
        }.getOrNull() else null
        return checkSources(preferredSource(country, carrierCountry, ZoneId.systemDefault().id), ::checkLatest)
    }

    internal fun preferredSource(egress: String?, carrier: String?, zone: String): Source {
        val country = sequenceOf(egress, carrier).filterNotNull().firstOrNull {
            it.matches(Regex("[A-Za-z]{2}")) && !it.equals("XX", ignoreCase = true)
        }
        return if (country?.equals("CN", ignoreCase = true) ?: (zone == "Asia/Shanghai")) Source.GITEE else Source.GITHUB
    }

    internal fun checkSources(preferred: Source, check: (Source) -> Check): Check {
        val first = check(preferred)
        if (first is Check.Available) return first
        val second = check(preferred.fallback)
        if (second is Check.Available) return second
        val firstVersion = (first as? Check.Failed)?.newerVersion
        val secondVersion = (second as? Check.Failed)?.newerVersion
        // 附件出错时保留已经确认的版本，避免被较旧镜像的结果盖住。
        if (secondVersion != null && (firstVersion == null || isNewer(secondVersion, firstVersion))) return second
        if (firstVersion != null) return first
        if (first is Check.Current || second is Check.Current) return Check.Current
        return if (first == Check.Failed(CheckFailure.NOT_CONFIGURED)) second else first
    }

    /** 304 只复用同一来源的上次响应。备用源也可发现尚未同步到首选源的版本。 */
    private fun checkLatest(source: Source): Check {
        if (sourceToken(source).isBlank()) return Check.Failed(CheckFailure.NOT_CONFIGURED)
        return try {
            val cached = latest[source]
            val connection = releaseRequest(source, "latest", cached?.etag)
            val result: Check
            val responseEtag: String?
            try {
                if (connection.responseCode == HttpURLConnection.HTTP_NOT_MODIFIED) {
                    result = checkNotNull(cached).result
                    responseEtag = cached.etag
                } else {
                    result = readRelease(connection, source)
                    responseEtag = connection.getHeaderField("ETag")
                }
            } finally { connection.disconnect() }
            // Gitee 的附件列表独立于发行版详情，不能凭详情的 ETag 复用附件。
            if (responseEtag != null && (result is Check.Current || result is Check.Available && source == Source.GITHUB)) {
                latest[source] = Latest(responseEtag, result)
            } else latest.remove(source)
            result
        } catch (error: Exception) { Check.Failed(checkFailure(error)) }
    }

    internal fun parseLatest(release: JSONObject, source: Source, installedVersion: String,
        readAttachments: ((Long) -> JSONArray)? = null): Check {
        val tag = release.optString("tag_name")
        val version = tag.removePrefix("v")
        if (release.optBoolean("draft") || release.optBoolean("prerelease") ||
            versionParts(version) == null) return Check.Failed(CheckFailure.INVALID_METADATA)
        if (!isNewer(version, installedVersion)) return Check.Current
        val releaseId = release.optLong("id")
        val invalid = Check.Failed(CheckFailure.INVALID_METADATA, version)
        val assets = if (source == Source.GITEE && readAttachments != null) {
            if (releaseId <= 0) return invalid
            try {
                readAttachments(releaseId)
            } catch (error: Exception) {
                return Check.Failed(checkFailure(error), version)
            }
        } else release.optJSONArray("assets") ?: return invalid
        val releaseAssets = (0 until assets.length()).mapNotNull { assets.optJSONObject(it) }
        val asset = releaseAssets.firstOrNull { it.optString("name") == releaseApkName(version) }
            ?: return Check.Failed(CheckFailure.MISSING_ASSET, version)
        val digest = if (asset.isNull("digest")) "" else asset.optString("digest").removePrefix("sha256:")
        val size = asset.optLong("size")
        val assetId = asset.optLong("id")
        val hasDigest = digest.matches(Regex("[0-9a-fA-F]{64}"))
        if (size !in 1..MAX_APK_SIZE || assetId <= 0 || (digest.isNotEmpty() && !hasDigest) ||
            (source == Source.GITHUB && !hasDigest) || (source == Source.GITEE && releaseId <= 0))
            return invalid
        val publishedAt = runCatching {
            Instant.parse(release.optString("published_at").ifBlank { release.optString("created_at") })
        }.getOrNull()
        return Check.Available(Update(version, release.optString("body"), assetId, size,
            digest.lowercase(), publishedAt, source, tag, releaseId))
    }

    private fun readRelease(connection: HttpURLConnection, source: Source): Check {
        val body = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        val release = JSONObject(body)
        return parseLatest(release, source, BuildConfig.VERSION_NAME) { releaseId ->
            // 发行版详情只列附件名称与网页链接。下载接口所需的附件 ID 和字节数来自附件列表。
            val attachments = releaseRequest(Source.GITEE, "$releaseId/attach_files")
            try {
                JSONArray(attachments.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() })
            } finally { attachments.disconnect() }
        }
    }

    private fun sourceToken(source: Source): String = when (source) {
        Source.GITHUB -> BuildConfig.GITHUB_RELEASE_TOKEN
        Source.GITEE -> BuildConfig.GITEE_RELEASE_TOKEN
    }

    private fun releaseRequest(source: Source, path: String, etag: String? = null): HttpURLConnection {
        val (api, accept) = when (source) {
            Source.GITHUB -> API to "application/vnd.github+json"
            Source.GITEE -> GITEE_API to "application/json"
        }
        return request("$api/releases/$path", accept, etag, connectTimeout = 4_000, readTimeout = 6_000)
    }

    /** 只接受与 Release 标签版本匹配的 APK，不回退到未标版本的附件。 */
    private fun releaseApkName(version: String) =
        "WyuTimetable-release-v-${version.replace('.', '-')}.apk"

    private fun versionParts(value: String): List<Int>? {
        val parts = value.split('.')
        if (parts.size > 4 || parts.any { it.isEmpty() || it.any { digit -> digit !in '0'..'9' } }) return null
        return parts.map { it.toIntOrNull() ?: return null }
    }

    /** 只有明确拿到比本机高的版本，才认为有更新。 */
    internal fun isNewer(remote: String, local: String): Boolean {
        val a = versionParts(remote) ?: return false
        val b = versionParts(local) ?: return false
        return (0 until maxOf(a.size, b.size)).firstNotNullOfOrNull { index ->
            val delta = a.getOrElse(index) { 0 }.compareTo(b.getOrElse(index) { 0 })
            if (delta == 0) null else delta > 0
        } ?: false
    }

    fun download(context: Context, update: Update, onProgress: (Int) -> Unit): File {
        return try {
            downloadFrom(context, update, onProgress)
        } catch (failure: Exception) {
            if (failure is InterruptedException || Thread.currentThread().isInterrupted) throw failure
            val fallback = sameVersion(update) ?: throw failure
            downloadFrom(context, fallback, onProgress)
        }
    }

    private fun sameVersion(update: Update): Update? {
        val source = update.source.fallback
        val otherTag = if (update.tag.startsWith("v")) update.version else "v${update.version}"
        for (tag in listOf(update.tag, otherTag)) {
            val candidate = runCatching {
                val connection = releaseRequest(source, "tags/$tag")
                try {
                    (readRelease(connection, source) as? Check.Available)?.update
                } finally { connection.disconnect() }
            }.getOrNull()
            if (candidate != null) return matchingFallback(update, candidate)
            if (Thread.currentThread().isInterrupted) throw InterruptedException()
        }
        return null
    }

    internal fun matchingFallback(selected: Update, candidate: Update): Update? {
        if (candidate.version != selected.version || candidate.source != selected.source.fallback) return null
        if (selected.digest.isNotEmpty() && candidate.digest.isNotEmpty() && selected.digest != candidate.digest) return null
        return candidate.copy(digest = selected.digest.ifEmpty { candidate.digest })
    }

    private fun downloadFrom(context: Context, update: Update, onProgress: (Int) -> Unit): File {
        val expectedSize = update.size
        if (expectedSize !in 1..MAX_APK_SIZE) throw ArtifactFailure(DownloadFailure.DETAILS)
        val dir = File(context.cacheDir, "updates")
        if (!dir.isDirectory && !dir.mkdirs()) throw ArtifactFailure(DownloadFailure.WRITE)
        if (dir.usableSpace < expectedSize) throw ArtifactFailure(DownloadFailure.SPACE)
        val target = File(dir, releaseApkName(update.version))
        // 取消后立即重试时，旧连接可能仍在退出，临时文件必须互相隔离。
        val part = saveArtifact { File.createTempFile("app-release-", ".part.apk", dir) }
        try {
            val address = when (update.source) {
                Source.GITHUB -> "$API/releases/assets/${update.assetId}"
                Source.GITEE -> "$GITEE_API/releases/${update.releaseId}/attach_files/${update.assetId}/download"
            }
            val response = request(address, "application/octet-stream")
            try {
                response.inputStream.use { input ->
                    saveArtifact { part.outputStream().buffered() }.use { output ->
                        val digest = MessageDigest.getInstance("SHA-256")
                        val buffer = ByteArray(64 * 1024)
                        var received = 0L
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            received += count
                            if (received > expectedSize) throw ArtifactFailure(DownloadFailure.CORRUPTED)
                            digest.update(buffer, 0, count)
                            saveArtifact { output.write(buffer, 0, count) }
                            onProgress((received * 100 / expectedSize).toInt().coerceAtMost(99))
                        }
                        val actual = digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
                        if (received != expectedSize ||
                            (update.digest.isNotEmpty() && actual != update.digest))
                            throw ArtifactFailure(DownloadFailure.CORRUPTED)
                        saveArtifact { output.flush() }
                    }
                }
            } finally {
                response.disconnect()
            }
            verifyApk(context, part, update.version)
            if (Thread.currentThread().isInterrupted) throw InterruptedException()
            target.delete()
            if (!part.renameTo(target)) throw ArtifactFailure(DownloadFailure.WRITE)
            return target
        } catch (e: Exception) {
            part.delete()
            throw e
        }
    }

    private inline fun <T> saveArtifact(write: () -> T): T = try {
        write()
    } catch (_: IOException) {
        throw ArtifactFailure(DownloadFailure.WRITE)
    }

    @Suppress("DEPRECATION")
    internal fun verifyApk(context: Context, file: File, version: String) {
        val modern = Build.VERSION.SDK_INT >= 28
        val flags = if (modern) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val pm = context.packageManager
        val archive = pm.getPackageArchiveInfo(file.absolutePath, flags) ?: throw ArtifactFailure(DownloadFailure.INVALID_APK)
        val installed = pm.getPackageInfo(context.packageName, flags)
        val code = if (modern) archive.longVersionCode else archive.versionCode.toLong()
        if (archive.packageName != context.packageName) throw ArtifactFailure(DownloadFailure.PACKAGE)
        if (archive.versionName != version || code <= BuildConfig.VERSION_CODE) throw ArtifactFailure(DownloadFailure.VERSION)
        val candidate = if (modern) archive.signingInfo?.apkContentsSigners else archive.signatures
        val current = if (modern) installed.signingInfo?.apkContentsSigners else installed.signatures
        if (candidate.isNullOrEmpty() || candidate.toSet() != current?.toSet()) throw ArtifactFailure(DownloadFailure.SIGNATURE)
    }

    private fun request(address: String, accept: String, etag: String? = null,
        connectTimeout: Int = 10_000, readTimeout: Int = 30_000, revalidate: Boolean = false): HttpURLConnection {
        var next = address
        repeat(5) { index ->
            val url = URL(next)
            require(url.protocol == "https")
            val connection = url.openConnection() as HttpURLConnection
            connection.connectTimeout = connectTimeout
            connection.readTimeout = readTimeout
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("Accept", accept)
            connection.setRequestProperty("User-Agent", "WyuTimetable/${BuildConfig.VERSION_NAME}")
            if (revalidate) connection.setRequestProperty("Cache-Control", "no-cache")
            if (index == 0) {
                if (url.host == "api.github.com") {
                    connection.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
                }
                val token = credentialSource(address)?.let(::sourceToken)
                if (!token.isNullOrBlank()) connection.setRequestProperty("Authorization", "Bearer $token")
                if (etag != null) connection.setRequestProperty("If-None-Match", etag)
            }
            val status = try {
                connection.responseCode
            } catch (error: Exception) {
                connection.disconnect()
                throw error
            }
            if (status == 301 || status == 302 || status == 303 || status == 307 || status == 308) {
                val location = connection.getHeaderField("Location")
                connection.disconnect()
                next = URL(url, location ?: error("缺少下载地址")).toString()
            } else if (status in 200..299 || (status == HttpURLConnection.HTTP_NOT_MODIFIED && etag != null)) {
                return connection
            } else {
                val reason = httpFailure(status, connection.getHeaderField("X-RateLimit-Remaining"),
                    connection.getHeaderField("Retry-After"))
                connection.disconnect()
                throw RequestFailure(reason, "${url.host} HTTP $status")
            }
        }
        error("下载跳转次数过多")
    }
}
