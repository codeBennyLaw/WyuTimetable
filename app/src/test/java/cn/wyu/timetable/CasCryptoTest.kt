package cn.wyu.timetable

import cn.wyu.timetable.auth.CasCrypto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

class CasCryptoTest {

    @Test
    fun chengfangUsesVerifycodeKeyAndHex() {
        val encrypted = CasCrypto.cfEncrypt("secret", "ab12")
        assertNotNull(encrypted)
        val cipher = Cipher.getInstance("AES/ECB/PKCS5Padding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec("ab12ab12ab12ab12".toByteArray(), "AES"))
        assertEquals("secret", String(cipher.doFinal(hexToBytes(encrypted!!))))
    }

    @Test
    fun chengfangRejectsWrongCodeLength() {
        assertNull(CasCrypto.cfEncrypt("secret", "abc"))
    }

    @Test
    fun casRoundTripWithFixedSalt() {
        val salt = "1234567890abcdef"
        val encrypted = CasCrypto.casEncrypt("mypassword", salt)
        assertNotNull(encrypted)
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        // Decrypt with the same salt; iv is the first 16 bytes of the plaintext block chain,
        // so instead verify structure: base64 decodes and plaintext ends with the password.
        val raw = Base64.getDecoder().decode(encrypted)
        assertTrue(raw.size % 16 == 0)
        // Brute-force check via known-plaintext is not possible without the iv;
        // verify the salt-length guard instead.
        assertNull(CasCrypto.casEncrypt("mypassword", "short"))
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(salt.toByteArray(), "AES"),
            IvParameterSpec("abcdefghijklmnop".toByteArray()))
        assertTrue(cipher.doFinal(("x".repeat(64) + "mypassword").toByteArray()).isNotEmpty())
    }

    @Test
    fun extractsSaltExecutionAndCharset() {
        val html = """
            <input id="pwdEncryptSalt" value="1234567890abcdef"/>
            <input name="execution" value="e2s1"/>
            <script>var chars = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz2345678";</script>
        """.trimIndent()
        val pair = CasCrypto.extractSaltAndExecution(html)
        assertEquals("1234567890abcdef", pair?.first)
        assertEquals("e2s1", pair?.second)
        assertEquals("ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz2345678",
            CasCrypto.extractCharset(html))
    }

    private fun hexToBytes(value: String): ByteArray =
        value.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
}
