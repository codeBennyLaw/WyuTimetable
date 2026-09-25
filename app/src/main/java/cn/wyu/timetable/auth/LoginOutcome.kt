package cn.wyu.timetable.auth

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
    data class Failed(val message: String) : LoginOutcome()
}
