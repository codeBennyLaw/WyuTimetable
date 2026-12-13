package cn.wyu.timetable.net

import java.net.URL
import java.text.SimpleDateFormat
import java.util.Locale

/** 保存两个可信主机的 Cookie，并支持持久化。 */
class CookieJar {
    data class Entry(
        val domain: String,
        val name: String,
        val value: String,
        val path: String,
        val expiresAt: Long,
        val secure: Boolean,
        val hostOnly: Boolean = false
    )

    private val entries = linkedMapOf<String, Entry>()

    private fun key(domain: String, name: String, path: String) = "$domain|$name|$path"

    @Synchronized
    fun replaceAll(rows: List<Entry>) {
        entries.clear()
        val now = System.currentTimeMillis()
        rows.filter { it.expiresAt == 0L || it.expiresAt > now }
            .forEach { entries[key(it.domain, it.name, it.path)] = it }
    }

    @Synchronized
    fun snapshot(): List<Entry> = entries.values.toList()

    @Synchronized
    fun clear() = entries.clear()

    /** 按请求地址匹配域、路径及安全属性；同名 Cookie 优先发送更具体的路径。 */
    @Synchronized
    fun headerFor(url: URL): String? {
        val now = System.currentTimeMillis()
        val host = url.host.lowercase(Locale.US)
        val path = url.path.ifEmpty { "/" }
        return entries.values.asSequence().filter { cookie ->
            !isExpired(cookie, now) &&
                (host == cookie.domain || !cookie.hostOnly && host.endsWith(".${cookie.domain}")) &&
                (!cookie.secure || url.protocol == "https") &&
                (path == cookie.path || path.startsWith(cookie.path) &&
                    (cookie.path.endsWith('/') || path.getOrNull(cookie.path.length) == '/'))
        }.sortedByDescending { it.path.length }.map { "${it.name}=${it.value}" }
            .joinToString("; ").takeIf { it.isNotEmpty() }
    }

/** 保存响应中的 Set-Cookie。 */
    @Synchronized
    fun absorb(url: URL, setCookieHeaders: List<String>) {
        val now = System.currentTimeMillis()
        setCookieHeaders.forEach { header ->
            val parts = header.split(';').map { it.trim() }.filter { it.isNotEmpty() }
            val pair = parts.firstOrNull()?.split('=', limit = 2) ?: return@forEach
            val name = pair[0].trim()
            if (name.isEmpty()) return@forEach
            val value = pair.getOrNull(1).orEmpty()
            val host = url.host.lowercase(Locale.US)
            var domain = host
            var hostOnly = true
            val defaultPath = url.path.substringBeforeLast('/', "").ifEmpty { "/" }
            var path = defaultPath
            var maxAge: Long? = null
            var expiresAt = 0L
            var secure = false
            parts.drop(1).forEach { attr ->
                val kv = attr.split('=', limit = 2)
                when (kv[0].lowercase(Locale.US)) {
                    "domain" -> {
                        domain = kv.getOrNull(1).orEmpty().trim().removePrefix(".").lowercase(Locale.US)
                        hostOnly = false
                    }
                    "path" -> path = kv.getOrNull(1)?.trim()?.takeIf { it.startsWith('/') } ?: defaultPath
                    "max-age" -> maxAge = kv.getOrNull(1)?.toLongOrNull()
                    "expires" -> kv.getOrNull(1)?.let { expiresAt = parseHttpDate(it) }
                    "secure" -> secure = true
                }
            }
            if (domain.isBlank() || !hostMatches(host, domain)) return@forEach
            maxAge?.let { seconds ->
                expiresAt = if (seconds <= 0) 1L else now + seconds.coerceAtMost((Long.MAX_VALUE - now) / 1000) * 1000
            }
            val k = key(domain, name, path)
            if (value.isEmpty() || (expiresAt != 0L && expiresAt <= now)) entries.remove(k)
            else entries[k] = Entry(domain, name, value, path, expiresAt, secure, hostOnly)
        }
    }

    private fun hostMatches(host: String, domain: String): Boolean =
        host == domain || host.endsWith(".$domain")

    private fun parseHttpDate(value: String): Long = runCatching {
        SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US).parse(value)?.time ?: 0L
    }.getOrDefault(0L)

    fun isExpired(entry: Entry, now: Long = System.currentTimeMillis()): Boolean =
        entry.expiresAt != 0L && entry.expiresAt <= now
}
