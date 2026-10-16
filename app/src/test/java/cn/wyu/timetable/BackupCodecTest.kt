package cn.wyu.timetable

import cn.wyu.timetable.backup.BackupCodec
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.util.Base64

class BackupCodecTest {
    private fun payload(account: Boolean) = JSONObject().put("databaseVersion", 8).put("createdAt", "2026-10-16T12:00:00Z")
        .put("sections", JSONObject().apply {
            if (account) put("account", JSONObject().put("username", "fixture-user").put("password", "fixture-password"))
            else put("settings", JSONObject().put("tables", JSONObject()).put("preferences", JSONObject().put("appFontPercent", "125")))
        })

    @Test fun credentialsArePortableButNeverWrittenAsPlainText() {
        val original = payload(true)
        val bytes = BackupCodec.encode(original, "backup-passphrase")
        assertFalse(String(bytes).contains("fixture-user"))
        assertFalse(String(bytes).contains("fixture-password"))
        val decoded = BackupCodec.decode(BackupCodec.envelope(bytes), "backup-passphrase")
        assertEquals(original.toString(), decoded.toString())
        assertFalse(bytes.contentEquals(BackupCodec.encode(original, "backup-passphrase")))
    }

    @Test fun wrongPasswordAndModifiedCiphertextAreRejected() {
        val envelope = BackupCodec.envelope(BackupCodec.encode(payload(true), "backup-passphrase"))
        assertThrows(IllegalArgumentException::class.java) { BackupCodec.decode(envelope, "wrong-password") }
        val bytes = Base64.getDecoder().decode(envelope.getString("payload"))
        bytes[0] = (bytes[0].toInt() xor 1).toByte()
        envelope.put("payload", Base64.getEncoder().encodeToString(bytes))
        assertThrows(IllegalArgumentException::class.java) { BackupCodec.decode(envelope, "backup-passphrase") }
    }

    @Test fun settingsOnlyFileCanBeReadWithoutAPassword() {
        val original = payload(false)
        val envelope = BackupCodec.envelope(BackupCodec.encode(original))
        assertFalse(envelope.getBoolean("encrypted"))
        assertEquals(original.toString(), BackupCodec.decode(envelope).toString())
    }

    @Test fun accountCannotBeExportedOrImportedInAnUnencryptedFile() {
        assertThrows(IllegalArgumentException::class.java) { BackupCodec.encode(payload(true)) }
        val envelope = BackupCodec.envelope(BackupCodec.encode(payload(false)))
        envelope.put("payload", payload(true))
        assertThrows(IllegalArgumentException::class.java) { BackupCodec.decode(envelope) }
    }

    @Test fun unrelatedFutureAndOversizedFilesAreRejected() {
        val envelope = BackupCodec.envelope(BackupCodec.encode(payload(false)))
        envelope.put("version", 999)
        assertThrows(IllegalArgumentException::class.java) { BackupCodec.envelope(envelope.toString().toByteArray()) }
        assertThrows(IllegalArgumentException::class.java) { BackupCodec.envelope("{}".toByteArray()) }
        assertThrows(IllegalArgumentException::class.java) { BackupCodec.envelope(ByteArray(BackupCodec.MAX_BYTES + 1)) }
    }
}
