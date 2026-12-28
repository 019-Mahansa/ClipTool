package io.github.mahansa.cliptool

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class MediaStoreHelperTest {

    @Test
    fun folderDocumentUriUsesExternalStorageProviderAndEncodesPath() {
        assertEquals(
            "content://com.android.externalstorage.documents/document/primary%3AMovies%2FClipTool",
            MediaStoreHelper.folderDocumentUriString("Movies/ClipTool"),
        )
        assertEquals(
            "content://com.android.externalstorage.documents/document/primary%3AMovies%2FClipTool",
            MediaStoreHelper.folderDocumentUriString("Movies/ClipTool/clip_123.mp4"),
        )
    }

    @Test
    fun folderPathForStripsClipFilenameAndFallsBackToDefault() {
        assertEquals("Movies/ClipTool", MediaStoreHelper.folderPathFor("Movies/ClipTool"))
        assertEquals("Movies/ClipTool", MediaStoreHelper.folderPathFor("Movies/ClipTool/a.mp4"))
        assertEquals("Movies/ClipTool", MediaStoreHelper.folderPathFor(""))
        assertEquals("Movies/ClipTool", MediaStoreHelper.folderPathFor(null))
        assertEquals("Movies/ClipTool", MediaStoreHelper.folderPathFor("a.mp4"))
    }

    @Test
    fun displayPathAndSanitizeNameAreSafe() {
        assertEquals("Movies/ClipTool", MediaStoreHelper.CLIPS_RELATIVE_PATH)
        assertEquals("Movies/ClipTool/clip.mp4", MediaStoreHelper.displayPathFor("clip.mp4"))
        assertEquals("Movies/ClipTool/clip.mp4", MediaStoreHelper.displayPathFor("clip"))
        assertEquals("evil.mp4", MediaStoreHelper.sanitizeClipFileName("../evil.mp4"))
        assertEquals("a_b.mp4", MediaStoreHelper.sanitizeClipFileName("a:b.mp4"))
        assertTrue(MediaStoreHelper.sanitizeClipFileName("").endsWith(".mp4"))
        assertFalse(MediaStoreHelper.sanitizeClipFileName("name.mp4").contains("/"))
    }

    @Test
    fun jsonTransformsKeepOkErrorUriAndDisplayPath() {
        val error = JSONObject(MediaStoreHelper.buildErrorJson("gagal"))
        assertFalse(error.getBoolean("ok"))
        assertEquals("gagal", error.getString("error"))

        val success = JSONObject(MediaStoreHelper.buildSuccessJson("content://x", "Movies/ClipTool/a.mp4"))
        assertTrue(success.getBoolean("ok"))
        assertEquals("content://x", success.getString("content_uri"))
        assertEquals("Movies/ClipTool/a.mp4", success.getString("display_path"))

        val registry = JSONObject(MediaStoreHelper.buildRegistryResult("content://y", "Movies/ClipTool/b.mp4"))
        assertEquals("content://y", registry.getString("content_uri"))
        assertFalse(registry.has("ok"))
    }

    @Test
    fun legacyClipFilePointsToMoviesClipToolFolder() {
        val file = MediaStoreHelper.legacyClipFile(File("/storage/emulated/0/Movies"), "clip.mp4")
        assertEquals(File("/storage/emulated/0/Movies/ClipTool/clip.mp4"), file)
    }
}
