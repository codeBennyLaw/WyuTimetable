package cn.wyu.timetable

import org.junit.Assert.assertEquals
import org.junit.Test

class DigestHexTest {
    @Test fun everyByteMatchesThePersistedDigestFormat() {
        val bytes = ByteArray(256) { it.toByte() }
        assertEquals(bytes.joinToString("") { "%02x".format(it) }, bytes.toDigestHex())
    }
}
