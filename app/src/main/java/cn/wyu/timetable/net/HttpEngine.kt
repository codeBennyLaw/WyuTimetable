package cn.wyu.timetable.net

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLEncoder
import kotlin.random.Random

/** 教务门户的一次 HTTP 请求。 */
data class HttpResponse(
    val status: Int,
    val body: String,
    val bytes: ByteArray,
    val headers: Map<String, List<String>>,
    val url: String
) {
    fun location(): String? = headers.entries.firstOrNull {
        it.key.equals("Location", ignoreCase = true)
    }?.value?.firstOrNull()

    internal fun requiresLogin(): Boolean = when {
        status == 401 -> true
        status in 300..399 -> LOGIN_LOCATION.containsMatchIn(location().orEmpty())
        else -> status == 200 && (body.contains("pwdEncryptSalt") || body.contains("login-form"))
    }

    companion object {
        private val LOGIN_LOCATION = Regex("(?:/authserver/login|/new/login)(?:[?/#]|$)")
    }

    override fun equals(other: Any?): Boolean =
        other is HttpResponse && other.status == status && other.url == url && other.body == body

    override fun hashCode(): Int = status * 31 + url.hashCode()
}

/** 统一处理 HTTPS、限速、重定向、Cookie 和风控拦截。 */
class HttpEngine(private val jar: CookieJar,
    private val openConnection: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection }) {
    class SessionExpired(message: String) : Exception(message)
    class WafBlocked internal constructor(message: String, internal val issue: PortalIssue) : Exception(message) {
        constructor(message: String) : this(message, PortalIssue.ACCESS)
    }
    class UntrustedUrl(message: String) : Exception(message)
    class ConnectionUnavailable internal constructor(internal val issue: PortalIssue, cause: Throwable? = null) :
        Exception(CONNECTION_MESSAGE, cause) {
        constructor(cause: Throwable? = null) : this(PortalIssue.connection(cause), cause)
    }
    internal class RequestBudgetExpired : Exception("刷新超时")
    class UnexpectedResponse : Exception("教务系统响应异常，请稍后重试")

    companion object {
        val allowedHosts = setOf("jxgl.wyu.edu.cn", "authserver.wyu.edu.cn")
        private const val cooldownMillis = 300_000L
        private val wafKeywords = listOf("禁止访问", "防火墙", "blocked", "access denied", "请求被拦截")
        const val CONNECTION_MESSAGE = "无法连接教务系统"
        private val maintenanceTitle = Regex(
            "<title[^>]*>[^<]*(?:维护|maintenance|服务暂停|service unavailable)[^<]*</title>", RegexOption.IGNORE_CASE)
        private val maintenanceMessages = listOf("系统维护中", "系统正在维护", "系统升级维护", "暂停对外访问", "系统暂停服务")
        private val requestDeadline = ThreadLocal<Long>()

        // 续期会使用新的 HttpEngine，同一次同步中的连接仍共享时限。
        internal fun <T> withRequestDeadline(deadline: Long, work: () -> T): T {
            val previous = requestDeadline.get()
            requestDeadline.set(if (previous == null) deadline else minOf(previous, deadline))
            try { return work() } finally {
                if (previous == null) requestDeadline.remove() else requestDeadline.set(previous)
            }
        }

        internal fun remainingMillis(limit: Int): Int {
            val deadline = requestDeadline.get() ?: return limit
            val remaining = deadline - System.nanoTime()
            if (remaining <= 0L) throw RequestBudgetExpired()
            return TimeUnit.NANOSECONDS.toMillis(remaining).coerceIn(1L, limit.toLong()).toInt()
        }

        fun failureMessage(error: Throwable): String =
            PortalIssue.from(error)?.let { if (it == PortalIssue.CONNECTION) CONNECTION_MESSAGE else it.label }
                ?: "教务系统响应异常，请稍后重试"
    }

    private val lock = Any()
    private var lastRequestAt = 0L
    @Volatile private var retired = false
    @Volatile private var cooldownIssue = PortalIssue.ACCESS
    internal var onCookiesChanged: (() -> Unit)? = null

    internal fun retire() { retired = true; jar.clear() }

    private fun requireActive() {
        if (retired) throw SessionExpired("登录会话已变化")
    }

    @Volatile
    var cooldownUntil = 0L
        private set

    fun coolingDown(): Boolean = System.currentTimeMillis() < cooldownUntil

    fun request(
        method: String,
        url: String,
        params: Map<String, String> = emptyMap(),
        referer: String? = null,
        contentType: String? = "application/x-www-form-urlencoded; charset=UTF-8"
    ): HttpResponse {
        val refresh = cn.wyu.timetable.sync.RefreshCancellation.current()
        refresh?.checkActive()
        requireActive()
        if (coolingDown()) throw WafBlocked("教务系统暂时拒绝请求，请约 5 分钟后再试", cooldownIssue)
        val parsed = runCatching { URI(url) }.getOrNull()
            ?: throw UntrustedUrl("不受信任的请求地址")
        if (parsed.scheme != "https" || parsed.host !in allowedHosts) throw UntrustedUrl("不受信任的请求地址")
        synchronized(lock) {
            refresh?.checkActive()
            val wait = (550L + Random.nextLong(451)) - (System.currentTimeMillis() - lastRequestAt)
            if (wait > 0) Thread.sleep(minOf(wait, remainingMillis(1000).toLong()))
            remainingMillis(1000)
            lastRequestAt = System.currentTimeMillis()
        }
        var connection: HttpURLConnection? = null
        try {
            val active = openConnection(URL(url)).also { connection = it; refresh?.attach(it) }
            active.requestMethod = method
            active.doOutput = method == "POST"
            active.connectTimeout = remainingMillis(15_000)
            active.readTimeout = remainingMillis(30_000)
            active.instanceFollowRedirects = false
            active.setRequestProperty(
                "User-Agent",
                "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"
            )
            active.setRequestProperty("Accept", "application/json, text/javascript, */*; q=0.01")
            active.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8")
            active.setRequestProperty("X-Requested-With", "XMLHttpRequest")
            active.setRequestProperty("Origin", "https://${parsed.host}")
            if (referer != null) active.setRequestProperty("Referer", referer)
            jar.headerFor(parsed.toURL())?.let { active.setRequestProperty("Cookie", it) }
            if (method == "POST" && contentType != null) active.setRequestProperty("Content-Type", contentType)
            if (method == "POST") active.outputStream.use { output ->
                val form = params.entries.joinToString("&") { "${enc(it.key)}=${enc(it.value)}" }
                output.write(form.toByteArray(Charsets.UTF_8))
            }
            remainingMillis(30_000)
            val status = active.responseCode
            val headers = active.headerFields.filterKeys { it != null }
            val stream = if (status in 200..299) active.inputStream else active.errorStream
            val bytes = stream?.use { input ->
                if (refresh == null && requestDeadline.get() == null) input.readBytes()
                else ByteArrayOutputStream().use { output ->
                    val buffer = ByteArray(8192)
                    while (true) {
                        refresh?.checkActive()
                        remainingMillis(30_000)
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                    }
                    output.toByteArray()
                }
            } ?: ByteArray(0)
            refresh?.checkActive()
            remainingMillis(30_000)
            requireActive()
            val cookies = headers.entries.filter { it.key.equals("Set-Cookie", ignoreCase = true) }.flatMap { it.value }
            if (cookies.isNotEmpty() && jar.absorb(parsed.toURL(), cookies)) onCookiesChanged?.invoke()
            val body = bytes.toString(Charsets.UTF_8)
            if (maintenanceTitle.containsMatchIn(body) ||
                (body.trimStart().startsWith("<") && maintenanceMessages.any { body.contains(it) }))
                throw ConnectionUnavailable(PortalIssue.MAINTENANCE)
            if (status == 429 || isWaf(status, body)) {
                val issue = if (status == 429) PortalIssue.BUSY else PortalIssue.ACCESS
                cooldownIssue = issue
                cooldownUntil = System.currentTimeMillis() + cooldownMillis
                throw WafBlocked("教务系统防火墙拦截了请求，已暂停 5 分钟", issue)
            }
            if (status in 500..599 || status == 408)
                throw ConnectionUnavailable(if (status == 408 || status == 504) PortalIssue.TIMEOUT else PortalIssue.SERVICE)
            if (status == 401) throw SessionExpired("登录会话已失效，请重新登录")
            return HttpResponse(status, body, bytes, headers, url)
        } catch (error: IOException) {
            refresh?.checkActive()
            throw ConnectionUnavailable(error)
        } finally {
            refresh?.release(connection)
            connection?.disconnect()
        }
    }

/** GET 请求并返回原始字节。 */
    fun bytes(url: String, referer: String? = null): HttpResponse =
        request("GET", url, referer = referer, contentType = null)

/** 手动跟随 3xx，确保每跳都保存 Cookie。 */
    fun followRedirects(first: HttpResponse, maxHops: Int = 5): HttpResponse {
        var current = first
        var currentUrl = first.url
        var hops = 0
        while (current.status in 300..399 && hops < maxHops) {
            val location = current.location() ?: break
            currentUrl = URI(currentUrl).resolve(location).toString()
            current = request("GET", currentUrl, contentType = null)
            hops++
        }
        return current
    }

    private fun isWaf(status: Int, body: String): Boolean {
        val smallBody = body.length in 0 until 200
        val keyword = wafKeywords.any { body.contains(it) }
        val titleBlocked = Regex("<title>[^<]*(禁止|拦截|blocked)", RegexOption.IGNORE_CASE).containsMatchIn(body)
        return ((status == 403 || status == 429) && (smallBody || keyword || titleBlocked)) ||
            ((status == 502 || status == 503) && (keyword || titleBlocked))
    }

    private fun enc(value: String) = URLEncoder.encode(value, Charsets.UTF_8.name())
}
