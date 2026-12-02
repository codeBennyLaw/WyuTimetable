package cn.wyu.timetable

import cn.wyu.timetable.update.ReleaseUpdates as Updates
import cn.wyu.timetable.update.ReleaseUpdates.Check
import cn.wyu.timetable.update.ReleaseUpdates.Source
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DualReleaseUpdatesTest {
    private val digest = "a".repeat(64)

    private fun release(source: Source, hash: String? = null): Updates.Update {
        val asset = JSONObject().put("id", 32).put("name", "WyuTimetable-release-v-4-1-7.apk")
            .put("size", 1048576).put("digest", hash?.let { "sha256:$it" } ?: JSONObject.NULL)
        val metadata = JSONObject().put("id", 16).put("tag_name", "v4.1.7").put("assets", JSONArray().put(asset))
        return (Updates.parseLatest(metadata, source, "4.1.6") as Check.Available).update
    }

    @Test fun exitLocationTakesPrecedenceAndMissingLocationsHaveLocalHints() {
        assertEquals(Source.GITEE, Updates.preferredSource("CN", "US", "America/Los_Angeles"))
        assertEquals(Source.GITHUB, Updates.preferredSource("US", "CN", "Asia/Shanghai"))
        assertEquals(Source.GITEE, Updates.preferredSource(null, "cn", "UTC"))
        assertEquals(Source.GITEE, Updates.preferredSource("XX", null, "Asia/Shanghai"))
        assertEquals(Source.GITHUB, Updates.preferredSource(null, null, "UTC"))
    }

    @Test fun eachPreferredSourceCanFallBackAndOldMirrorDoesNotHideAnUpdate() {
        for (preferred in Source.entries) {
            for (first in listOf(Check.Failed, Check.Current)) {
                val visited = mutableListOf<Source>()
                val backup = preferred.fallback
                val available = Check.Available(release(backup, digest))
                assertEquals(available, Updates.checkSources(preferred) {
                    visited += it
                    if (it == preferred) first else available
                })
                assertEquals(listOf(preferred, backup), visited)
            }
            val available = Check.Available(release(preferred, digest))
            assertEquals(available, Updates.checkSources(preferred) {
                assertEquals(preferred, it)
                available
            })
        }
        assertEquals(Check.Failed, Updates.checkSources(Source.GITEE) { Check.Failed })
        assertEquals(Check.Current, Updates.checkSources(Source.GITEE) {
            if (it == Source.GITEE) Check.Current else Check.Failed
        })
    }

    @Test fun onlyTheTwoRepositoryApiPathsReceiveTheirOwnToken() {
        assertEquals(Source.GITHUB, Updates.credentialSource(
            "https://api.github.com/repos/codeBennyLaw/WyuTimetable/releases/latest"))
        assertEquals(Source.GITEE, Updates.credentialSource(
            "https://gitee.com/api/v5/repos/BennyLaw/WyuTimetable/releases/5/attach_files/8/download"))
        assertNull(Updates.credentialSource("https://api.github.com/repos/example/elsewhere/releases/latest"))
        assertNull(Updates.credentialSource("https://release-assets.githubusercontent.com/asset.apk"))
    }

    @Test fun giteeUsesAttachmentIdentityAndDoesNotRequireAnUnpublishedDigest() {
        val update = release(Source.GITEE)
        assertEquals(16L, update.releaseId)
        assertEquals(32L, update.assetId)
        assertEquals(1048576L, update.size)
        assertEquals("", update.digest)
        val incomplete = JSONObject("""{"id":16,"tag_name":"v4.1.7",
            "assets":[{"name":"WyuTimetable-release-v-4-1-7.apk"}]}""")
        assertEquals(Check.Failed, Updates.parseLatest(incomplete, Source.GITEE, "4.1.6"))
        assertEquals(Check.Failed, Updates.parseLatest(incomplete, Source.GITHUB, "4.1.6"))
        assertEquals(Check.Current, Updates.parseLatest(incomplete, Source.GITEE, "4.1.7"))
    }

    @Test fun fallbackMatchesTheSelectedVersionAndPreservesKnownDigest() {
        val github = release(Source.GITHUB, digest)
        val gitee = release(Source.GITEE)
        assertEquals(digest, Updates.matchingFallback(github, gitee)?.digest)
        assertEquals(digest, Updates.matchingFallback(gitee, github)?.digest)
        assertNull(Updates.matchingFallback(github, gitee.copy(version = "4.1.8")))
        assertNull(Updates.matchingFallback(github, gitee.copy(digest = "b".repeat(64))))
        assertNull(Updates.matchingFallback(github, github))
    }
}
