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
            .onFailure { return LoginOutcome.failure(it) }
        if (captcha == null) {
            val image = runCatching {
                engine.bytes("$BASE/yzm?d=" + System.currentTimeMillis(), referer = "$BASE/new/login")
            }.getOrElse { return LoginOutcome.failure(it) }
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
        }.getOrElse { return LoginOutcome.failure(it) }
        val json = runCatching { JSONObject(posted.body) }.getOrElse {
            return LoginOutcome.Failed("教务系统登录响应异常", HttpEngine.UnexpectedResponse())
        }
        val code = json.optInt("code", -1)
        if (code < 0) return LoginOutcome.Failed(json.optString("message", "教务系统登录失败"))
        return runCatching {
            SessionProbe.check(engine) ?: LoginOutcome.Failed("登录会话未建立，请重试", HttpEngine.SessionExpired("登录会话未建立，请重试"))
        }.getOrElse { LoginOutcome.failure(it) }
    }
}
