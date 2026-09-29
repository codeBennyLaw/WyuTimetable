package cn.wyu.timetable.auth

import cn.wyu.timetable.net.HttpEngine
import org.json.JSONObject
import java.net.URLEncoder

/** 学校 CAS 登录客户端，最终 Cookie 由门户保存。 */
class CasAuthClient(private val engine: HttpEngine) {

    companion object {
        private const val AUTH_BASE = "https://authserver.wyu.edu.cn"
        /** CAS 将票据直接返回门户 SSO 地址。 */
        private const val SERVICE = "https://jxgl.wyu.edu.cn/new/ssoLogin"
    }

    private fun loginUrl() =
        "$AUTH_BASE/authserver/login?service=" + URLEncoder.encode(SERVICE, "UTF-8")

    fun login(username: String, password: String, captcha: String? = null, state: CaptchaState? = null): LoginOutcome {
        val salt: String
        val execution: String
        val charset: String
        val url = loginUrl()
        if (state == null) {
            // CAS 握手前先访问门户首页。
            runCatching { engine.request("GET", "https://jxgl.wyu.edu.cn/", contentType = null) }
            val page = runCatching { engine.request("GET", url, contentType = null) }
                .getOrElse { return LoginOutcome.Failed(networkMessage(it)) }
            // 已有 CAS 票据时可直接跳回门户。
            val resolved = runCatching {
                if (page.status in 300..399) engine.followRedirects(page) else page
            }.getOrElse { return LoginOutcome.Failed(networkMessage(it)) }
            if (!resolved.url.contains("authserver.wyu.edu.cn")) return verifySession()
            val parsed = CasCrypto.extractSaltAndExecution(resolved.body)
                ?: return LoginOutcome.Failed("无法解析统一身份认证登录页")
            salt = parsed.first
            execution = parsed.second
            charset = resolveCharset(resolved.body, resolved.url)
        } else {
            salt = state.salt
            execution = state.execution
            charset = state.charset
        }
        val encrypted = CasCrypto.casEncrypt(password, salt, charset.ifEmpty { CasCrypto.DEFAULT_CHARSET })
            ?: return LoginOutcome.Failed("登录页参数不完整，请改用教务系统直接登录")
        val params = linkedMapOf(
            "username" to username,
            "password" to encrypted,
            "cllt" to "userNameLogin",
            "dllt" to "generalLogin",
            "lt" to "",
            "execution" to execution,
            "_eventId" to "submit",
            "rmShown" to "1"
        )
        if (captcha != null) params["captcha"] = captcha
        val posted = runCatching { engine.request("POST", url, params, referer = url) }
            .getOrElse { return LoginOutcome.Failed(networkMessage(it)) }
        val final = runCatching { engine.followRedirects(posted) }
            .getOrElse { return LoginOutcome.Failed(networkMessage(it)) }
        val body = final.body
        if (final.url.contains("authserver.wyu.edu.cn") || body.contains("pwdEncryptSalt")) {
            // 通常不需要验证码，服务器明确要求时才请求。
            if (captcha == null && CasCrypto.needsCaptcha(body)) {
                val image = runCatching {
                    engine.bytes("$AUTH_BASE/authserver/getCaptcha.htl?" + System.currentTimeMillis(), referer = url)
                }.getOrElse { return LoginOutcome.Failed(networkMessage(it)) }
                return LoginOutcome.NeedCaptcha(image.bytes, CaptchaState(true, salt, execution, charset))
            }
            return LoginOutcome.Failed(parseLoginError(body))
        }
        return verifySession()
    }

    /** 从门户外部脚本读取随机字符表。 */
    private fun resolveCharset(html: String, pageUrl: String): String {
        CasCrypto.extractCharset(html)?.let { return it }
        val candidates = Regex("src=\"([^\"]+\\.js[^\"]*)\"").findAll(html)
            .map { it.groupValues[1] }
            .sortedByDescending { it.contains("encrypt") }
            .take(4)
        candidates.forEach { src ->
            val absolute = if (src.startsWith("http")) src else AUTH_BASE + src
            val js = runCatching { engine.request("GET", absolute, referer = pageUrl, contentType = null) }
                .getOrNull()?.body ?: return@forEach
            CasCrypto.extractCharset(js)?.let { return it }
        }
        return ""
    }

    private fun verifySession(): LoginOutcome {
        // 认证请求始终携带欢迎页来源。
        val welcome = runCatching {
            engine.request("GET", "https://jxgl.wyu.edu.cn/new/welcome.page?ui=new", contentType = null)
        }.getOrElse { return LoginOutcome.Failed(networkMessage(it)) }
        val name = Regex("userName\\s*:\\s*'([^']+)'").find(welcome.body)?.groupValues?.get(1).orEmpty()
        val menu = runCatching {
            engine.request(
                "POST", "https://jxgl.wyu.edu.cn/new/desktop/getMenu",
                referer = "https://jxgl.wyu.edu.cn/new/welcome.page?ui=new"
            )
        }.getOrElse { return LoginOutcome.Failed(networkMessage(it)) }
        // 菜单接口返回 JSON 数组，不是 code 包装对象。
        val body = menu.body.trim()
        val authenticated = body.startsWith("[") ||
            runCatching { JSONObject(body).optInt("code", -401) != -401 }.getOrDefault(false)
        if (!authenticated && name.isEmpty()) return LoginOutcome.Failed("登录会话未建立，请重试")
        return LoginOutcome.Success(name)
    }

    private fun parseLoginError(body: String): String = when {
        body.contains("密码错误") -> "密码错误"
        body.contains("验证码") && body.contains("错误") -> "验证码错误或不匹配"
        body.contains("账号已锁定") -> "账号已锁定"
        body.contains("预计解冻时间") -> "账号临时冻结，请稍后再试"
        else -> "统一身份认证登录失败"
    }

    private fun networkMessage(error: Throwable): String =
        (error as? HttpEngine.WafBlocked)?.message
            ?: (error as? HttpEngine.SessionExpired)?.message
            ?: "网络请求失败：${error.message ?: "未知错误"}"
}
