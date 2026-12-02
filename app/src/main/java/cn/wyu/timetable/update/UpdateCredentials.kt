package cn.wyu.timetable.update

import android.content.Context
import android.util.Base64
import cn.wyu.timetable.auth.PasswordVault

/** 只保存 Android Keystore 加密后的设备本地发行凭据。 */
internal class UpdateCredentials(context: Context, storeName: String = "update_credentials",
    private val vault: PasswordVault = PasswordVault("wyu_update_credentials")) {
    private val prefs = context.getSharedPreferences(storeName, Context.MODE_PRIVATE)

    fun isConfigured(source: ReleaseUpdates.Source): Boolean = prefs.contains("${source.name}.cipher")

    fun read(source: ReleaseUpdates.Source): String? = runCatching {
        val cipher = prefs.getString("${source.name}.cipher", null) ?: return null
        val iv = prefs.getString("${source.name}.iv", null) ?: return null
        vault.decrypt(PasswordVault.Sealed(Base64.decode(cipher, Base64.NO_WRAP), Base64.decode(iv, Base64.NO_WRAP)))
    }.getOrNull()

    fun save(values: Map<ReleaseUpdates.Source, String>): Boolean {
        val edits = values.mapNotNull { (source, raw) -> raw.trim().takeIf(String::isNotEmpty)?.let { source to it } }
        if (edits.isEmpty() || edits.any { (_, value) -> value.length > 512 || value.any { it.isWhitespace() || it.isISOControl() } }) return false
        val editor = prefs.edit()
        for ((source, value) in edits) {
            val sealed = vault.encrypt(value) ?: return false
            editor.putString("${source.name}.cipher", Base64.encodeToString(sealed.cipher, Base64.NO_WRAP))
            editor.putString("${source.name}.iv", Base64.encodeToString(sealed.iv, Base64.NO_WRAP))
        }
        return editor.commit()
    }
}
