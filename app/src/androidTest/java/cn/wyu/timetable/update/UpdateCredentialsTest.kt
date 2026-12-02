package cn.wyu.timetable.update

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.wyu.timetable.auth.PasswordVault
import cn.wyu.timetable.update.ReleaseUpdates.Source
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.security.KeyStore
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class UpdateCredentialsTest {
    @Test fun storesSeparateEncryptedKeysAndBlankInputRetainsTheOtherSource() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "fixture-update-${UUID.randomUUID()}"
        val github = "fixture-github-key-500"
        val gitee = "fixture-gitee-key-500"
        try {
            val credentials = UpdateCredentials(context, name, PasswordVault(name))
            assertTrue(credentials.save(mapOf(Source.GITHUB to github, Source.GITEE to gitee)))
            val reloaded = UpdateCredentials(context, name, PasswordVault(name))
            assertEquals(github, reloaded.read(Source.GITHUB))
            assertEquals(gitee, reloaded.read(Source.GITEE))
            assertFalse(reloaded.save(mapOf(Source.GITHUB to "invalid\r\nHeader")))
            assertTrue(reloaded.save(mapOf(Source.GITHUB to "", Source.GITEE to "fixture-replacement")))
            assertEquals(github, reloaded.read(Source.GITHUB))
            assertEquals("fixture-replacement", reloaded.read(Source.GITEE))
            val entries = context.getSharedPreferences(name, Context.MODE_PRIVATE).all
            assertEquals(setOf("GITHUB.cipher", "GITHUB.iv", "GITEE.cipher", "GITEE.iv"), entries.keys)
            assertFalse(entries.values.any { it == github || it == gitee || it == "fixture-replacement" })
        } finally {
            context.deleteSharedPreferences(name)
            KeyStore.getInstance("AndroidKeyStore").apply { load(null); deleteEntry(name) }
        }
    }

    @Test fun onlyTheTwoRepositoryApiPathsReceiveTheirOwnKey() {
        assertEquals(Source.GITHUB, ReleaseUpdates.credentialSource(
            "https://api.github.com/repos/codeBennyLaw/WyuTimetable/releases/latest"))
        assertEquals(Source.GITEE, ReleaseUpdates.credentialSource(
            "https://gitee.com/api/v5/repos/BennyLaw/WyuTimetable/releases/5/attach_files/8/download"))
        assertNull(ReleaseUpdates.credentialSource("https://api.github.com/repos/example/elsewhere/releases/latest"))
        assertNull(ReleaseUpdates.credentialSource("https://release-assets.githubusercontent.com/asset.apk"))
    }
}
