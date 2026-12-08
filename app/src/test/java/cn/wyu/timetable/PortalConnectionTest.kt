package cn.wyu.timetable

import cn.wyu.timetable.net.CookieJar
import cn.wyu.timetable.net.AcademicApiClient
import cn.wyu.timetable.net.HttpEngine
import cn.wyu.timetable.net.PortalIssue
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException

class PortalConnectionTest {
    private val url = "https://jxgl.wyu.edu.cn/fixture"

    @Test fun transportFailuresReportConnectionInsteadOfExpiredLogin() {
        for ((cause, issue) in listOf(UnknownHostException("fixture") to PortalIssue.CONNECTION,
            ConnectException("fixture") to PortalIssue.CONNECTION, SocketTimeoutException("fixture") to PortalIssue.TIMEOUT,
            SSLException("fixture") to PortalIssue.SECURE_CONNECTION)) {
            val engine = HttpEngine(CookieJar()) { throw cause }
            val error = runCatching { engine.request("GET", url) }.exceptionOrNull()
            assertTrue(error is HttpEngine.ConnectionUnavailable)
            assertSame(cause, error!!.cause)
            assertEquals("无法连接教务系统", error.message)
            assertFalse(error is HttpEngine.SessionExpired)
            assertEquals(issue, PortalIssue.from(error))
        }
    }

    @Test fun failedPostAndInterruptedResponseAlsoReportConnectionAndDisconnect() {
        for (failPost in listOf(false, true)) {
            val connection = object : FakeConnection(200, "") {
                override fun getOutputStream(): ByteArrayOutputStream {
                    if (failPost) throw IOException("fixture write failed")
                    return super.getOutputStream()
                }
                override fun getInputStream(): ByteArrayInputStream = throw IOException("fixture read failed")
            }
            val engine = HttpEngine(CookieJar()) { connection }
            assertTrue(runCatching { engine.request("POST", url) }.exceptionOrNull() is HttpEngine.ConnectionUnavailable)
            assertTrue(connection.disconnected)
        }
    }

    @Test fun gatewayAndServiceErrorsDoNotStartFirewallCooldown() {
        for (status in listOf(408, 500, 502, 503, 504)) {
            val connection = FakeConnection(status, "Service Unavailable")
            val engine = HttpEngine(CookieJar()) { connection }
            val error = runCatching { engine.request("GET", url) }.exceptionOrNull()!!
            assertTrue(error is HttpEngine.ConnectionUnavailable)
            assertEquals(if (status == 408 || status == 504) PortalIssue.TIMEOUT else PortalIssue.SERVICE, PortalIssue.from(error))
            assertFalse(engine.coolingDown())
        }
    }

    @Test fun htmlMaintenancePagesAreNotLoginFailuresOrCaptchas() {
        for (html in listOf("<html><title>系统维护</title></html>",
            "<html><title>Maintenance</title></html>", "<html><body>系统维护中，请稍后访问</body></html>")) {
            val engine = HttpEngine(CookieJar()) { FakeConnection(200, html) }
            val error = runCatching { engine.request("GET", url) }.exceptionOrNull()!!
            assertTrue(error is HttpEngine.ConnectionUnavailable)
            assertEquals(PortalIssue.MAINTENANCE, PortalIssue.from(error))
            assertFalse(engine.coolingDown())
        }
    }

    @Test fun genuineUnauthorizedResponsesRemainExpiredSessions() {
        val engine = HttpEngine(CookieJar()) { FakeConnection(401, "") }
        assertTrue(runCatching { engine.request("GET", url) }.exceptionOrNull() is HttpEngine.SessionExpired)
        assertFalse(engine.coolingDown())
    }

    @Test fun explicitFirewallPagesStillKeepTheirOwnMessageAndCooldown() {
        for ((status, body) in listOf(403 to "Forbidden", 429 to "", 503 to "请求被拦截")) {
            val engine = HttpEngine(CookieJar()) { FakeConnection(status, body) }
            val first = runCatching { engine.request("GET", url) }.exceptionOrNull()!!
            val retry = runCatching { engine.request("GET", url) }.exceptionOrNull()!!
            assertTrue(first is HttpEngine.WafBlocked)
            assertEquals(if (status == 429) PortalIssue.BUSY else PortalIssue.ACCESS, PortalIssue.from(first))
            assertEquals(PortalIssue.from(first), PortalIssue.from(retry))
            assertTrue(engine.coolingDown())
        }
    }

    @Test fun recoveredServiceCanBeRetriedImmediately() {
        var status = 503
        val engine = HttpEngine(CookieJar()) { FakeConnection(status, "[]") }
        assertTrue(runCatching { engine.request("GET", url) }.exceptionOrNull() is HttpEngine.ConnectionUnavailable)
        status = 200
        assertEquals("[]", engine.request("GET", url).body)
    }

    @Test fun validPagesAndUnrelatedErrorsAreNotClaimedAsConnectionFailures() {
        for (status in listOf(200, 302, 404)) {
            val engine = HttpEngine(CookieJar()) { FakeConnection(status, "<html><title>教务系统</title></html>") }
            assertEquals(status, engine.request("GET", url).status)
        }
    }

    @Test fun waitingForThePortalContextObeysTheDeadlineAndDoesNotStartAnotherRequest() {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)
        val first = AcademicApiClient(HttpEngine(CookieJar()) {
            started.countDown()
            check(release.await(5, TimeUnit.SECONDS))
            FakeConnection(200, "first")
        })
        val waiting = AcademicApiClient(HttpEngine(CookieJar()) { error("等待期间不能发起请求") })
        try {
            val active = executor.submit<String> { first.fetchTimetablePageHtml("202601") }
            assertTrue(started.await(2, TimeUnit.SECONDS))
            val pending = executor.submit<Throwable?> {
                runCatching {
                    HttpEngine.withRequestDeadline(System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(150)) {
                        waiting.fetchTimetablePageHtml("202601")
                    }
                }.exceptionOrNull()
            }
            assertTrue(pending.get(2, TimeUnit.SECONDS) is HttpEngine.RequestBudgetExpired)
            assertFalse(active.isDone)
            release.countDown()
            assertEquals("first", active.get(2, TimeUnit.SECONDS))
            assertEquals("next", AcademicApiClient(HttpEngine(CookieJar()) {
                FakeConnection(200, "next")
            }).fetchTimetablePageHtml("202601"))
        } finally {
            release.countDown()
            executor.shutdownNow()
        }
    }

    @Test fun anExpiredSyncDeadlineAlsoStopsRequestsFromANewSessionEngine() {
        val renewed = HttpEngine(CookieJar()) { error("已超时的续期不能发起请求") }
        val error = runCatching {
            HttpEngine.withRequestDeadline(System.nanoTime() - 1) { renewed.request("GET", url) }
        }.exceptionOrNull()
        assertTrue(error is HttpEngine.RequestBudgetExpired)
    }

    private open class FakeConnection(private val status: Int, private val body: String) :
        HttpURLConnection(URL("https://jxgl.wyu.edu.cn/fixture")) {
        var disconnected = false
        override fun connect() = Unit
        override fun disconnect() { disconnected = true }
        override fun usingProxy() = false
        override fun getResponseCode() = status
        override fun getHeaderFields(): Map<String, List<String>> = emptyMap()
        override fun getInputStream() = ByteArrayInputStream(body.toByteArray())
        override fun getErrorStream() = ByteArrayInputStream(body.toByteArray())
        override fun getOutputStream() = ByteArrayOutputStream()
    }
}
