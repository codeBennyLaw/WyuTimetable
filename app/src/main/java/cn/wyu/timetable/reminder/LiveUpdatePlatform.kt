package cn.wyu.timetable.reminder

import android.app.Notification
import android.app.NotificationManager
import android.os.Build
import androidx.annotation.ChecksSdkIntAtLeast

/** 以实际接口和通知资格兼容 Android 16 初版及后续的提升规则。 */
object LiveUpdatePlatform {
    // Notification.EXTRA_REQUEST_PROMOTED_ONGOING 自 36.1 起公开；36.0 仍使用原有提升规则。
    private const val REQUEST_PROMOTION = "android.requestPromotedOngoing"

    @ChecksSdkIntAtLeast(api = 36)
    fun isSupported(): Boolean = Build.VERSION.SDK_INT >= 36

    fun canPost(manager: NotificationManager): Boolean = isSupported() && manager.canPostPromotedNotifications()

    /** MagicOS 11 / Android 17 未正确绑定同一应用第二个实时渠道的授权按钮。 */
    fun requiresSharedProgressChannel(): Boolean = Build.VERSION.SDK_INT == 37 &&
        Build.MANUFACTURER.equals("HONOR", ignoreCase = true)

    fun isEligible(notification: Notification): Boolean? =
        if (isSupported()) notification.hasPromotableCharacteristics() else null

    fun isPromoted(notification: Notification): Boolean = isSupported() &&
        notification.flags and Notification.FLAG_PROMOTED_ONGOING != 0

    /** 百分比进度与课程倒计时共用同一套系统样式和提升兼容规则。 */
    fun buildProgress(builder: Notification.Builder, progress: Int, shortText: String? = null): Notification {
        if (isSupported()) {
            builder.setStyle(Notification.ProgressStyle().setProgress(progress.coerceIn(0, 100)))
            if (shortText != null) builder.setShortCriticalText(shortText)
        }
        return build(builder)
    }

    fun build(builder: Notification.Builder): Notification {
        builder.setColorized(false)
        if (!isSupported()) return builder.build()
        builder.extras.putBoolean(REQUEST_PROMOTION, true)
        val standard = builder.build()
        if (standard.hasPromotableCharacteristics()) return standard

        // AOSP Android 16 初版要求 colorized；16.1 的新版规则反而禁止它。
        // 部分 ROM 同时保留新接口和旧规则，因此以系统的资格判断为准。
        // 参见 frameworks/base 的 android16-release、android16-qpr2-release
        // core/java/android/app/Notification.java 中 hasPromotableCharacteristics()。
        val legacy = builder.setColorized(true).build()
        return if (legacy.hasPromotableCharacteristics()) legacy else builder.setColorized(false).build()
    }
}
