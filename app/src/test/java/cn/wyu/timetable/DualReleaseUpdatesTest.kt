package cn.wyu.timetable

import cn.wyu.timetable.update.ReleaseUpdates as Updates
import cn.wyu.timetable.update.ReleaseUpdates.Check
import cn.wyu.timetable.update.ReleaseUpdates.CheckFailure
import cn.wyu.timetable.update.ReleaseUpdates.Source
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLHandshakeException

class DualReleaseUpdatesTest {
    @Test fun android8WithCurrentKeySelectsItsOwnCompatibleAsset() {
        for (source in Source.entries) {
            val metadata = JSONObject("""{"id":16,"tag_name":"v5.3.9","assets":[
                {"id":32,"name":"WyuTimetable-release-v-5-3-9.apk","size":1000,"digest":"sha256:${"a".repeat(64)}"},
                {"id":33,"name":"WyuTimetable-release-android8-v-5-3-9.apk","size":1000,"digest":"sha256:${"b".repeat(64)}"}]}""")
            assertEquals(32L, (Updates.parseLatest(metadata, source, "5.3.8") as Check.Available).update.assetId)
            assertEquals(33L, (Updates.parseLatest(metadata, source, "5.3.8", android8CurrentKey = true) as Check.Available).update.assetId)
            metadata.getJSONArray("assets").remove(1)
            assertEquals(Check.Failed(CheckFailure.MISSING_ASSET, "5.3.9"),
                Updates.parseLatest(metadata, source, "5.3.8", android8CurrentKey = true))
        }
    }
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
        val timeout = Check.Failed(CheckFailure.TIMEOUT)
        for (preferred in Source.entries) {
            for (first in listOf(timeout, Check.Failed(CheckFailure.RATE_LIMIT),
                Check.Failed(CheckFailure.ACCESS), Check.Current)) {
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
        val unavailable = Check.Failed(CheckFailure.UNAVAILABLE)
        assertEquals(timeout, Updates.checkSources(Source.GITEE) {
            if (it == Source.GITEE) timeout else unavailable
        })
        assertEquals(Check.Current, Updates.checkSources(Source.GITEE) {
            if (it == Source.GITEE) Check.Current else timeout
        })
        assertEquals(Check.Current, Updates.checkSources(Source.GITEE) {
            if (it == Source.GITEE) timeout else Check.Current
        })
    }

    @Test fun checkFailuresDistinguishTransportAccessAndRateLimits() {
        assertEquals(CheckFailure.TIMEOUT, Updates.checkFailure(SocketTimeoutException()))
        assertEquals(CheckFailure.CONNECTION, Updates.checkFailure(UnknownHostException()))
        assertEquals(CheckFailure.SECURE_CONNECTION, Updates.checkFailure(SSLHandshakeException("fixture")))
        assertEquals(CheckFailure.INVALID_METADATA, Updates.checkFailure(org.json.JSONException("fixture")))
        assertEquals(CheckFailure.ACCESS, Updates.httpFailure(401, null, null))
        assertEquals(CheckFailure.ACCESS, Updates.httpFailure(403, "12", null))
        assertEquals(CheckFailure.RATE_LIMIT, Updates.httpFailure(403, "0", null))
        assertEquals(CheckFailure.RATE_LIMIT, Updates.httpFailure(403, null, "20"))
        assertEquals(CheckFailure.RATE_LIMIT, Updates.httpFailure(429, null, null))
        assertEquals(CheckFailure.UNAVAILABLE, Updates.httpFailure(404, null, null))
        assertEquals(CheckFailure.SERVER, Updates.httpFailure(503, null, null))
        assertEquals(CheckFailure.TIMEOUT, Updates.httpFailure(504, null, null))
        assertTrue(CheckFailure.entries.all { it.label.length <= 6 })
        assertEquals(Updates.DownloadFailure.TIMEOUT, Updates.downloadFailure(SocketTimeoutException()))
        assertEquals(Updates.DownloadFailure.INTERRUPTED, Updates.downloadFailure(InterruptedException()))
        assertEquals(Updates.DownloadFailure.CONNECTION, Updates.downloadFailure(UnknownHostException()))
    }

    @Test fun giteeUsesAttachmentIdentityAndDoesNotRequireAnUnpublishedDigest() {
        val update = release(Source.GITEE)
        assertEquals(16L, update.releaseId)
        assertEquals(32L, update.assetId)
        assertEquals(1048576L, update.size)
        assertEquals("", update.digest)
        val incomplete = JSONObject("""{"id":16,"tag_name":"v4.1.7",
            "assets":[{"name":"WyuTimetable-release-v-4-1-7.apk"}]}""")
        val invalid = Check.Failed(CheckFailure.INVALID_METADATA, "4.1.7")
        assertEquals(invalid, Updates.parseLatest(incomplete, Source.GITEE, "4.1.6"))
        assertEquals(invalid, Updates.parseLatest(incomplete, Source.GITHUB, "4.1.6"))
        assertEquals(Check.Current, Updates.parseLatest(incomplete, Source.GITEE, "4.1.7"))
    }

    @Test fun validNewReleaseWithNoMatchingApkHasItsOwnWarning() {
        val metadata = JSONObject("""{"id":16,"tag_name":"v4.1.7","assets":[]}""")
        val missing = Check.Failed(CheckFailure.MISSING_ASSET, "4.1.7")
        assertEquals(missing, Updates.parseLatest(metadata, Source.GITHUB, "4.1.6"))
        assertEquals(Check.Current, Updates.parseLatest(metadata, Source.GITEE, "4.1.7"))
        for (withoutApk in Source.entries) {
            assertEquals(missing, Updates.checkSources(Source.GITEE) {
                if (it == withoutApk) missing else Check.Current
            })
        }
    }

    @Test fun aNewerReleaseWithAnAttachmentErrorIsNotReportedAsCurrent() {
        val metadata = JSONObject("""{"id":16,"tag_name":"v4.1.7"}""")
        val timedOut = Updates.parseLatest(metadata, Source.GITEE, "4.1.6") {
            assertEquals(16L, it)
            throw SocketTimeoutException()
        }
        assertEquals(Check.Failed(CheckFailure.TIMEOUT, "4.1.7"), timedOut)
        val available = Check.Available(release(Source.GITHUB, digest))
        for (preferred in Source.entries) {
            assertEquals(timedOut, Updates.checkSources(preferred) {
                if (it == Source.GITEE) timedOut else Check.Current
            })
            assertEquals(available, Updates.checkSources(preferred) {
                if (it == Source.GITEE) timedOut else available
            })
        }
        val invalid = Updates.parseLatest(metadata, Source.GITHUB, "4.1.5")
        assertEquals(Check.Failed(CheckFailure.INVALID_METADATA, "4.1.7"), invalid)
        assertEquals(invalid, Updates.checkSources(Source.GITEE) {
            if (it == Source.GITEE) Check.Failed(CheckFailure.MISSING_ASSET, "4.1.6") else invalid
        })
    }

    @Test fun invalidVersionsAndNonPublicReleasesDoNotRequestAttachments() {
        val cases = listOf(
            """{"id":16,"tag_name":"v2147483648.1.0"}""",
            """{"id":16,"tag_name":"v4.1.8","draft":true}""",
            """{"id":16,"tag_name":"v4.1.8","prerelease":true}"""
        )
        for (body in cases) {
            assertEquals(Check.Failed(CheckFailure.INVALID_METADATA),
                Updates.parseLatest(JSONObject(body), Source.GITEE, "4.1.7") { throw AssertionError("不应查询附件") })
        }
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
