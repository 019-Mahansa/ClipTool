package io.github.mahansa.cliptool

import android.content.Context
import android.util.Log
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.zip.ZipInputStream

data class YtDlpRelease(
    val version: String,
    val fileName: String,
    val url: String,
    val sha256: String,
)

data class YtDlpUpdateResult(
    val ok: Boolean,
    val message: String,
    val version: String? = null,
)

/**
 * Downloads the latest pure-Python `yt-dlp` wheel from PyPI, verifies its
 * SHA-256 digest and installs it into `filesDir/ytdlp_override/`.  The Python
 * layer prepends this directory to `sys.path` and purges `yt_dlp` modules.
 */
object YtDlpUpdater {

    private const val TAG = "ClipToolYtDlp"
    private const val PYPI_JSON_URL = "https://pypi.org/pypi/yt-dlp/json"
    private const val CONNECT_TIMEOUT_MS = 15000
    private const val READ_TIMEOUT_MS = 60000
    private const val MAX_WHEEL_BYTES = 50L * 1024 * 1024

    fun overrideDir(context: Context): File = File(context.filesDir, "ytdlp_override")

    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }

    /** Pure parser for the PyPI JSON document, exposed for unit tests. */
    fun chooseRelease(pypiJson: JSONObject): YtDlpRelease? {
        val info = pypiJson.optJSONObject("info") ?: return null
        val version = info.optString("version", "").trim()
        val urls = pypiJson.optJSONArray("urls") ?: return null
        var fallback: YtDlpRelease? = null
        for (index in 0 until urls.length()) {
            val entry = urls.optJSONObject(index) ?: continue
            val fileName = entry.optString("filename", "")
            val packagetype = entry.optString("packagetype", "")
            val isWheel = packagetype == "bdist_wheel" ||
                fileName.endsWith(".whl")
            if (!isWheel) continue
            if (!fileName.contains("none-any.whl")) continue
            val url = entry.optString("url", "")
            if (url.isBlank()) continue
            val digests = entry.optJSONObject("digests")
            val sha256 = digests?.optString("sha256", "")?.trim()
                ?.lowercase()
                .orEmpty()
            if (sha256.isBlank()) continue
            val release = YtDlpRelease(
                version = version,
                fileName = fileName,
                url = url,
                sha256 = sha256,
            )
            if (fileName.contains("py3-none-any.whl")) return release
            if (fallback == null) fallback = release
        }
        return fallback
    }

    fun update(context: Context, bridge: PythonBridge, language: String = "id"): YtDlpUpdateResult {
        val appContext = context.applicationContext
        val current = safeVersion(bridge)
        return try {
            val json = fetchText(PYPI_JSON_URL)
            val release = chooseRelease(JSONObject(json))
                ?: return YtDlpUpdateResult(false, localized(language, "Update failed: pure-Python yt-dlp wheel was not found on PyPI", "Gagal update: wheel pure-Python yt-dlp tidak ditemukan di PyPI"))
            if (release.version.isNotBlank() && release.version == current &&
                File(overrideDir(appContext), "yt_dlp").isDirectory
            ) {
                return YtDlpUpdateResult(
                    true,
                    localized(language, "yt-dlp is already up to date ($current)", "yt-dlp sudah versi terbaru ($current)"),
                    current,
                )
            }
            if (release.version.isNotBlank() && release.version == current &&
                !File(overrideDir(appContext), "yt_dlp").isDirectory
            ) {
                // Bundled version already matches PyPI's latest.
                return YtDlpUpdateResult(
                    true,
                    localized(language, "yt-dlp is already up to date ($current)", "yt-dlp sudah versi terbaru ($current)"),
                    current,
                )
            }

            val wheelBytes = fetchBytes(release.url)
            val actual = sha256Hex(wheelBytes)
            if (!actual.equals(release.sha256, ignoreCase = true)) {
                return YtDlpUpdateResult(
                    false,
                    localized(language, "Update failed: SHA-256 checksum mismatch", "Gagal update: checksum SHA-256 tidak cocok"),
                    current,
                )
            }

            installWheel(appContext, wheelBytes)
            val activated = try {
                bridge.activateYtDlpOverride(overrideDir(appContext).absolutePath)
            } catch (t: Throwable) {
                return YtDlpUpdateResult(
                    false,
                    localized(language, "Could not activate yt-dlp: ${t.message}", "Gagal mengaktifkan yt-dlp: ${t.message}"),
                    current,
                )
            }
            val newVersion = try {
                JSONObject(activated).optString("version", release.version)
            } catch (e: Exception) {
                release.version
            }.ifBlank { release.version }
            YtDlpUpdateResult(
                true,
                localized(language, "yt-dlp updated to $newVersion (SHA-256 verified)", "yt-dlp berhasil diperbarui ke $newVersion (SHA-256 terverifikasi)"),
                newVersion,
            )
        } catch (t: Throwable) {
            Log.e(TAG, "yt-dlp update failed", t)
            YtDlpUpdateResult(
                false,
                localized(language, "Could not update yt-dlp: ${t.message ?: t.javaClass.simpleName}", "Gagal update yt-dlp: ${t.message ?: t.javaClass.simpleName}"),
                current,
            )
        }
    }

    fun reset(context: Context, bridge: PythonBridge, language: String = "id"): YtDlpUpdateResult {
        val appContext = context.applicationContext
        return try {
            val dir = overrideDir(appContext)
            if (dir.exists()) {
                dir.deleteRecursively()
            }
            val activated = bridge.activateYtDlpOverride(dir.absolutePath)
            val version = try {
                JSONObject(activated).optString("version", "unknown")
            } catch (e: Exception) {
                safeVersion(bridge)
            }
            YtDlpUpdateResult(
                true,
                localized(language, "yt-dlp reset to the APK-bundled version ($version)", "yt-dlp direset ke versi bawaan APK ($version)"),
                version,
            )
        } catch (t: Throwable) {
            Log.e(TAG, "yt-dlp reset failed", t)
            YtDlpUpdateResult(
                false,
                localized(language, "Could not reset yt-dlp: ${t.message ?: t.javaClass.simpleName}", "Gagal reset yt-dlp: ${t.message ?: t.javaClass.simpleName}"),
            )
        }
    }

    private fun localized(language: String, english: String, indonesian: String): String =
        if (language == "en") english else indonesian

    private fun safeVersion(bridge: PythonBridge): String {
        return try {
            bridge.ytdlpVersion()
        } catch (t: Throwable) {
            ""
        }
    }

    private fun installWheel(context: Context, wheelBytes: ByteArray) {
        val override = overrideDir(context)
        val temp = File(context.filesDir, "ytdlp_override_tmp")
        if (temp.exists()) temp.deleteRecursively()
        if (!temp.mkdirs()) {
            throw IllegalStateException("tidak dapat membuat folder sementara yt-dlp")
        }
        val tempRoot = temp.canonicalFile
        ZipInputStream(wheelBytes.inputStream()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val name = entry.name.replace('\\', '/')
                if (!name.startsWith("yt_dlp/") || name.endsWith("/")) continue
                val target = File(temp, name)
                val canonical = target.canonicalFile
                if (!canonical.path.startsWith(tempRoot.path + File.separator)) {
                    throw IllegalStateException("arsip yt-dlp tidak aman")
                }
                canonical.parentFile?.mkdirs()
                canonical.outputStream().use { out -> zip.copyTo(out) }
            }
        }
        if (!File(temp, "yt_dlp/__init__.py").isFile) {
            temp.deleteRecursively()
            throw IllegalStateException("wheel yt-dlp tidak berisi package yt_dlp")
        }
        if (override.exists() && !override.deleteRecursively()) {
            temp.deleteRecursively()
            throw IllegalStateException("tidak dapat mengganti folder override yt-dlp")
        }
        if (!temp.renameTo(override)) {
            temp.copyRecursively(override, overwrite = true)
            temp.deleteRecursively()
        }
    }

    private fun openConnection(url: String): HttpURLConnection {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = CONNECT_TIMEOUT_MS
        connection.readTimeout = READ_TIMEOUT_MS
        connection.instanceFollowRedirects = true
        connection.setRequestProperty("User-Agent", "ClipTool-Android")
        return connection
    }

    private fun fetchText(url: String): String {
        val connection = openConnection(url)
        return try {
            val code = connection.responseCode
            if (code !in 200..299) throw IllegalStateException("HTTP $code dari PyPI")
            connection.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
        } finally {
            connection.disconnect()
        }
    }

    private fun fetchBytes(url: String): ByteArray {
        val connection = openConnection(url)
        return try {
            val code = connection.responseCode
            if (code !in 200..299) throw IllegalStateException("HTTP $code saat mengunduh yt-dlp")
            val contentLength = connection.contentLengthLong
            if (contentLength > MAX_WHEEL_BYTES) {
                throw IllegalStateException("ukuran wheel yt-dlp terlalu besar")
            }
            connection.inputStream.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(64 * 1024)
                var total = 0L
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    total += read
                    if (total > MAX_WHEEL_BYTES) {
                        throw IllegalStateException("ukuran wheel yt-dlp terlalu besar")
                    }
                    out.write(buffer, 0, read)
                }
                out.toByteArray()
            }
        } finally {
            connection.disconnect()
        }
    }
}
