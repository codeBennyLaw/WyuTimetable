package cn.wyu.timetable.reminder

import android.app.Notification
import android.app.NotificationManager
import android.os.Build
import android.util.Log

/** 以实际接口和通知资格兼容 Android 16 初版及后续的提升规则。 */
object LiveUpdatePlatform {
    private val characteristics by lazy {
        runCatching { Notification::class.java.getMethod("hasPromotableCharacteristics") }.getOrNull()
    }
    private val permission by lazy {
        runCatching { NotificationManager::class.java.getMethod("canPostPromotedNotifications") }.getOrNull()
    }
    private val request by lazy {
        runCatching {
            Notification.Builder::class.java.getMethod("setRequestPromotedOngoing", Boolean::class.javaPrimitiveType)
        }.getOrNull()
    }

    fun isSupported(): Boolean = Build.VERSION.SDK_INT >= 36 &&
        characteristics != null && permission != null

    fun canPost(manager: NotificationManager): Boolean = isSupported() && runCatching {
        permission?.invoke(manager) as? Boolean ?: false
    }.getOrDefault(false)

    /** MagicOS 11 / Android 17 未正确绑定同一应用第二个实时渠道的授权按钮。 */
    fun requiresSharedProgressChannel(): Boolean = Build.VERSION.SDK_INT == 37 &&
        Build.MANUFACTURER.equals("HONOR", ignoreCase = true)

    fun isEligible(notification: Notification): Boolean? = runCatching {
        characteristics?.invoke(notification) as? Boolean
    }.getOrNull()

    /** 百分比进度与课程倒计时共用同一套系统样式和提升兼容规则。 */
    fun buildProgress(builder: Notification.Builder, progress: Int, shortText: String? = null): Notification {
        if (isSupported()) {
            runCatching {
                val type = Class.forName("android.app.Notification\$ProgressStyle")
                val style = type.getConstructor().newInstance()
                type.getMethod("setProgress", Int::class.javaPrimitiveType)
                    .invoke(style, progress.coerceIn(0, 100))
                builder.setStyle(style as Notification.Style)
            }.onFailure { Log.w("WyuLiveUpdate", "ProgressStyle 不可用，使用标准进度条", it) }
            if (shortText != null) runCatching {
                Notification.Builder::class.java.getMethod("setShortCriticalText", String::class.java)
                    .invoke(builder, shortText)
            }.onFailure { Log.w("WyuLiveUpdate", "无法设置实时通知摘要", it) }
        }
        return build(builder)
    }

    fun build(builder: Notification.Builder): Notification {
        builder.setColorized(false)
        if (!isSupported()) return builder.build()
        runCatching { request?.invoke(builder, true) }
            .onFailure { Log.w("WyuLiveUpdate", "无法请求实时通知提升", it) }
        val standard = builder.build()
        if (isEligible(standard) != false) return standard

        // AOSP Android 16 初版要求 colorized；16.1 的新版规则反而禁止它。
        // 部分 ROM 同时保留新接口和旧规则，因此以系统的资格判断为准。
        // 参见 frameworks/base 的 android16-release、android16-qpr2-release
        // core/java/android/app/Notification.java 中 hasPromotableCharacteristics()。
        val legacy = builder.setColorized(true).build()
        return if (isEligible(legacy) == true) legacy else builder.setColorized(false).build()
    }
}
