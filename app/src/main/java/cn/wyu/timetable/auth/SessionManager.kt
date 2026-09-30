package cn.wyu.timetable.auth

import cn.wyu.timetable.AppCore
import org.json.JSONObject

/** 管理 CAS、正方登录和会话续期。 */
class SessionManager {

    /** 静默登录需要验证码时通知设置页。 */
    var onReLoginNeeded: ((String) -> Unit)? = null

    private val account get() = AppCore.account
    private val engine get() = AppCore.engine
    private val vault = PasswordVault()

    fun login(username: String, password: String, captcha: String? = null, state: CaptchaState? = null): LoginOutcome {
        val outcome = when {
            state != null && !state.cas -> ChengfangAuthClient(engine).login(username, password, captcha)
            else -> {
                val cas = CasAuthClient(engine).login(username, password, captcha, state)
                // 只有登录页结构异常时才切换到门户登录表单。
                val structural = cas is LoginOutcome.Failed && cas.message.contains("无法解析")
                if (structural && state == null && captcha == null) {
                    ChengfangAuthClient(engine).login(username, password, null)
                } else cas
            }
        }
        if (outcome is LoginOutcome.Success) {
            val sealed = vault.encrypt(password)
            if (sealed != null) account.save(username, outcome.displayName, sealed.cipher, sealed.iv)
            // 加密失败时不能用 NULL 覆盖已有凭据。
            AppCore.persistCookies()
        }
        return outcome
    }

    fun probe(): Boolean = runCatching {
        // 先建立门户导航上下文。
        val welcome = engine.request(
            "GET", "https://jxgl.wyu.edu.cn/new/welcome.page?ui=new", contentType = null
        )
        if (Regex("userName\\s*:\\s*'([^']+)'").containsMatchIn(welcome.body)) return@runCatching true
        val menu = engine.request(
            "POST", "https://jxgl.wyu.edu.cn/new/desktop/getMenu",
            referer = "https://jxgl.wyu.edu.cn/new/welcome.page?ui=new"
        )
        val body = menu.body.trim()
        menu.status == 200 && (body.startsWith("[") ||
            runCatching { JSONObject(body).optInt("code", -401) != -401 }.getOrDefault(false))
    }.getOrDefault(false)

    fun loggedIn(): Boolean = account.get() != null && probe()

    /** 检查会话，必要时使用密封密码静默登录。 */
    fun ensureSession(silent: Boolean = false): Boolean {
        if (probe()) return true
        val row = account.get() ?: return false
        val cipher = row.passwordCipher ?: return false
        val iv = row.passwordIv ?: return false
        val password = vault.decrypt(PasswordVault.Sealed(cipher, iv))
        if (password == null) {
            if (!silent) onReLoginNeeded?.invoke(row.username)
            return false
        }
        return when (login(row.username, password)) {
            is LoginOutcome.Success -> true
            is LoginOutcome.NeedCaptcha -> {
                if (!silent) onReLoginNeeded?.invoke(row.username)
                false
            }
            is LoginOutcome.Failed -> {
                if (!silent) onReLoginNeeded?.invoke(row.username)
                false
            }
        }
    }

    fun logout() {
        AppCore.cookieJar.clear()
        AppCore.persistCookies()
        account.clearAll()
    }
}
