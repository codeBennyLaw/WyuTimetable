package cn.wyu.timetable.data

import android.database.sqlite.SQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.wyu.timetable.auth.LoginOutcome
import cn.wyu.timetable.auth.PasswordVault
import cn.wyu.timetable.auth.SessionManager
import cn.wyu.timetable.net.CookieJar
import cn.wyu.timetable.net.HttpEngine
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyStore
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit.SECONDS
import java.util.concurrent.atomic.AtomicInteger

@RunWith(AndroidJUnit4::class)
class SessionIsolationTest {
    @Test fun concurrentExpiredRequestsShareOneRenewal() = withAccount { account, vault ->
        val sealed = checkNotNull(vault.encrypt("renewal-fixture"))
        account.save("fixture", "样例", sealed.cipher, sealed.iv)
        val engines = AtomicInteger()
        val probes = AtomicInteger()
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val renewing = AtomicInteger()
        val manager = SessionManager(account, vault, engineFor = { jar ->
            val transport = engines.incrementAndGet()
            HttpEngine(jar) { url -> when {
                transport == 1 -> { probes.incrementAndGet(); Response(url, 401) }
                url.host.startsWith("authserver") -> {
                    started.countDown()
                    check(release.await(10, SECONDS))
                    Response(url, 302, headers = mapOf("Location" to listOf("https://jxgl.wyu.edu.cn/new/welcome.page?ui=new")))
                }
                else -> Response(url, 200, "userName: '样例'")
            } }
        }, onSessionRenewing = { _, _ -> renewing.incrementAndGet() })
        val workers = Executors.newFixedThreadPool(6)
        try {
            val first = workers.submit<Boolean> { manager.ensureSession(true) }
            assertTrue(started.await(5, SECONDS))
            val others = (1..5).map { workers.submit<Boolean> { manager.ensureSession(true) } }
            // 在续期响应到达前，所有调用者都应等待同一个结果。
            Thread.sleep(100)
            assertTrue(others.none { it.isDone })
            release.countDown()
            assertTrue(first.get(10, SECONDS))
            others.forEach { assertTrue(it.get(10, SECONDS)) }
            assertEquals(2, engines.get())
            assertEquals(1, probes.get())
            assertEquals(1, renewing.get())
        } finally { release.countDown(); workers.shutdownNow() }
    }

    @Test fun logoutWhileRenewingCannotRestoreTheAccount() = withAccount { account, vault ->
        val sealed = checkNotNull(vault.encrypt("renewal-fixture"))
        account.save("fixture", "样例", sealed.cipher, sealed.iv)
        val engines = AtomicInteger()
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val manager = SessionManager(account, vault, engineFor = { jar ->
            val transport = engines.incrementAndGet()
            HttpEngine(jar) { url ->
                if (transport == 1) Response(url, 401) else {
                    started.countDown(); check(release.await(10, SECONDS))
                    Response(url, 302, headers = mapOf("Location" to listOf("https://jxgl.wyu.edu.cn/new/welcome.page?ui=new")))
                }
            }
        })
        val worker = Executors.newSingleThreadExecutor()
        try {
            val result = worker.submit<Boolean> { manager.ensureSession(true) }
            assertTrue(started.await(5, SECONDS))
            manager.logout()
            release.countDown()
            assertFalse(result.get(10, SECONDS))
            assertNull(account.get())
            assertTrue(account.loadCookies().isEmpty())
        } finally { release.countDown(); worker.shutdownNow() }
    }

    @Test fun connectionFailureDuringRenewalDoesNotLeaveLoginInProgressOrReportExpiry() = withAccount { account, vault ->
        val sealed = checkNotNull(vault.encrypt("renewal-fixture"))
        account.save("fixture", "样例", sealed.cipher, sealed.iv)
        val engines = AtomicInteger()
        val unavailable = AtomicInteger()
        val manager = SessionManager(account, vault, engineFor = { jar ->
            val transport = engines.incrementAndGet()
            HttpEngine(jar) { url -> if (transport == 1) Response(url, 401) else throw java.net.UnknownHostException("fixture") }
        }, onSessionExpired = { _, _ -> fail("网络错误不能判定密码失效") },
            onRenewalUnavailable = { owner, _, error ->
                assertEquals("fixture", owner)
                assertTrue(error is HttpEngine.ConnectionUnavailable)
                unavailable.incrementAndGet()
            })
        assertTrue(runCatching { manager.ensureSession(true) }.exceptionOrNull() is HttpEngine.ConnectionUnavailable)
        assertEquals(1, unavailable.get())
        assertEquals("fixture", account.get()?.username)
    }

    @Test fun portalCookieRotationSurvivesRecreatingTheSessionManager() = withAccount { account, vault ->
        account.establishSession("fixture", "样例", null, null,
            listOf(CookieJar.Entry("jxgl.wyu.edu.cn", "session", "original", "/", 0, true, true)))
        val manager = SessionManager(account, vault, engineFor = { jar -> HttpEngine(jar) { url ->
            Response(url, 200, "{}", mapOf("Set-Cookie" to listOf("session=rotated; Path=/; Secure")))
        } })
        val loginTime = account.get()?.lastLoginAt
        manager.engine.request("GET", "https://jxgl.wyu.edu.cn/new/data")

        val restored = SessionManager(account, vault, engineFor = { jar -> HttpEngine(jar) { url ->
            object : Response(url, 200, "userName: '样例'") {
                override fun getResponseCode(): Int {
                    assertEquals("session=rotated", getRequestProperty("Cookie"))
                    return super.getResponseCode()
                }
            }
        } })
        assertTrue(restored.probe())
        assertEquals(loginTime, account.get()?.lastLoginAt)
    }

    @Test fun delayedCookieRotationCannotRestoreLoggedOutAccount() = withAccount { account, vault ->
        account.establishSession("fixture", "样例", null, null, emptyList())
        val requestStarted = CountDownLatch(1)
        val release = CountDownLatch(1)
        val manager = SessionManager(account, vault, engineFor = { jar -> HttpEngine(jar) { url ->
            object : Response(url, 200, "{}", mapOf("Set-Cookie" to listOf("session=late; Path=/"))) {
                override fun getResponseCode(): Int {
                    requestStarted.countDown()
                    check(release.await(10, SECONDS))
                    return super.getResponseCode()
                }
            }
        } })
        val worker = Executors.newSingleThreadExecutor()
        try {
            val request = worker.submit<Throwable?> {
                runCatching { manager.engine.request("GET", "https://jxgl.wyu.edu.cn/new/data") }.exceptionOrNull()
            }
            assertTrue(requestStarted.await(10, SECONDS))
            manager.logout()
            release.countDown()
            assertTrue(request.get(10, SECONDS) is HttpEngine.SessionExpired)
            assertNull(account.get())
            assertTrue(account.loadCookies().isEmpty())
        } finally { release.countDown(); worker.shutdownNow() }
    }

    @Test fun delayedCasLoginCannotRestoreLogoutOrReplaceANewerAccount() {
        for (switchAccount in listOf(false, true)) withAccount { account, vault ->
            val requestStarted = CountDownLatch(1)
            val release = CountDownLatch(1)
            val factory = AtomicInteger()
            val manager = SessionManager(account, vault, engineFor = { jar ->
                val transport = factory.incrementAndGet()
                HttpEngine(jar) { url ->
                    when {
                        url.host.startsWith("authserver") -> Response(url, 302, headers =
                            mapOf("Location" to listOf("https://jxgl.wyu.edu.cn/new/welcome.page?ui=new")))
                        url.path.endsWith("welcome.page") && transport == 2 -> {
                            requestStarted.countDown()
                            check(release.await(10, SECONDS))
                            Response(url, 200, "userName: 'A'", mapOf("set-cookie" to listOf("session=A; Path=/")))
                        }
                        url.path.endsWith("welcome.page") ->
                            Response(url, 200, "userName: 'B'", mapOf("Set-Cookie" to listOf("session=B; Path=/")))
                        else -> Response(url, 200)
                    }
                }
            })
            val worker = Executors.newSingleThreadExecutor()
            try {
                val pending = worker.submit<LoginOutcome> { manager.login("A", "fixture-a") }
                assertTrue(requestStarted.await(10, SECONDS))
                if (switchAccount) assertTrue(manager.login("B", "fixture-b") is LoginOutcome.Success)
                else manager.logout()
                release.countDown()
                assertTrue(pending.get(10, SECONDS) is LoginOutcome.Failed)
                assertEquals(if (switchAccount) "B" else null, account.get()?.username)
                assertEquals(if (switchAccount) listOf("B") else emptyList<String>(), account.loadCookies().map { it.value })
            } finally { release.countDown(); worker.shutdownNow() }
        }
    }

    @Test fun portalCaptchaUsesTheOriginalStagedCookieAndStaleCaptchaIsRejected() = withAccount { account, vault ->
        var submitCookie: String? = null
        val manager = SessionManager(account, vault, engineFor = { jar -> HttpEngine(jar) { url ->
            when (url.path) {
                "/authserver/login" -> Response(url, 200, "unsupported form")
                "/yzm" -> Response(url, 200, "captcha", mapOf("Set-Cookie" to listOf("captcha=staged; Path=/")))
                "/new/login" -> object : Response(url, 200, "{\"code\":0}") {
                    override fun getResponseCode(): Int {
                        submitCookie = getRequestProperty("Cookie")
                        return super.getResponseCode()
                    }
                }
                "/new/welcome.page" -> Response(url, 200, "userName: 'fixture'")
                else -> Response(url, 200)
            }
        } })
        val challenge = manager.login("fixture", "fixture-password") as LoginOutcome.NeedCaptcha
        assertNull(account.get())
        assertTrue(account.loadCookies().isEmpty())
        assertTrue(manager.login("other", "fixture-password", "1234", challenge.state) is LoginOutcome.Failed)
        assertTrue(manager.login("fixture", "fixture-password", "1234", challenge.state) is LoginOutcome.Success)
        assertEquals("captcha=staged", submitCookie)
        assertTrue(manager.ensureSession(silent = true))
        manager.logout()
        assertTrue(manager.login("fixture", "fixture-password", "1234", challenge.state) is LoginOutcome.Failed)
    }

    @Test fun expiredSessionRenewsSilentlyWithASeparateTransport() = withAccount { account, vault ->
        val sealed = checkNotNull(vault.encrypt("renewal-fixture"))
        account.save("fixture", "旧名称", sealed.cipher, sealed.iv)
        val engines = AtomicInteger()
        val verifications = mutableListOf<Pair<String, HttpEngine>>()
        val manager = SessionManager(account, vault, engineFor = { jar ->
            val transport = engines.incrementAndGet()
            HttpEngine(jar) { url -> when {
                url.path.endsWith("welcome.page") && transport == 1 -> Response(url, 401)
                url.host.startsWith("authserver") -> Response(url, 302, headers =
                    mapOf("Location" to listOf("https://jxgl.wyu.edu.cn/new/welcome.page?ui=new")))
                url.path.endsWith("welcome.page") -> Response(url, 200, "userName: '续期成功'",
                    mapOf("Set-Cookie" to listOf("session=renewed; Path=/")))
                else -> Response(url, 200)
            } }
        }, onSessionVerified = { username, engine -> verifications += username to engine })
        val before = manager.engine
        manager.onReLoginNeeded = { fail("静默续期不弹出登录") }
        assertTrue(manager.ensureSession(silent = true))
        assertNotSame(before, manager.engine)
        assertEquals(listOf("fixture" to manager.engine), verifications)
        assertEquals("fixture", account.get()?.username)
        assertEquals("renewed", account.loadCookies().single().value)
        assertArrayEquals(sealed.cipher, account.get()?.passwordCipher)
    }

    @Test fun silentSessionCheckReportsExpiryButKeepsConnectionErrorsSeparate() = withAccount { account, vault ->
        account.save("fixture", "样例", null, null)
        var offline = true
        val expired = mutableListOf<Pair<String, HttpEngine>>()
        val manager = SessionManager(account, vault, engineFor = { jar ->
            HttpEngine(jar) { url ->
                if (offline) throw java.net.UnknownHostException("fixture")
                Response(url, 401)
            }
        }, onSessionExpired = { owner, engine -> expired += owner to engine })
        assertTrue(runCatching { manager.ensureSession(silent = true) }.isFailure)
        assertTrue(expired.isEmpty())
        offline = false
        assertFalse(manager.ensureSession(silent = true))
        assertEquals(listOf("fixture" to manager.engine), expired)
    }

    @Test fun successfulLoginSavesAnEncryptedSecretThatOnlyItsOwnerCanReuseAfterLogout() = withAccount { account, vault ->
        val manager = SessionManager(account, vault, engineFor = { jar -> HttpEngine(jar) { url ->
            if (url.host == "authserver.wyu.edu.cn") Response(url, 302, headers =
                mapOf("Location" to listOf("https://jxgl.wyu.edu.cn/new/welcome.page?ui=new")))
            else Response(url, 200, "userName: 'fixture'", mapOf("Set-Cookie" to listOf("session=fixture; Path=/")))
        } })
        assertTrue(manager.login("fixture", "fixture-password") is LoginOutcome.Success)
        val stored = account.get()!!
        val cipher = checkNotNull(stored.passwordCipher)
        assertNotEquals("fixture-password", String(cipher, Charsets.UTF_8))
        assertEquals("fixture-password", vault.decrypt(PasswordVault.Sealed(cipher, stored.passwordIv!!)))
        assertTrue(manager.login("other", "") is LoginOutcome.Failed)
        assertEquals("fixture", account.get()?.username)
        assertTrue(account.loadCookies().isNotEmpty())
        manager.logout()
        assertNull(account.get())
        assertTrue(account.loadCookies().isEmpty())
        assertFalse(manager.ensureSession())
        assertTrue(manager.login("other", "") is LoginOutcome.Failed)
        assertTrue(manager.login("fixture", "") is LoginOutcome.Success)
        assertEquals("fixture", account.get()?.username)
        assertArrayEquals(cipher, account.get()?.passwordCipher)
        assertTrue(manager.probe())
    }

    @Test fun versionTenCookiesRemainInTheDatabaseWithoutRestoringAnUnownedSession() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "legacy-session-${UUID.randomUUID()}.db"
        try {
            TimetableDb(context, name).use { db ->
                AccountRepository(db).save("fixture-b", "样例", null, null)
                val sqlite = db.writableDatabase
                sqlite.execSQL("DROP TABLE http_cookies")
                sqlite.execSQL("""CREATE TABLE http_cookies(id INTEGER PRIMARY KEY AUTOINCREMENT,
                    domain TEXT NOT NULL, name TEXT NOT NULL, value TEXT NOT NULL, path TEXT NOT NULL,
                    expires_at INTEGER NOT NULL, secure INTEGER NOT NULL, UNIQUE(domain,name,path))""")
                sqlite.execSQL("INSERT INTO http_cookies(domain,name,value,path,expires_at,secure) VALUES('jxgl.wyu.edu.cn','session','legacy-fixture','/',0,1)")
                sqlite.execSQL("DROP INDEX idx_exams_owner_date")
                sqlite.execSQL("DROP INDEX idx_exams_owner_sem_date")
                sqlite.execSQL("CREATE INDEX idx_exams_date ON exams(date)")
                useLegacyAccountSchema(sqlite)
                sqlite.version = 10
            }
            TimetableDb(context, name).use { db ->
                val account = AccountRepository(db)
                assertTrue(account.loadCookies().isEmpty())
                account.clearSession()
                db.readableDatabase.rawQuery("SELECT COUNT(*) FROM http_cookies WHERE owner IS NULL", null).use {
                    assertTrue(it.moveToFirst())
                    assertEquals(1, it.getInt(0))
                }
            }
        } finally { context.deleteDatabase(name) }
    }

    @Test fun versionTwelvePasswordRemainsReusableAfterLogoutWithoutAnActiveOwner() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "legacy-account-${UUID.randomUUID()}.db"
        val vault = PasswordVault(name)
        val sealed = checkNotNull(vault.encrypt("fixture-password"))
        try {
            TimetableDb(context, name).use { db ->
                AccountRepository(db).save("fixture", "样例", sealed.cipher, sealed.iv)
                useLegacyAccountSchema(db.writableDatabase)
                db.writableDatabase.useLegacyCookieSchema()
                db.writableDatabase.version = 12
            }
            TimetableDb(context, name).use { db ->
                val account = AccountRepository(db)
                assertEquals("fixture", db.currentOwner())
                account.clearSession()
            }
            TimetableDb(context, name).use { db ->
                val account = AccountRepository(db)
                val session = SessionManager(account, vault)
                assertNull(account.get())
                assertEquals("", db.currentOwner())
                assertFalse(session.ensureSession())
                assertEquals("fixture", account.savedUsername())
                assertArrayEquals(sealed.cipher, account.savedPassword("fixture")?.cipher)
                assertNull(account.savedPassword("different-fixture"))
            }
        } finally {
            context.deleteDatabase(name)
            KeyStore.getInstance("AndroidKeyStore").apply { load(null); deleteEntry(name) }
        }
    }

    private fun useLegacyAccountSchema(db: SQLiteDatabase) {
        db.execSQL("ALTER TABLE account RENAME TO account_fixture")
        db.execSQL("""CREATE TABLE account(
            id INTEGER PRIMARY KEY CHECK(id = 1), username TEXT NOT NULL DEFAULT '', display_name TEXT NOT NULL DEFAULT '',
            password_cipher BLOB, password_iv BLOB, last_login_at INTEGER NOT NULL DEFAULT 0)""")
        db.execSQL("""INSERT INTO account SELECT id,username,display_name,password_cipher,password_iv,last_login_at
            FROM account_fixture""")
        db.execSQL("DROP TABLE account_fixture")
    }

    private fun withAccount(test: (AccountRepository, PasswordVault) -> Unit) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "session-isolation-${UUID.randomUUID()}.db"
        try { TimetableDb(context, name).use { test(AccountRepository(it), PasswordVault(name)) } }
        finally {
            context.deleteDatabase(name)
            KeyStore.getInstance("AndroidKeyStore").apply { load(null); deleteEntry(name) }
        }
    }

    private open class Response(url: URL, private val status: Int, private val body: String = "",
        private val headers: Map<String, List<String>> = emptyMap()) : HttpURLConnection(url) {
        override fun connect() = Unit
        override fun disconnect() = Unit
        override fun usingProxy() = false
        override fun getResponseCode() = status
        override fun getHeaderFields() = headers
        override fun getInputStream() = ByteArrayInputStream(body.toByteArray())
        override fun getErrorStream() = ByteArrayInputStream(body.toByteArray())
        override fun getOutputStream() = ByteArrayOutputStream()
    }
}
