package io.github.mahansa.cliptool

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdateManagerTest {

    @Test
    fun comparesSemanticVersions() {
        assertTrue(AppUpdateManager.compareVersions("1.3.5", "1.3.4") > 0)
        assertTrue(AppUpdateManager.compareVersions("v1.10.0", "1.9.9") > 0)
        assertEquals(0, AppUpdateManager.compareVersions("v1.3.4", "1.3.4"))
        assertTrue(AppUpdateManager.compareVersions("1.3.4", "1.3.4-beta") > 0)
        assertTrue(AppUpdateManager.compareVersions("1.3.4-beta", "1.3.4") < 0)
        assertTrue(AppUpdateManager.compareVersions("1.3.4", "not-a-version") > 0)
    }

    private fun releaseJson(): JSONObject = JSONObject(
        """
        {
          "tag_name": "v1.3.5",
          "html_url": "https://github.com/019-Mahansa/ClipTool/releases/tag/v1.3.5",
          "draft": false,
          "prerelease": false,
          "assets": [
            {"name": "ClipTool-android-arm64-v8a.apk", "browser_download_url": "https://example.com/arm64.apk"},
            {"name": "ClipTool-android-armeabi-v7a.apk", "browser_download_url": "https://example.com/armv7.apk"},
            {"name": "SHA256SUMS", "browser_download_url": "https://example.com/SHA256SUMS"}
          ]
        }
        """.trimIndent(),
    )

    @Test
    fun picksMatchingAbiAndChecksums() {
        val arm64 = AppUpdateManager.latestUpdateFromJson(
            releaseJson(), "1.3.4", listOf("arm64-v8a", "armeabi-v7a"),
        )
        assertNotNull(arm64)
        assertEquals("1.3.5", arm64!!.version)
        assertEquals("ClipTool-android-arm64-v8a.apk", arm64.apkName)
        assertEquals("https://example.com/arm64.apk", arm64.apkUrl)
        assertEquals("https://example.com/SHA256SUMS", arm64.checksumsUrl)

        val armv7 = AppUpdateManager.latestUpdateFromJson(
            releaseJson(), "1.3.4", listOf("armeabi-v7a"),
        )
        assertEquals("ClipTool-android-armeabi-v7a.apk", armv7!!.apkName)
        assertTrue(armv7.apkUrl!!.endsWith("armv7.apk"))

        val other = AppUpdateManager.latestUpdateFromJson(
            releaseJson(), "1.3.4", listOf("x86_64"),
        )
        assertNotNull(other)
        assertNull(other!!.apkUrl)
        assertEquals("https://github.com/019-Mahansa/ClipTool/releases/tag/v1.3.5", other.releaseUrl)
    }

    @Test
    fun ignoresSameOrOlderDraftAndPrerelease() {
        assertNull(AppUpdateManager.latestUpdateFromJson(releaseJson(), "1.3.5", listOf("arm64-v8a")))
        assertNull(AppUpdateManager.latestUpdateFromJson(releaseJson(), "1.3.6", listOf("arm64-v8a")))
        val draft = releaseJson().put("draft", true)
        assertNull(AppUpdateManager.latestUpdateFromJson(draft, "1.3.4", listOf("arm64-v8a")))
        val prerelease = releaseJson().put("draft", false).put("prerelease", true)
        assertNull(AppUpdateManager.latestUpdateFromJson(prerelease, "1.3.4", listOf("arm64-v8a")))
    }

    @Test
    fun parsesMatchingChecksumLine() {
        val hash = "a".repeat(64)
        val text = "b".repeat(64) + "  ClipTool-android-armeabi-v7a.apk\n" +
            "$hash  ClipTool-android-arm64-v8a.apk\n"
        assertEquals(hash, AppUpdateManager.parseSha256ForFile(text, "ClipTool-android-arm64-v8a.apk"))
        assertNull(AppUpdateManager.parseSha256ForFile(text, "missing.apk"))
        assertNull(AppUpdateManager.parseSha256ForFile("not a checksum", "ClipTool-android-arm64-v8a.apk"))
    }
}
