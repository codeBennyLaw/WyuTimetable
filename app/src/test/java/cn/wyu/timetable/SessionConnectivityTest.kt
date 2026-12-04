package cn.wyu.timetable

import cn.wyu.timetable.auth.CasAuthClient
import cn.wyu.timetable.auth.ChengfangAuthClient
import cn.wyu.timetable.auth.LoginOutcome
import cn.wyu.timetable.auth.SessionProbe
import cn.wyu.timetable.net.AcademicReadClient
import cn.wyu.timetable.net.AcademicContent
import cn.wyu.timetable.net.CookieJar
import cn.wyu.timetable.net.HttpEngine
import cn.wyu.timetable.net.FitnessGender
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.UnknownHostException

class SessionConnectivityTest {
    @Test fun connectedWelcomePageDoesNotNeedAnotherRequest() {
        var requests = 0
        val engine = HttpEngine(CookieJar()) {
            requests++
            Response(200, "<script>userName: 'fixture'</script>")
        }
        assertEquals("fixture", SessionProbe.check(engine)!!.displayName)
        assertEquals(1, requests)
    }

    @Test fun connectionFailureStopsProbeInsteadOfReturningNotLoggedIn() {
        val engine = HttpEngine(CookieJar()) { throw UnknownHostException("fixture") }
        assertTrue(runCatching { SessionProbe.check(engine) }.exceptionOrNull() is HttpEngine.ConnectionUnavailable)
    }

    @Test fun outageAfterWelcomeIsAlsoNotAnExpiredSession() {
        var requests = 0
        val engine = HttpEngine(CookieJar()) {
            if (requests++ == 0) Response(200, "<html>Welcome</html>") else Response(503, "Service Unavailable")
        }
        assertTrue(runCatching { SessionProbe.check(engine) }.exceptionOrNull() is HttpEngine.ConnectionUnavailable)
        assertFalse(engine.coolingDown())
    }

    @Test fun validMenuArraysAndSuccessCodesStillAuthenticate() {
        for (body in listOf("[]", "[{\"id\":\"fixture\"}]", "{\"code\":0}", "{\"code\":200}")) {
            assertNotNull(SessionProbe.check(menuEngine(body)))
        }
    }

    @Test fun onlyExplicitUnauthenticatedResponsesReturnNotLoggedIn() {
        for (body in listOf("{\"code\":-401}", "{\"code\":401}")) {
            assertNull(SessionProbe.check(menuEngine(body)))
        }
        for (location in listOf("/new/login", "https://authserver.wyu.edu.cn/authserver/login?service=fixture")) {
            val engine = HttpEngine(CookieJar()) { Response(302, "", location) }
            assertNull(SessionProbe.check(engine))
        }
        assertNull(SessionProbe.check(HttpEngine(CookieJar()) { Response(401, "") }))
        assertNull(SessionProbe.check(HttpEngine(CookieJar()) { Response(200, "<form id='login-form'></form>") }))
    }

    @Test fun brokenOrErrorMenuResponsesAreNotTreatedAsExpiredCredentials() {
        for (body in listOf("<html>暂时不可用</html>", "[invalid", "{}", "{\"code\":500}")) {
            assertTrue(runCatching { SessionProbe.check(menuEngine(body)) }.exceptionOrNull() is HttpEngine.UnexpectedResponse)
        }
    }

    @Test fun renewalDoesNotAskForPasswordWhenNetworkOrFirewallFails() {
        for (cause in listOf(HttpEngine.ConnectionUnavailable(), HttpEngine.UnexpectedResponse(),
            HttpEngine.WafBlocked("请求受限"))) {
            var requestedLogin = false
            val outcome = LoginOutcome.failure(cause)
            val error = runCatching { outcome.sessionReady { requestedLogin = true } }.exceptionOrNull()
            assertSame(cause, error)
            assertFalse(requestedLogin)
        }
    }

    @Test fun renewalStillAsksForLoginForRealAuthenticationFailures() {
        for (outcome in listOf(LoginOutcome.Failed("密码错误"),
            LoginOutcome.failure(HttpEngine.SessionExpired("登录已失效")),
            LoginOutcome.NeedCaptcha(byteArrayOf(), cn.wyu.timetable.auth.CaptchaState(true)))) {
            var requests = 0
            assertFalse(outcome.sessionReady { requests++ })
            assertEquals(1, requests)
        }
        assertTrue(LoginOutcome.Success("").sessionReady { fail("成功无需重新登录") })
    }

    @Test fun bothInteractiveLoginClientsReturnReadableConnectionFailure() {
        val engine = HttpEngine(CookieJar()) { throw UnknownHostException("fixture") }
        val outcomes = listOf(CasAuthClient(engine).login("fixture", "unused"),
            ChengfangAuthClient(engine).login("fixture", "unused"))
        outcomes.forEach {
            assertTrue(it is LoginOutcome.Failed)
            val failed = it as LoginOutcome.Failed
            assertEquals("无法连接教务系统", failed.message)
            assertTrue(failed.cause is HttpEngine.ConnectionUnavailable)
        }
    }

    @Test fun academicRefreshDoesNotMislabelAnUnknownRedirectAsLoginExpiry() {
        for ((location, expected) in listOf("/maintenance" to HttpEngine.UnexpectedResponse::class.java,
            "/new/login" to HttpEngine.SessionExpired::class.java)) {
            val engine = HttpEngine(CookieJar()) { Response(302, "", location) }
            val error = runCatching { AcademicReadClient(engine).grades() }.exceptionOrNull()
            assertTrue(expected.isInstance(error))
        }
    }

    @Test fun fitnessKeepsKnownGenderWhenTheProfileIsDownAndStillUpdatesTheScore() {
        val previous = """{"gender":"FEMALE","total":1,"rows":[{"zcj":75}]}"""
        fun refresh(profile: Response, row: String): cn.wyu.timetable.net.FitnessRecord {
            val engine = HttpEngine(CookieJar()) { url ->
                when {
                    url.path.endsWith("/datas") -> Response(200, """{"total":1,"rows":[$row]}""")
                    url.path.endsWith("edit.page") -> profile
                    else -> Response(200, "<html>体测</html>")
                }
            }
            return AcademicContent.fitness(AcademicReadClient(engine).fitness(previous), emptyMap()).single()
        }
        val cachedProfile = refresh(Response(503, "System maintenance"), """{"zcj":86}""")
        assertEquals(FitnessGender.FEMALE, cachedProfile.gender)
        assertEquals(listOf("总成绩" to "86"), cachedProfile.fields)
        assertEquals(FitnessGender.MALE, refresh(Response(503, "System maintenance"), """{"zcj":86,"xb":"1"}""").gender)
        assertEquals(FitnessGender.MALE, refresh(Response(200, "<input name='xb' value='1'>"), """{"zcj":86}""").gender)
    }

    @Test fun loginMaintenanceResponsesDoNotProceedToCredentialSubmission() {
        var requests = 0
        val engine = HttpEngine(CookieJar()) { requests++; Response(200, "<html><title>系统维护中</title></html>") }
        val outcome = CasAuthClient(engine).login("fixture", "unused")
        assertTrue(outcome is LoginOutcome.Failed && outcome.cause is HttpEngine.ConnectionUnavailable)
        assertEquals(1, requests)
    }

    private fun menuEngine(body: String): HttpEngine {
        var requests = 0
        return HttpEngine(CookieJar()) { Response(200, if (requests++ == 0) "<html>Welcome</html>" else body) }
    }

    private class Response(private val status: Int, private val body: String, private val location: String? = null) :
        HttpURLConnection(URL("https://jxgl.wyu.edu.cn/fixture")) {
        override fun connect() = Unit
        override fun disconnect() = Unit
        override fun usingProxy() = false
        override fun getResponseCode() = status
        override fun getHeaderFields(): Map<String, List<String>> = location?.let { mapOf("Location" to listOf(it)) }.orEmpty()
        override fun getInputStream() = ByteArrayInputStream(body.toByteArray())
        override fun getErrorStream() = ByteArrayInputStream(body.toByteArray())
        override fun getOutputStream() = ByteArrayOutputStream()
    }
}
