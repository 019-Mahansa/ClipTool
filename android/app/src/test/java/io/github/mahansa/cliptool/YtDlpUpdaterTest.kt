package io.github.mahansa.cliptool

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class YtDlpUpdaterTest {

    @Test
    fun chooseReleasePicksPurePythonWheelWithSha256() {
        val json = JSONObject(
            """
            {
              "info": {"version": "2026.12.12"},
              "urls": [
                {
                  "filename": "yt_dlp-2026.12.12.tar.gz",
                  "packagetype": "sdist",
                  "url": "https://example.com/yt_dlp.tar.gz",
                  "digests": {"sha256": "aaaa"}
                },
                {
                  "filename": "yt_dlp-2026.12.12-py3-none-any.whl",
                  "packagetype": "bdist_wheel",
                  "url": "https://example.com/yt_dlp.whl",
                  "digests": {"sha256": "ABC123"}
                }
              ]
            }
            """.trimIndent()
        )
        val release = YtDlpUpdater.chooseRelease(json)
        assertNotNull(release)
        assertEquals("2026.12.12", release!!.version)
        assertEquals("yt_dlp-2026.12.12-py3-none-any.whl", release.fileName)
        assertEquals("https://example.com/yt_dlp.whl", release.url)
        assertEquals("abc123", release.sha256)
        assertNull(YtDlpUpdater.chooseRelease(JSONObject("{}")))
    }

    @Test
    fun sha256HexMatchesKnownDigest() {
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            YtDlpUpdater.sha256Hex("abc".toByteArray(Charsets.UTF_8)),
        )
    }
}
