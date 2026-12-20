package cn.wyu.timetable.auth

import android.os.Handler
import android.os.Looper
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.net.HttpEngine
import cn.wyu.timetable.net.PortalIssue
import cn.wyu.timetable.concurrent.AppExecutors
import java.util.concurrent.TimeUnit

/** 登录指示灯使用进程内的上次结果。校验请求在后台执行，状态和监听器由主线程维护。 */
internal class LoginStatusMonitor(private val verify: () -> Boolean = {
    AppCore.session.ensureSession(silent = true)
}) {
    enum class Status { CHECKING, RECOVERING, VALID, EXPIRED, UNAVAILABLE }
    data class State(val status: Status, val issue: PortalIssue? = null)

    private val main = Handler(Looper.getMainLooper())
    private val io = AppExecutors.single("session-probe")
    private var owner: String? = null
    private var lastResult: State? = null
    private var sequence = 0L
    private var pending: Long? = null
    @Volatile private var verifiedEngine: HttpEngine? = null
    val listeners = mutableSetOf<() -> Unit>()

    fun stateFor(username: String): State =
        lastResult?.takeIf { owner == username } ?: State(Status.CHECKING)

    /** 页面仍可显示上次结果，自动检测要等本次校验结束。 */
    fun verifiedSession(username: String): HttpEngine? =
        verifiedEngine?.takeIf { owner == username && pending == null && isVerified(it) }

    fun isVerified(engine: HttpEngine): Boolean =
        verifiedEngine === engine && AppCore.session.engine === engine

    fun refresh(initialOnly: Boolean = false) {
        val username = AppCore.account.get()?.username ?: return
        if (owner != username) {
            clear()
            owner = username
        }
        val previous = lastResult
        if (pending != null || previous?.status == Status.EXPIRED || initialOnly && previous != null) return
        // 冷启动与后台校验都允许续期；暖启动仍展示上次结果，实际重登时才显示登录中。
        val request = ++sequence
        pending = request
        val engine = AppCore.session.engine
        io.execute {
            val result = runCatching {
                HttpEngine.withRequestDeadline(System.nanoTime() + TimeUnit.SECONDS.toNanos(20)) { verify() }
            }
            main.post {
                if (pending != request) return@post
                pending = null
                if (AppCore.account.get()?.username != username) return@post
                if (AppCore.session.engine !== engine) {
                    refresh()
                    return@post
                }
                result.fold(
                    onSuccess = { record(username, it) },
                    onFailure = {
                        verifiedEngine = null
                        if (previous?.status != Status.VALID || lastResult?.status == Status.RECOVERING) {
                            lastResult = State(Status.UNAVAILABLE, PortalIssue.from(it))
                        }
                        notifyListeners()
                    }
                )
            }
        }
    }

    fun record(username: String, valid: Boolean) {
        if (AppCore.account.get()?.username != username) return
        pending = null
        owner = username
        lastResult = State(if (valid) Status.VALID else Status.EXPIRED)
        verifiedEngine = if (valid) AppCore.session.engine else null
        notifyListeners()
    }

    /** 教务操作已确认会话可用时，直接用该结果恢复指示灯。 */
    fun onVerified(username: String, engine: HttpEngine) {
        main.post {
            if (AppCore.session.engine === engine && (verifiedEngine !== engine || pending != null)) {
                record(username, valid = true)
            }
        }
    }

    fun onExpired(username: String, engine: HttpEngine) {
        main.post {
            if (AppCore.session.engine === engine && AppCore.account.get()?.username == username &&
                pending == null && stateFor(username).status != Status.EXPIRED) {
                verifiedEngine = null
                refresh()
            }
        }
    }

    fun onRenewing(username: String, engine: HttpEngine) {
        main.post {
            if (AppCore.session.engine === engine && AppCore.account.get()?.username == username) {
                owner = username
                verifiedEngine = null
                lastResult = State(Status.RECOVERING)
                notifyListeners()
            }
        }
    }

    fun onRecoveryFailed(username: String, engine: HttpEngine) {
        main.post {
            if (AppCore.session.engine === engine) record(username, valid = false)
        }
    }

    fun onUnavailable(username: String, engine: HttpEngine, error: Throwable) {
        main.post {
            if (AppCore.session.engine === engine && AppCore.account.get()?.username == username) {
                pending = null
                owner = username
                verifiedEngine = null
                lastResult = State(Status.UNAVAILABLE, PortalIssue.from(error))
                notifyListeners()
            }
        }
    }

    fun clear() {
        pending = null
        owner = null
        lastResult = null
        verifiedEngine = null
    }

    private fun notifyListeners() = listeners.toList().forEach { it() }
}
