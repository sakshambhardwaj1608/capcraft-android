package io.github.artcraftandroid.capcraft.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdaterLogicTest {
    @Test
    fun semverOrderingHandlesBetaReleaseAndNumericSuffix() {
        val v091 = AppSemVer.parse("v0.9.1-beta")!!
        val v0100 = AppSemVer.parse("0.10.0-beta")!!
        val v0100b2 = AppSemVer.parse("v0.10.0-beta.2")!!
        val v0100Stable = AppSemVer.parse("v0.10.0")!!

        assertTrue(v0100 > v091)
        assertTrue(v0100b2 > v0100)
        assertTrue(v0100Stable > v0100b2)
        assertNull(AppSemVer.parse("not-a-version"))
    }

    @Test
    fun findNewerReleasePicksHighestPrereleaseWithArm64ReleaseApk() {
        val sampleJson = """
            [
              {
                "tag_name": "v0.9.1-beta",
                "name": "Older",
                "prerelease": true,
                "draft": false,
                "assets": [
                  {"name": "capcraft-pro-0.9.1-beta-arm64-v8a-release.apk", "size": 1000, "browser_download_url": "https://github.com/a/b/old.apk"}
                ]
              },
              {
                "tag_name": "v0.11.0-beta",
                "name": "Draft Release",
                "prerelease": true,
                "draft": true,
                "assets": [
                  {"name": "capcraft-pro-0.11.0-beta-arm64-v8a-release.apk", "size": 1000, "browser_download_url": "https://github.com/a/b/draft.apk"}
                ]
              },
              {
                "tag_name": "v0.10.0-beta",
                "name": "CapCraft Pro v0.10.0-beta",
                "body": "Phase G + In-App Updater",
                "html_url": "https://github.com/sakshambhardwaj1608/capcraft-android/releases/tag/v0.10.0-beta",
                "prerelease": true,
                "draft": false,
                "assets": [
                  {"name": "capcraft-pro-0.10.0-beta-arm64-v8a-debug.apk", "size": 144, "browser_download_url": "https://github.com/a/b/debug.apk"},
                  {"name": "capcraft-pro-0.10.0-beta-arm64-v8a-release.apk", "size": 116000000, "browser_download_url": "https://github.com/a/b/release.apk"},
                  {"name": "SHA256SUMS.txt", "size": 200, "browser_download_url": "https://github.com/a/b/SHA256SUMS.txt"}
                ]
              }
            ]
        """.trimIndent()
        val found = AppUpdaterLogic.findNewerRelease(sampleJson, "0.9.1-beta")
        assertNotNull(found)
        assertEquals("v0.10.0-beta", found!!.tagName)
        assertEquals("capcraft-pro-0.10.0-beta-arm64-v8a-release.apk", found.apkName)
        assertEquals("https://github.com/a/b/SHA256SUMS.txt", found.checksumsUrl)

        assertNull(AppUpdaterLogic.findNewerRelease(sampleJson, "0.10.0-beta"))
    }

    @Test
    fun parseExpectedSha256MatchesExactFilename() {
        val goodHash = "a".repeat(64)
        val txt = """
            $goodHash  capcraft-pro-0.10.0-beta-arm64-v8a-release.apk
            ${"b".repeat(64)}  capcraft-pro-0.10.0-beta-arm64-v8a-debug.apk
        """.trimIndent()
        assertEquals(goodHash, AppUpdaterLogic.parseExpectedSha256(txt, "capcraft-pro-0.10.0-beta-arm64-v8a-release.apk"))
        assertNull(AppUpdaterLogic.parseExpectedSha256(txt, "missing.apk"))
    }
}
