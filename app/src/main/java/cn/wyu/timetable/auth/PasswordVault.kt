package cn.wyu.timetable.auth

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.spec.GCMParameterSpec

/** 使用 Android Keystore 加密保存密码。 */
class PasswordVault(private val alias: String = ALIAS) {
    companion object {
        private const val ALIAS = "wyu_pw_key"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    }

    data class Sealed(val cipher: ByteArray, val iv: ByteArray)

    fun encrypt(plain: String): Sealed? = runCatching {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        Sealed(cipher.doFinal(plain.toByteArray(Charsets.UTF_8)), cipher.iv)
    }.getOrNull()

    fun decrypt(sealed: Sealed): String? = runCatching {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, sealed.iv))
        String(cipher.doFinal(sealed.cipher), Charsets.UTF_8)
    }.getOrNull()

    private fun key(): java.security.Key {
        val store = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        if (!store.containsAlias(alias)) {
            val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
            generator.init(
                KeyGenParameterSpec.Builder(
                    alias,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build()
            )
            generator.generateKey()
        }
        return store.getKey(alias, null)
    }
}
