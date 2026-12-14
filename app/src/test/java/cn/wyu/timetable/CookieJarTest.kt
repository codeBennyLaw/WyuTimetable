package cn.wyu.timetable

import cn.wyu.timetable.net.CookieJar
import org.junit.Assert.*
import org.junit.Test
import java.net.URL

class CookieJarTest {
    @Test fun separatesHostOnlyDomainPathAndSecureCookiesAcrossPersistence() {
        val jar = CookieJar()
        jar.absorb(URL("https://cas.example.edu/cas/login"), listOf(
            "ticket=host; Secure", "ticket=domain; Domain=example.edu; Path=/",
            "wrong=ignored; Domain=other.edu", "similar=ignored; Path=/casa"))
        val restored = CookieJar().apply { replaceAll(jar.snapshot()) }
        assertEquals("ticket=host; ticket=domain", restored.headerFor(URL("https://cas.example.edu/cas/auth")))
        assertEquals("ticket=domain", restored.headerFor(URL("http://cas.example.edu/cas/auth")))
        assertEquals("ticket=domain", restored.headerFor(URL("https://portal.example.edu/cas/auth")))
        assertEquals("ticket=domain", restored.headerFor(URL("https://sub.cas.example.edu/cas/auth")))
        assertEquals("ticket=domain", restored.headerFor(URL("https://cas.example.edu/casual")))
        assertNull(restored.headerFor(URL("https://evil-example.edu/cas/auth")))
    }

    @Test fun maxAgeOverridesExpiresRegardlessOfAttributeOrder() {
        val jar = CookieJar()
        val url = URL("https://cas.example.edu/")
        jar.absorb(url, listOf("session=one; Max-Age=60; Expires=Thu, 01 Jan 1970 00:00:01 GMT"))
        assertEquals("session=one", jar.headerFor(url))
        jar.absorb(url, listOf("session=gone; Max-Age=0; Expires=Thu, 01 Jan 2099 00:00:01 GMT"))
        assertNull(jar.headerFor(url))
    }

    @Test fun acceptsHyphenatedExpiryAndClearsCookiesAtTheUnixEpoch() {
        val jar = CookieJar()
        val url = URL("https://cas.example.edu/")
        jar.absorb(url, listOf("session=one; Expires=Thu, 01-Jan-2099 00:00:00 GMT"))
        assertEquals(java.time.Instant.parse("2099-01-01T00:00:00Z").toEpochMilli(), jar.snapshot().single().expiresAt)

        for (expiry in listOf("Thu, 01-Jan-1970", "Thursday, 01-Jan-70", "Thu, 01 Jan 1970")) {
            jar.absorb(url, listOf("session=one"))
            jar.absorb(url, listOf("session=deleted; Expires=$expiry 00:00:00 GMT"))
            assertNull(jar.headerFor(url))
        }
    }
}
