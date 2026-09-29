package cn.wyu.timetable.reminder.vendor

import android.os.Build

/** 厂商判断仅作提示；公开 API 只能提交标准持续通知，最终展示由系统决定。 */
enum class VendorFamily(val displayName: String) {
    XIAOMI_HYPEROS("小米 HyperOS"),
    HONOR_MAGICOS("荣耀 MagicOS"),
    OPPO_COLOROS("OPPO ColorOS"),
    VIVO_ORIGINOS("vivo OriginOS"),
    HUAWEI_HARMONYOS("华为 HarmonyOS"),
    MEIZU_FLYME("魅族 Flyme"),
    OTHER("标准 Android")
}

enum class IntegrationTier {
    /** 已接入公开 SDK/API。 */
    PUBLIC_API,
    /** 需要厂商准入、签名或服务权限。 */
    PARTNER_SDK,
    /** 仅支持标准 Android 持续通知。 */
    STANDARD_FALLBACK
}

data class VendorCompatibility(
    val family: VendorFamily,
    val tier: IntegrationTier,
    val systemVersion: String,
    val explanation: String
) {
    val usesStandardNotification: Boolean
        get() = true
}

/** 独立检测厂商和系统版本，不依赖 Context。 */
object VendorDetector {
    fun detect(
        manufacturer: String = Build.MANUFACTURER,
        brand: String = Build.BRAND,
        osVersion: String = Build.VERSION.INCREMENTAL,
        sdkInt: Int = Build.VERSION.SDK_INT
    ): VendorCompatibility {
        val value = "$manufacturer $brand".lowercase()
        val family = when {
            value.contains("xiaomi") || value.contains("redmi") || value.contains("poco") ->
                VendorFamily.XIAOMI_HYPEROS
            value.contains("honor") -> VendorFamily.HONOR_MAGICOS
            value.contains("oppo") || value.contains("oneplus") || value.contains("realme") ->
                VendorFamily.OPPO_COLOROS
            value.contains("vivo") || value.contains("iqoo") -> VendorFamily.VIVO_ORIGINOS
            value.contains("huawei") || value.contains("honor") && value.contains("harmony") ->
                VendorFamily.HUAWEI_HARMONYOS
            value.contains("meizu") -> VendorFamily.MEIZU_FLYME
            else -> VendorFamily.OTHER
        }
        if (sdkInt >= 36) {
            return VendorCompatibility(
                family, IntegrationTier.PUBLIC_API, osVersion,
                "有 Android 16.1 Live Updates 接口时请求系统提升；${family.displayName} 的厂商胶囊未接入，是否显示需真机验证"
            )
        }
        return when (family) {
            VendorFamily.OTHER -> VendorCompatibility(
                family, IntegrationTier.STANDARD_FALLBACK, osVersion,
                "使用标准 Android 持续通知"
            )
            else -> VendorCompatibility(
                family, IntegrationTier.PARTNER_SDK, osVersion,
                "${family.displayName}：仅接入标准持续通知，尚未接入厂商胶囊接口；不能保证显示胶囊"
            )
        }
    }
}

/** 厂商扩展点。未获得官方 SDK、签名或准入前，不猜测私有 action/extra。 */
interface LiveSurfaceAdapter {
    val family: VendorFamily
    val tier: IntegrationTier
    fun isAvailable(): Boolean = false
    fun publish(): Boolean = false
    fun cancel() = Unit
}

object VendorLiveSurfaceRegistry {
    private val adapters = emptyList<LiveSurfaceAdapter>()

    fun adapterFor(family: VendorFamily): LiveSurfaceAdapter? =
        adapters.firstOrNull { it.family == family && it.isAvailable() }
}
