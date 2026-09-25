package cn.wyu.timetable

import cn.wyu.timetable.reminder.vendor.IntegrationTier
import cn.wyu.timetable.reminder.vendor.VendorDetector
import cn.wyu.timetable.reminder.vendor.VendorFamily
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VendorCompatibilityTest {
    @Test
    fun detectsXiaomiAndKeepsPartnerBoundary() {
        val result = VendorDetector.detect("XIAOMI", "Redmi", "HyperOS", sdkInt = 35)
        assertEquals(VendorFamily.XIAOMI_HYPEROS, result.family)
        assertEquals(IntegrationTier.PARTNER_SDK, result.tier)
        assertTrue(result.usesStandardNotification)
    }

    @Test
    fun detectsHonorOppoAndVivoAliases() {
        assertEquals(
            VendorFamily.HONOR_MAGICOS,
            VendorDetector.detect("HONOR", "Magic", "MagicOS", sdkInt = 35).family
        )
        assertEquals(
            VendorFamily.OPPO_COLOROS,
            VendorDetector.detect("realme", "RMX", "ColorOS", sdkInt = 35).family
        )
        assertEquals(
            VendorFamily.VIVO_ORIGINOS,
            VendorDetector.detect("vivo", "iQOO", "OriginOS", sdkInt = 35).family
        )
    }

    @Test
    fun android16UsesPublicLiveUpdateAcrossVendors() {
        listOf(
            "xiaomi" to "redmi",
            "honor" to "magic",
            "oppo" to "oneplus",
            "vivo" to "iqoo"
        ).forEach { (manufacturer, brand) ->
            val result = VendorDetector.detect(manufacturer, brand, "Android 16", sdkInt = 36)
            assertEquals(IntegrationTier.PUBLIC_API, result.tier)
        }
    }

    @Test
    fun unknownDeviceUsesStandardFallback() {
        val result = VendorDetector.detect("Google", "Pixel", "Android", sdkInt = 35)
        assertEquals(VendorFamily.OTHER, result.family)
        assertEquals(IntegrationTier.STANDARD_FALLBACK, result.tier)
        assertTrue(result.usesStandardNotification)
    }
}
