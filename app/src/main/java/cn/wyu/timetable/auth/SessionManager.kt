package cn.wyu.timetable.auth

import cn.wyu.timetable.data.AccountRepository
import cn.wyu.timetable.net.CookieJar
import cn.wyu.timetable.net.HttpEngine

/** 登录和续期使用独立的 Cookie 容器。只有仍属于当前请求的认证结果可提交。 */
class SessionManager internal constructor(
    private val account: AccountRepository,
    private val vault: PasswordVault = PasswordVault(),
    private val engineFor: (CookieJar) -> HttpEngine = { HttpEngine(it) },
    private val onSessionVerified: (String, HttpEngine) -> Unit = { _, _ -> },
    private val onSessionExpired: (String, HttpEngine) -> Unit = { _, _ -> },
    private val onSessionRenewing: (String, HttpEngine) -> Unit = { _, _ -> },
    private val onRenewalUnavailable: (String, HttpEngine, Throwable) -> Unit = { _, _, _ -> }
) {
    private data class Transport(val jar: CookieJar, val engine: HttpEngine, val owner: String = "")
    private data class Attempt(val number: Long, val username: String, val transport: Transport)
    private data class Challenge(val attempt: Attempt, val state: CaptchaState)

    private val lock = Any()
    private var sequence = 0L
    private var running: Attempt? = null
    private var challenge: Challenge? = null
    private data class Recovery(val transport: Transport, val result: java.util.concurrent.CompletableFuture<Boolean>)
    private var recovery: Recovery? = null
    @Volatile private var current = transport(account.loadCookies()).copy(owner = account.get()?.username.orEmpty())
    val engine: HttpEngine get() = current.engine
    internal val activeOwner: String get() = current.owner

    internal fun engineForOwner(owner: String): HttpEngine = synchronized(lock) {
        if (account.get()?.username != owner) throw HttpEngine.SessionExpired("登录账号已变化")
        current.engine
    }

    /** 静默登录需要验证码时通知设置页。 */
    @Volatile var onReLoginNeeded: ((String) -> Unit)? = null

    private fun transport(cookies: List<CookieJar.Entry> = emptyList()): Transport {
        val jar = CookieJar().apply { replaceAll(cookies) }
        val engine = engineFor(jar)
        engine.onCookiesChanged = {
            synchronized(lock) {
                val active = current
                // 门户可能在普通教务请求中换发 Cookie。只有已提交的当前会话可以写入数据库。
                if (active.engine === engine && active.owner.isNotEmpty()) {
                    account.saveSessionCookies(active.owner, jar.snapshot())
                }
            }
        }
        return Transport(jar, engine)
    }

    fun login(username: String, password: String, captcha: String? = null, state: CaptchaState? = null): LoginOutcome {
        val secret: String
        val saved: PasswordVault.Sealed?
        val attempt = synchronized(lock) {
            saved = if (password.isEmpty()) account.savedPassword(username) else null
            secret = password.ifEmpty {
                saved?.let(vault::decrypt) ?: return LoginOutcome.Failed("已保存的密码不可用，请手动输入")
            }
            val previous = challenge
            val staged = if (state == null) transport() else {
                if (previous == null || previous.state !== state || previous.attempt.username != username) return staleLogin()
                previous.attempt.transport
            }
            running?.transport?.engine?.retire()
            challenge = null
            Attempt(++sequence, username, staged).also { running = it }
        }
        return authenticate(attempt, secret, captcha, state, keepChallenge = true) {
            saved ?: vault.encrypt(secret)
        }
    }

    private fun authenticate(attempt: Attempt, password: String, captcha: String?, state: CaptchaState?,
        keepChallenge: Boolean, savedPassword: () -> PasswordVault.Sealed?): LoginOutcome {
        try {
            val candidate = attempt.transport.engine
            val username = attempt.username
            val outcome = if (state != null && !state.cas) {
                ChengfangAuthClient(candidate).login(username, password, captcha)
            } else {
                val cas = CasAuthClient(candidate).login(username, password, captcha, state)
                if (cas is LoginOutcome.Failed && cas.message.contains("无法解析") && state == null && captcha == null) {
                    ChengfangAuthClient(candidate).login(username, password, null)
                } else cas
            }
            val sealed = if (outcome is LoginOutcome.Success) savedPassword() else null
            return synchronized(lock) {
                cn.wyu.timetable.sync.RefreshCancellation.current()?.checkActive()
                if (sequence != attempt.number) return@synchronized staleLogin()
                when (outcome) {
                    is LoginOutcome.Success -> {
                        account.establishSession(username, outcome.displayName, sealed?.cipher, sealed?.iv,
                            attempt.transport.jar.snapshot())
                        current.engine.retire()
                        current = attempt.transport.copy(owner = username)
                    }
                    is LoginOutcome.NeedCaptcha -> if (keepChallenge) challenge = Challenge(attempt, outcome.state)
                    else -> Unit
                }
                outcome
            }
        } finally {
            synchronized(lock) { if (running === attempt) running = null }
        }
    }

    private fun staleLogin() = LoginOutcome.Failed("登录请求已失效，请重试")

    fun probe(): Boolean {
        val before = current
        return SessionProbe.check(before.engine) != null && current === before
    }

    fun loggedIn(): Boolean = account.get() != null && probe()

    private fun cn.wyu.timetable.data.AccountRow.sealedPassword(): PasswordVault.Sealed? {
        val cipher = passwordCipher ?: return null
        val iv = passwordIv ?: return null
        return PasswordVault.Sealed(cipher, iv)
    }

    /** 检查并续期当前会话，用户的登录与验证码操作优先。 */
    fun ensureSession(silent: Boolean = false): Boolean {
        val job: Recovery
        val leader: Boolean
        synchronized(lock) {
            val existing = recovery?.takeIf { it.transport === current }
            leader = existing == null
            job = existing ?: Recovery(current, java.util.concurrent.CompletableFuture()).also { recovery = it }
        }
        if (!leader) return try { job.result.get() }
            catch (error: java.util.concurrent.ExecutionException) { throw error.cause ?: error }
        try {
            val valid = checkAndRenew(job.transport, silent)
            job.result.complete(valid)
            return valid
        } catch (error: Throwable) {
            job.result.completeExceptionally(error)
            throw error
        } finally {
            synchronized(lock) { if (recovery === job) recovery = null }
        }
    }

    private fun checkAndRenew(expected: Transport, silent: Boolean): Boolean {
        val (before, row, beforeSequence) = synchronized(lock) {
            if (current !== expected) return false
            Triple(current, account.get() ?: return false, sequence)
        }
        if (SessionProbe.check(before.engine) != null) {
            val valid = synchronized(lock) { current === before }
            if (valid) onSessionVerified(row.username, before.engine)
            return valid
        }
        fun reportExpired(expectedSequence: Long, requestLogin: Boolean) = synchronized(lock) {
            if (current === before && sequence == expectedSequence) {
                onSessionExpired(row.username, before.engine)
                if (requestLogin && !silent) onReLoginNeeded?.invoke(row.username)
            }
        }
        val saved = row.sealedPassword()
        val password = saved?.let(vault::decrypt)
        if (saved == null || password == null) {
            reportExpired(beforeSequence, requestLogin = saved != null)
            return false
        }
        val attempt = synchronized(lock) {
            if (current !== before || sequence != beforeSequence || running != null || challenge != null) return false
            Attempt(++sequence, row.username, transport()).also { running = it }
        }
        onSessionRenewing(row.username, before.engine)
        return try {
            authenticate(attempt, password, null, null, keepChallenge = false) { saved }.sessionReady {
                reportExpired(attempt.number, requestLogin = true)
            }.also { valid ->
                if (valid) onSessionVerified(row.username, attempt.transport.engine)
            }
        } catch (error: Exception) {
            synchronized(lock) {
                if (current === before && sequence == attempt.number) onRenewalUnavailable(row.username, before.engine, error)
            }
            throw error
        }
    }

    fun logout() = synchronized(lock) {
        account.clearSession()
        sequence++
        running?.transport?.engine?.retire()
        running = null
        challenge = null
        current.engine.retire()
        current = transport()
    }
}
