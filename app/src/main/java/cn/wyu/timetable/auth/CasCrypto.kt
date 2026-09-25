package cn.wyu.timetable.auth

import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/** 两种登录流程共用的密码加密方法。 */
object CasCrypto {
    const val DEFAULT_CHARSET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz2345678"

    fun casEncrypt(password: String, salt: String, charset: String = DEFAULT_CHARSET): String? {
        if (salt.toByteArray(Charsets.UTF_8).size != 16) return null
        val alphabet = charset.takeIf { it.length >= 32 } ?: DEFAULT_CHARSET
        val random = SecureRandom()
        fun rand(length: Int) = String(CharArray(length) { alphabet[random.nextInt(alphabet.length)] })
        val plain = rand(64) + password
        val iv = rand(16)
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(
            Cipher.ENCRYPT_MODE,
            SecretKeySpec(salt.toByteArray(Charsets.UTF_8), "AES"),
            IvParameterSpec(iv.toByteArray(Charsets.UTF_8))
        )
        return Base64.getEncoder().encodeToString(cipher.doFinal(plain.toByteArray(Charsets.UTF_8)))
    }

    fun cfEncrypt(password: String, verifyCode: String): String? {
        if (verifyCode.length != 4) return null
        val cipher = Cipher.getInstance("AES/ECB/PKCS5Padding")
        cipher.init(
            Cipher.ENCRYPT_MODE,
            SecretKeySpec(verifyCode.repeat(4).toByteArray(Charsets.UTF_8), "AES")
        )
        return cipher.doFinal(password.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    }

    fun extractSaltAndExecution(html: String): Pair<String, String>? {
        val salt = Regex("id=\"pwdEncryptSalt\"[^>]*value=\"([^\"]+)\"").find(html)?.groupValues?.get(1)
            ?: Regex("pwdEncryptSalt[^>]*value=\"([^\"]+)\"").find(html)?.groupValues?.get(1)
            ?: return null
        val execution = Regex("name=\"execution\"[^>]*value=\"([^\"]*)\"").find(html)?.groupValues?.get(1) ?: "e1s1"
        return salt to execution
    }

    /** 从页面脚本中读取 CAS 随机字符表。 */
    fun extractCharset(js: String): String? {
        val candidates = Regex("[\"']([A-Za-z0-9]{40,70})[\"']").findAll(js).map { it.groupValues[1] }.toList()
        return candidates.firstOrNull { it.contains("2345678") && it.any(Char::isUpperCase) && it.any(Char::isLowerCase) }
            ?: candidates.firstOrNull { it.any(Char::isUpperCase) && it.any(Char::isLowerCase) && it.any(Char::isDigit) }
    }

    fun needsCaptcha(html: String): Boolean =
        html.contains("captcha", ignoreCase = true) || html.contains("验证码")
}
