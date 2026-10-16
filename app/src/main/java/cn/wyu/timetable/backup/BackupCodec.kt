package cn.wyu.timetable.backup

import org.json.JSONObject
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** 独立于设备 Keystore 的可迁移文件；凭据只出现在认证加密的载荷中。 */
object BackupCodec {
    const val MAX_BYTES = 32 * 1024 * 1024
    private const val FORMAT = "wyu-timetable-backup"
    private const val ITERATIONS = 210_000
    private val random = SecureRandom()

    fun encode(payload: JSONObject, password: String = ""): ByteArray {
        require(!payload.getJSONObject("sections").has("account") || password.isNotEmpty()) { "包含账号时请设置备份密码" }
        val envelope = JSONObject().put("format", FORMAT).put("version", 1).put("encrypted", password.isNotEmpty())
        if (password.isEmpty()) envelope.put("payload", payload) else {
            val salt = ByteArray(16).also(random::nextBytes)
            val iv = ByteArray(12).also(random::nextBytes)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key(password, salt), GCMParameterSpec(128, iv))
            cipher.updateAAD(FORMAT.toByteArray(Charsets.UTF_8))
            val encrypted = cipher.doFinal(payload.toString().toByteArray(Charsets.UTF_8))
            envelope.put("salt", base64(salt)).put("iv", base64(iv)).put("payload", base64(encrypted))
        }
        return envelope.toString().toByteArray(Charsets.UTF_8).also {
            require(it.size <= MAX_BYTES) { "备份数据超过 32 MB，无法导出" }
        }
    }

    fun envelope(bytes: ByteArray): JSONObject {
        require(bytes.size <= MAX_BYTES) { "备份文件超过 32 MB" }
        val value = JSONObject(String(bytes, Charsets.UTF_8))
        require(value.optString("format") == FORMAT && value.optInt("version") == 1 &&
            value.opt("encrypted") is Boolean) { "不是受支持的五邑课表备份文件" }
        return value
    }

    fun decode(envelope: JSONObject, password: String = ""): JSONObject {
        if (!envelope.getBoolean("encrypted")) {
            val payload = envelope.getJSONObject("payload")
            require(!payload.getJSONObject("sections").has("account")) { "账号备份必须经过加密" }
            return payload
        }
        require(password.isNotEmpty()) { "请输入备份密码" }
        return try {
            val salt = Base64.getDecoder().decode(envelope.getString("salt"))
            val iv = Base64.getDecoder().decode(envelope.getString("iv"))
            require(salt.size == 16 && iv.size == 12)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(password, salt), GCMParameterSpec(128, iv))
            cipher.updateAAD(FORMAT.toByteArray(Charsets.UTF_8))
            JSONObject(String(cipher.doFinal(Base64.getDecoder().decode(envelope.getString("payload"))), Charsets.UTF_8))
        } catch (_: Exception) {
            throw IllegalArgumentException("备份密码不正确，或文件已损坏")
        }
    }

    private fun key(password: String, salt: ByteArray): SecretKeySpec {
        val chars = password.toCharArray()
        val spec = PBEKeySpec(chars, salt, ITERATIONS, 256)
        return try {
            SecretKeySpec(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded, "AES")
        } finally { spec.clearPassword(); chars.fill('\u0000') }
    }
    private fun base64(bytes: ByteArray) = Base64.getEncoder().encodeToString(bytes)
}
