package cn.wyu.timetable.ui.feedback

import cn.wyu.timetable.net.PortalIssue
import cn.wyu.timetable.sync.RefreshCancellation

internal fun shortFailureMessage(message: String, fallback: String): String =
    PortalIssue.fromMessage(message)?.label ?: fallback

internal fun isRefreshWarning(message: String) = message.startsWith("部分") ||
    PortalIssue.fromMessage(message)?.isWarning == true

/** 通知的文案、状态和操作；队列比较消息时不依赖视图内部结构。 */
internal data class FeedbackMessage(
    val text: String,
    val busy: Boolean,
    val mark: FeedbackMark,
    val shortText: String?,
    val autoDismissMillis: Long? = null,
    val action: (() -> Unit)? = null,
    val cancelRefresh: RefreshCancellation? = null,
    val updateInPlace: Boolean = false,
    val afterHidden: (() -> Unit)? = null
) {
    val label: String get() {
        val message = shortText ?: text
        return when {
            message == "当前已是最新版本" -> "已是最新版"
            message == "正在下载" -> "下载中"
            message == "教务信息已更新" -> "更新完成"
            message == "已退出登录" -> "已退出"
            message == "已取消刷新" -> "刷新已取消"
            !busy && mark != FeedbackMark.SUCCESS -> shortFailureMessage(message, message)
            busy -> message.removePrefix("正在").trimEnd('…', '.')
            else -> message
        }
    }
    fun sameDisplay(other: FeedbackMessage) = label == other.label && busy == other.busy && mark == other.mark &&
        action == null && other.action == null && afterHidden == null && other.afterHidden == null &&
        updateInPlace == other.updateInPlace && cancelRefresh === other.cancelRefresh
}
