package cn.wyu.timetable.auth

import cn.wyu.timetable.net.HttpEngine

/** 在显示验证码和提交验证码之间保存的登录状态。 */
data class CaptchaState(
    val cas: Boolean,
    val salt: String = "",
    val execution: String = "",
    val charset: String = ""
)

sealed class LoginOutcome {
    data class Success(val displayName: String) : LoginOutcome()
    data class NeedCaptcha(val image: ByteArray, val state: CaptchaState) : LoginOutcome()
    data class Failed(val message: String, val cause: Throwable? = null) : LoginOutcome()

    companion object {
        fun failure(error: Throwable) = Failed(HttpEngine.failureMessage(error), error)
    }

    /** 后台续期失败时，连接错误不能引导用户重新输入密码。 */
    internal fun sessionReady(onReLoginNeeded: () -> Unit): Boolean {
        if (this is Success) return true
        if (this is Failed) cause?.takeUnless { it is HttpEngine.SessionExpired }?.let { throw it }
        onReLoginNeeded()
        return false
    }
}
