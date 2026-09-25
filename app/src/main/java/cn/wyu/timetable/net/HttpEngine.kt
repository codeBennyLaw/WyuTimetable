package cn.wyu.timetable.net

import java.io.BufferedReader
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

    override fun equals(other: Any?): Boolean =
        other is HttpResponse && other.status == status && other.url == url && other.body == body

    override fun hashCode(): Int = status * 31 + url.hashCode()
}

/** 统一处理 HTTPS、限速、重定向、Cookie 和风控拦截。 */
class HttpEngine(private val jar: CookieJar) {
    class SessionExpired(message: String) : Exception(message)
    class WafBlocked(message: String) : Exception(message)
    class UntrustedUrl(message: String) : Exception(message)

    companion object {
        val allowedHosts = setOf("jxgl.wyu.edu.cn", "authserver.wyu.edu.cn")
        private const val cooldownMillis = 300_000L
        private val wafKeywords = listOf("禁止访问", "防火墙", "blocked", "access denied", "请求被拦截")
    }

    private val lock = Any()
    private var lastRequestAt = 0L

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
        if (coolingDown()) throw WafBlocked("教务系统暂时拒绝请求，请约 5 分钟后再试")
        val parsed = runCatching { URI(url) }.getOrNull()
            ?: throw UntrustedUrl("不受信任的请求地址")
        if (parsed.scheme != "https" || parsed.host !in allowedHosts) throw UntrustedUrl("不受信任的请求地址")
        synchronized(lock) {
            val wait = (550L + Random.nextLong(451)) - (System.currentTimeMillis() - lastRequestAt)
            if (wait > 0) Thread.sleep(wait)
            lastRequestAt = System.currentTimeMillis()
        }
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = method
            connection.doOutput = method == "POST"
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            connection.instanceFollowRedirects = false
            connection.setRequestProperty(
                "User-Agent",
                "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"
            )
            connection.setRequestProperty("Accept", "application/json, text/javascript, */*; q=0.01")
            connection.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8")
            connection.setRequestProperty("X-Requested-With", "XMLHttpRequest")
            connection.setRequestProperty("Origin", "https://${parsed.host}")
            if (referer != null) connection.setRequestProperty("Referer", referer)
            jar.headerFor(parsed.host)?.let { connection.setRequestProperty("Cookie", it) }
            if (method == "POST" && contentType != null) connection.setRequestProperty("Content-Type", contentType)
            if (method == "POST") connection.outputStream.use { output ->
                val form = params.entries.joinToString("&") { "${enc(it.key)}=${enc(it.value)}" }
                output.write(form.toByteArray(Charsets.UTF_8))
            }
            val status = connection.responseCode
            val headers = connection.headerFields.filterKeys { it != null }
            connection.headerFields?.get("Set-Cookie")?.let { jar.absorb(URL(url), it) }
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val bytes = stream?.use { it.readBytes() } ?: ByteArray(0)
            val body = bytes.toString(Charsets.UTF_8)
            if (isWaf(status, body)) {
                cooldownUntil = System.currentTimeMillis() + cooldownMillis
                throw WafBlocked("教务系统防火墙拦截了请求，已暂停 5 分钟")
            }
            if (status == 401) throw SessionExpired("登录会话已失效，请重新登录")
            return HttpResponse(status, body, bytes, headers, url)
        } finally {
            connection.disconnect()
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
        return (status == 403 || status == 429 || status == 502 || status == 503) && (smallBody || keyword || titleBlocked)
    }

    private fun enc(value: String) = URLEncoder.encode(value, Charsets.UTF_8.name())
}
