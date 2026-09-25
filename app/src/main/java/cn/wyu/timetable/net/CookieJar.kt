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
        val secure: Boolean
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

/** 获取主机对应的 Cookie 请求头。 */
    @Synchronized
    fun headerFor(host: String): String? {
        val now = System.currentTimeMillis()
        val matched = entries.values.filter { cookie ->
            (cookie.expiresAt == 0L || cookie.expiresAt > now) && hostMatches(host, cookie.domain)
        }
        return matched.takeIf { it.isNotEmpty() }
            ?.joinToString("; ") { "${it.name}=${it.value}" }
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
            var domain = url.host
            var path = "/"
            var expiresAt = 0L
            var secure = false
            parts.drop(1).forEach { attr ->
                val kv = attr.split('=', limit = 2)
                when (kv[0].lowercase(Locale.US)) {
                    "domain" -> domain = kv.getOrNull(1)?.trim()?.removePrefix(".").orEmpty().ifEmpty { url.host }
                    "path" -> path = kv.getOrNull(1)?.trim()?.ifEmpty { "/" } ?: "/"
                    "max-age" -> kv.getOrNull(1)?.toLongOrNull()?.let { expiresAt = now + it * 1000 }
                    "expires" -> kv.getOrNull(1)?.let { expiresAt = parseHttpDate(it) }
                    "secure" -> secure = true
                }
            }
            val k = key(domain, name, path)
            if (value.isEmpty() || (expiresAt != 0L && expiresAt <= now)) entries.remove(k)
            else entries[k] = Entry(domain, name, value, path, expiresAt, secure)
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
