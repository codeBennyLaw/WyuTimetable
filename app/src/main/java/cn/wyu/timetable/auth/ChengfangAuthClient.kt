package cn.wyu.timetable.auth

import cn.wyu.timetable.net.HttpEngine
import org.json.JSONObject

/** 正方桌面门户的备用登录流程。 */
class ChengfangAuthClient(private val engine: HttpEngine) {

    companion object {
        private const val BASE = "https://jxgl.wyu.edu.cn"
    }

    fun login(username: String, password: String, captcha: String? = null): LoginOutcome {
        runCatching { engine.request("GET", "$BASE/", contentType = null) }
            .onFailure { return LoginOutcome.Failed(networkMessage(it)) }
        if (captcha == null) {
            val image = runCatching {
                engine.bytes("$BASE/yzm?d=" + System.currentTimeMillis(), referer = "$BASE/new/login")
            }.getOrElse { return LoginOutcome.Failed(networkMessage(it)) }
            return LoginOutcome.NeedCaptcha(image.bytes, CaptchaState(false))
        }
        val encrypted = CasCrypto.cfEncrypt(password, captcha)
            ?: return LoginOutcome.Failed("验证码必须为 4 位")
        val posted = runCatching {
            engine.request(
                "POST", "$BASE/new/login",
                mapOf("account" to username, "pwd" to encrypted, "verifycode" to captcha),
                referer = "$BASE/new/login"
            )
        }.getOrElse { return LoginOutcome.Failed(networkMessage(it)) }
        val json = runCatching { JSONObject(posted.body) }.getOrElse {
            return LoginOutcome.Failed("教务系统登录响应异常")
        }
        val code = json.optInt("code", -1)
        if (code < 0) return LoginOutcome.Failed(json.optString("message", "教务系统登录失败"))
        val menu = runCatching {
            engine.request("POST", "$BASE/new/desktop/getMenu", referer = "$BASE/new/welcome.page?ui=new")
        }.getOrElse { return LoginOutcome.Failed(networkMessage(it)) }
        val menuCode = runCatching { JSONObject(menu.body).optInt("code", -401) }.getOrDefault(-401)
        if (menuCode == -401) return LoginOutcome.Failed("登录会话未建立，请重试")
        val name = runCatching {
            val welcome = engine.request("GET", "$BASE/new/welcome.page?ui=new")
            Regex("userName\\s*:\\s*'([^']+)'").find(welcome.body)?.groupValues?.get(1).orEmpty()
        }.getOrDefault("")
        return LoginOutcome.Success(name)
    }

    private fun networkMessage(error: Throwable): String =
        (error as? HttpEngine.WafBlocked)?.message
            ?: (error as? HttpEngine.SessionExpired)?.message
            ?: "网络请求失败：${error.message ?: "未知错误"}"
}
