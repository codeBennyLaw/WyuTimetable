package cn.wyu.timetable.net

import java.io.IOException
import java.net.SocketTimeoutException
import javax.net.ssl.SSLException
import org.json.JSONException

internal enum class PortalIssue(val label: String, val isWarning: Boolean = false) {
    CONNECTION("教务连接失败"),
    TIMEOUT("教务请求超时"),
    SECURE_CONNECTION("安全连接失败"),
    MAINTENANCE("教务维护中", true),
    BUSY("教务请求过频", true),
    ACCESS("教务访问受限"),
    SERVICE("教务服务异常"),
    RESPONSE("教务响应异常"),
    DETECTION_FAILED("检测失败"),
    NO_ACCOUNT("请先登录", true),
    EXPIRED("请重新登录", true),
    ACCOUNT_CHANGED("账号已变化", true),
    REFRESH_TIMEOUT("刷新超时"),
    CHANGED("数据有变化", true),
    INCOMPLETE("数据不完整"),
    EMPTY_SCHEDULE("教务课表为空"),
    MISSING_DATES("学期日期缺失"),
    DUPLICATE_SCHEDULE("课程安排重复"),
    PARTIAL_SYNC("部分同步失败", true),
    MISSING_TERMS("部分学期待补", true),
    EXAMS_PENDING("考试待更新", true),
    GRADES_PENDING("成绩待更新", true),
    PARTIAL_REFRESH("部分更新失败", true);

    companion object {
        fun connection(error: Throwable?): PortalIssue = when (error) {
            is SocketTimeoutException -> TIMEOUT
            is SSLException -> SECURE_CONNECTION
            else -> CONNECTION
        }

        fun from(error: Throwable): PortalIssue? = when (error) {
            is HttpEngine.SessionExpired -> fromMessage(error.message.orEmpty()) ?: EXPIRED
            is HttpEngine.RequestBudgetExpired -> REFRESH_TIMEOUT
            is HttpEngine.ConnectionUnavailable -> error.issue
            is HttpEngine.WafBlocked -> error.issue
            is HttpEngine.UnexpectedResponse, is HttpEngine.UntrustedUrl, is JSONException -> RESPONSE
            is IOException -> connection(error)
            else -> fromMessage(error.message.orEmpty())
        }

        fun fromMessage(message: String): PortalIssue? {
            entries.firstOrNull { message == it.label }?.let { return it }
            return when {
                message.startsWith("部分更新失败") -> PARTIAL_REFRESH
                message.startsWith("部分信息已更新") -> PARTIAL_SYNC
                message.startsWith("部分学期待补齐") -> MISSING_TERMS
                "账号已变化" in message || "登录会话已变化" in message -> ACCOUNT_CHANGED
                "请先" in message && "登录" in message -> NO_ACCOUNT
                "重新登录" in message || "登录已失效" in message || "登录失效" in message || "登录会话已失效" in message -> EXPIRED
                "系统维护" in message -> MAINTENANCE
                "刷新超时" in message -> REFRESH_TIMEOUT
                "防火墙" in message || "暂时拒绝请求" in message -> ACCESS
                HttpEngine.CONNECTION_MESSAGE in message -> CONNECTION
                "教务系统响应异常" in message || "响应格式错误" in message || "登录响应异常" in message -> RESPONSE
                "学期日期" in message && ("不完整" in message || "不可用" in message || "缺失" in message) -> MISSING_DATES
                "无法区分的重复安排" in message -> DUPLICATE_SCHEDULE
                "课表为空" in message -> EMPTY_SCHEDULE
                "正在变化" in message || "已在其他刷新中更新" in message -> CHANGED
                "数据未完整" in message || "分页不完整" in message || "分页重复" in message ||
                    "分页超出" in message || "分页超过限制" in message -> INCOMPLETE
                else -> entries.firstOrNull { message.startsWith("${it.label}；") }
            }
        }

        fun message(error: Throwable): String? =
            from(error)?.let { if (it == CONNECTION) HttpEngine.CONNECTION_MESSAGE else it.label } ?: error.message
    }
}
