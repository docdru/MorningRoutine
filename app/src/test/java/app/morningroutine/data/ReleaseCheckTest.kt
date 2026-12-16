package app.morningroutine.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReleaseCheckTest {
    private fun release(
        tag: String = "v1.2.0",
        prerelease: Boolean = false,
        draft: Boolean = false,
        asset: String = "MorningRoutine-1.2.0-57.apk",
        url: String = "https://github.com/docdru/MorningRoutine/releases/download/v1.2.0/$asset",
        digest: String = "\"sha256:" + "ab".repeat(32) + "\"",
    ) = """
        {"tag_name":"$tag","prerelease":$prerelease,"draft":$draft,"body":"Notes",
         "assets":[
           {"name":"checksums.txt","browser_download_url":"https://github.com/x/checksums.txt","size":10},
           {"name":"$asset","browser_download_url":"$url","size":1234,"digest":$digest}
         ]}
    """.trimIndent()

    @Test fun readsTaggedRelease() {
        val r = ReleaseCheck.parseLatest(release())!!
        assertEquals("v1.2.0", r.tag)
        assertEquals("1.2.0", r.versionName)
        assertEquals(57L, r.versionCode)
        assertEquals(1234L, r.apkSize)
        assertEquals("ab".repeat(32), r.sha256)
        assertEquals("Notes", r.notes)
    }

    @Test fun missingDigestIsAllowed() {
        assertNull(ReleaseCheck.parseLatest(release(digest = "null"))!!.sha256)
    }

    @Test fun ignoresRollingLatestPrereleaseAndDrafts() {
        assertNull(ReleaseCheck.parseLatest(release(tag = "latest", asset = "MorningRoutine-31.apk")))
        assertNull(ReleaseCheck.parseLatest(release(prerelease = true)))
        assertNull(ReleaseCheck.parseLatest(release(draft = true)))
    }

    @Test fun onlyPlainVersionTags() {
        assertNull(ReleaseCheck.parseLatest(release(tag = "v1.2")))
        assertNull(ReleaseCheck.parseLatest(release(tag = "1.2.0")))
        assertNull(ReleaseCheck.parseLatest(release(tag = "v1.2.0-beta")))
    }

    @Test fun needsApkWithVersionCodeFromGithub() {
        assertNull(ReleaseCheck.parseLatest(release(asset = "MorningRoutine.apk")))
        assertNull(ReleaseCheck.parseLatest(release(url = "https://evil.example/MorningRoutine-1.2.0-57.apk")))
        assertNull(ReleaseCheck.parseLatest("not json"))
    }

    @Test fun newerByVersionCode() {
        val r = ReleaseCheck.parseLatest(release())!!
        assertTrue(ReleaseCheck.isNewer(r, 31))
        assertFalse(ReleaseCheck.isNewer(r, 57))
        assertFalse(ReleaseCheck.isNewer(r, 60)) // a newer build from main is already installed
    }
}
