package cn.wyu.timetable.auth

import cn.wyu.timetable.net.HttpEngine
import org.json.JSONArray
import org.json.JSONObject

/** 只把明确的认证失效判为未登录，连接和响应错误继续向调用方传递。 */
internal object SessionProbe {
    private const val WELCOME = "https://jxgl.wyu.edu.cn/new/welcome.page?ui=new"

    fun check(engine: HttpEngine): LoginOutcome.Success? = try {
        val welcome = engine.request("GET", WELCOME, contentType = null)
        val name = Regex("userName\\s*:\\s*'([^']+)'").find(welcome.body)?.groupValues?.get(1)
        if (welcome.status == 200 && name != null) LoginOutcome.Success(name)
        else if (welcome.requiresLogin()) null
        else {
            val menu = engine.request("POST", "https://jxgl.wyu.edu.cn/new/desktop/getMenu", referer = WELCOME)
            if (menu.requiresLogin()) null
            else {
                if (menu.status != 200) throw HttpEngine.UnexpectedResponse()
                val body = menu.body.trim()
                if (body.startsWith("[")) {
                    if (runCatching { JSONArray(body) }.isFailure) throw HttpEngine.UnexpectedResponse()
                    LoginOutcome.Success("")
                } else {
                    val code = runCatching { JSONObject(body).optString("code") }.getOrNull()
                    when (code) {
                        "401", "-401" -> null
                        "0", "200" -> LoginOutcome.Success("")
                        else -> throw HttpEngine.UnexpectedResponse()
                    }
                }
            }
        }
    } catch (_: HttpEngine.SessionExpired) { null }
}
