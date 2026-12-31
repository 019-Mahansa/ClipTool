package io.github.mahansa.cliptool

import android.Manifest
import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

data class AppUpdateInfo(
    val tag: String,
    val version: String,
    val releaseUrl: String,
    val apkName: String?,
    val apkUrl: String?,
    val checksumsUrl: String?,
) {
    fun toJson(): String = JSONObject()
        .put("tag", tag)
        .put("version", version)
        .put("releaseUrl", releaseUrl)
        .put("apkName", apkName.orEmpty())
        .put("apkUrl", apkUrl.orEmpty())
        .put("checksumsUrl", checksumsUrl.orEmpty())
        .toString()

    companion object {
        fun fromJson(raw: String): AppUpdateInfo? {
            return try {
                val obj = JSONObject(raw)
                val tag = obj.optString("tag", "").trim()
                val version = obj.optString("version", "").trim()
                val releaseUrl = obj.optString("releaseUrl", "").trim()
                if (tag.isBlank() || version.isBlank() || releaseUrl.isBlank()) return null
                AppUpdateInfo(
                    tag = tag,
                    version = version,
                    releaseUrl = releaseUrl,
                    apkName = obj.optString("apkName", "").ifBlank { null },
                    apkUrl = obj.optString("apkUrl", "").ifBlank { null },
                    checksumsUrl = obj.optString("checksumsUrl", "").ifBlank { null },
                )
            } catch (_: Throwable) {
                null
            }
        }
    }
}

/**
 * Checks the public GitHub release feed, shows update notifications/banners
 * and downloads the matching APK with SHA-256 verification before handing it
 * to the Android package installer.
 */
object AppUpdateManager {

    private const val TAG = "ClipToolUpdate"
    private const val LATEST_RELEASE_URL =
        "https://api.github.com/repos/019-Mahansa/ClipTool/releases/latest"
    private const val PREFS = "cliptool_update"
    private const val KEY_LAST_CHECK = "last_check"
    private const val KEY_LAST_NOTIFIED_TAG = "last_notified_tag"
    private const val KEY_DISMISSED_TAG = "dismissed_tag"
    private const val KEY_PENDING_UPDATE = "pending_update"
    private const val CONNECT_TIMEOUT_MS = 15000
    private const val READ_TIMEOUT_MS = 60000
    private const val MAX_JSON_BYTES = 1024 * 1024
    private const val MAX_APK_BYTES = 500L * 1024 * 1024
    private const val AUTO_CHECK_INTERVAL_MS = 30L * 60L * 1000L
    const val CHANNEL_UPDATES = "cliptool_app_updates"
    const val UPDATE_NOTIFICATION_ID = 4301

    private val mainHandler = Handler(Looper.getMainLooper())

    // ---- pure version / release helpers (unit-tested) ----

    private data class ParsedVersion(val parts: List<Int>, val prerelease: String?)

    private fun parseVersionParts(raw: String): ParsedVersion? {
        var text = raw.trim()
        if (text.startsWith("v") || text.startsWith("V")) text = text.substring(1)
        if (text.isBlank()) return null
        val withoutBuild = text.substringBefore('+')
        val dash = withoutBuild.indexOf('-')
        val main = if (dash >= 0) withoutBuild.substring(0, dash) else withoutBuild
        val prerelease = if (dash >= 0) withoutBuild.substring(dash + 1).ifBlank { null } else null
        if (main.isBlank()) return null
        val parts = main.split('.').map { it.toIntOrNull() ?: return null }
        return ParsedVersion(parts, prerelease)
    }

    fun compareVersions(left: String, right: String): Int {
        val a = parseVersionParts(left)
        val b = parseVersionParts(right)
        if (a == null && b == null) return 0
        if (a == null) return -1
        if (b == null) return 1
        val length = maxOf(a.parts.size, b.parts.size)
        for (index in 0 until length) {
            val av = a.parts.getOrElse(index) { 0 }
            val bv = b.parts.getOrElse(index) { 0 }
            if (av != bv) return av.compareTo(bv)
        }
        if (a.prerelease == null && b.prerelease == null) return 0
        if (a.prerelease == null) return 1
        if (b.prerelease == null) return -1
        return a.prerelease.compareTo(b.prerelease)
    }

    fun latestUpdateFromJson(
        releaseJson: JSONObject,
        currentVersion: String,
        supportedAbis: List<String>,
    ): AppUpdateInfo? {
        if (releaseJson.optBoolean("draft", false) ||
            releaseJson.optBoolean("prerelease", false)
        ) return null
        val tag = releaseJson.optString("tag_name", "").trim()
        if (tag.isBlank()) return null
        var version = tag
        if (version.startsWith("v") || version.startsWith("V")) version = version.substring(1)
        if (compareVersions(version, currentVersion) <= 0) return null

        val releaseUrl = releaseJson.optString("html_url", "").trim()
            .ifBlank { "https://github.com/019-Mahansa/ClipTool/releases/tag/$tag" }
        val assets = mutableMapOf<String, String>()
        val array = releaseJson.optJSONArray("assets")
        if (array != null) {
            for (index in 0 until array.length()) {
                val asset = array.optJSONObject(index) ?: continue
                val name = asset.optString("name", "").trim()
                val url = asset.optString("browser_download_url", "").trim()
                if (name.isNotBlank() && url.isNotBlank()) assets[name] = url
            }
        }

        val preferred = when {
            supportedAbis.any { it.contains("arm64", ignoreCase = true) } -> listOf(
                "ClipTool-android-arm64-v8a.apk",
                "ClipTool-android-armeabi-v7a.apk",
            )
            supportedAbis.any {
                it.contains("armeabi", ignoreCase = true) ||
                    it.contains("armv7", ignoreCase = true)
            } -> listOf("ClipTool-android-armeabi-v7a.apk")
            else -> emptyList()
        }
        var apkName: String? = null
        var apkUrl: String? = null
        for (name in preferred) {
            val url = assets[name]
            if (url != null) {
                apkName = name
                apkUrl = url
                break
            }
        }
        return AppUpdateInfo(
            tag = tag,
            version = version,
            releaseUrl = releaseUrl,
            apkName = apkName,
            apkUrl = apkUrl,
            checksumsUrl = assets["SHA256SUMS"],
        )
    }

    fun parseSha256ForFile(checksumsText: String, fileName: String): String? {
        val hashPattern = Regex("^[0-9a-fA-F]{64}$")
        for (rawLine in checksumsText.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            val parts = line.split(Regex("\\s+"))
            if (parts.size < 2) continue
            val hash = parts[0]
            if (!hashPattern.matches(hash)) continue
            val listedName = parts.drop(1).joinToString(" ").trim().removePrefix("*")
            if (listedName == fileName) return hash.lowercase()
        }
        return null
    }

    // ---- network ----

    private fun openConnection(url: String): HttpURLConnection {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = CONNECT_TIMEOUT_MS
        connection.readTimeout = READ_TIMEOUT_MS
        connection.instanceFollowRedirects = true
        connection.setRequestProperty("User-Agent", "ClipTool-Android")
        connection.setRequestProperty("Accept", "application/vnd.github+json")
        return connection
    }

    private fun fetchText(url: String, maxBytes: Int = MAX_JSON_BYTES): String {
        val connection = openConnection(url)
        return try {
            val code = connection.responseCode
            if (code !in 200..299) throw IllegalStateException("HTTP $code")
            connection.inputStream.use { input ->
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                var total = 0
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    total += read
                    if (total > maxBytes) throw IllegalStateException("response too large")
                    out.write(buffer, 0, read)
                }
                out.toString(Charsets.UTF_8.name())
            }
        } finally {
            connection.disconnect()
        }
    }

    fun fetchUpdate(context: Context): AppUpdateInfo? {
        val json = JSONObject(fetchText(LATEST_RELEASE_URL))
        val abis = Build.SUPPORTED_ABIS?.toList().orEmpty()
        return latestUpdateFromJson(json, installedVersion(context), abis)
    }

    fun installedVersion(context: Context): String {
        val packageManager = context.packageManager
        return try {
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                packageManager.getPackageInfo(
                    context.packageName,
                    PackageManager.PackageInfoFlags.of(0),
                )
            } else {
                @Suppress("DEPRECATION")
                packageManager.getPackageInfo(context.packageName, 0)
            }
            info.versionName?.takeIf { it.isNotBlank() } ?: "0.0.0"
        } catch (_: Throwable) {
            "0.0.0"
        }
    }

    // ---- persistent state / throttle ----

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun cachedUpdate(context: Context): AppUpdateInfo? {
        val raw = prefs(context).getString(KEY_PENDING_UPDATE, null) ?: return null
        val info = AppUpdateInfo.fromJson(raw) ?: return null
        return info.takeIf {
            compareVersions(it.version, installedVersion(context)) > 0
        }
    }

    fun savePending(context: Context, info: AppUpdateInfo) {
        prefs(context).edit().putString(KEY_PENDING_UPDATE, info.toJson()).apply()
    }

    fun clearPending(context: Context) {
        prefs(context).edit().remove(KEY_PENDING_UPDATE).apply()
    }

    fun shouldShowBanner(context: Context, info: AppUpdateInfo): Boolean =
        prefs(context).getString(KEY_DISMISSED_TAG, "") != info.tag

    fun markDismissed(context: Context, tag: String) {
        prefs(context).edit().putString(KEY_DISMISSED_TAG, tag).apply()
    }

    fun shouldAutoCheck(context: Context, now: Long = System.currentTimeMillis()): Boolean {
        val last = prefs(context).getLong(KEY_LAST_CHECK, 0L)
        return now - last >= AUTO_CHECK_INTERVAL_MS || last > now
    }

    fun markChecked(context: Context, now: Long = System.currentTimeMillis()) {
        prefs(context).edit().putLong(KEY_LAST_CHECK, now).apply()
    }

    private fun wasNotified(context: Context, tag: String): Boolean =
        prefs(context).getString(KEY_LAST_NOTIFIED_TAG, "") == tag

    fun markNotified(context: Context, tag: String) {
        prefs(context).edit().putString(KEY_LAST_NOTIFIED_TAG, tag).apply()
    }

    // ---- notification ----

    private fun ensureUpdateChannel(context: Context, language: String) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = manager.getNotificationChannel(CHANNEL_UPDATES)
            ?: NotificationChannel(
                CHANNEL_UPDATES,
                UiStrings.text("update_channel_name", language),
                NotificationManager.IMPORTANCE_DEFAULT,
            )
        channel.name = UiStrings.text("update_channel_name", language)
        channel.description = UiStrings.text("update_channel_description", language)
        manager.createNotificationChannel(channel)
    }

    private fun canPostNotifications(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) != PackageManager.PERMISSION_GRANTED
        ) return false
        return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    fun postUpdateNotification(context: Context, info: AppUpdateInfo, language: String): Boolean {
        val appContext = context.applicationContext
        ensureUpdateChannel(appContext, language)
        if (!canPostNotifications(appContext)) return false
        if (wasNotified(appContext, info.tag)) return false
        val openIntent = Intent(appContext, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val contentPending = PendingIntent.getActivity(
            appContext,
            4302,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val title = UiStrings.text("update_notification_title", language)
        val text = String.format(
            java.util.Locale.US,
            UiStrings.text("update_notification_body", language),
            info.version,
        )
        val notification = NotificationCompat.Builder(appContext, CHANNEL_UPDATES)
            .setSmallIcon(R.drawable.ic_stat_cliptool)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(contentPending)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(NotificationCompat.CATEGORY_RECOMMENDATION)
            .build()
        return try {
            NotificationManagerCompat.from(appContext).notify(UPDATE_NOTIFICATION_ID, notification)
            true
        } catch (t: Throwable) {
            Log.w(TAG, "cannot post update notification", t)
            false
        }
    }

    // ---- download + verify + install ----

    private fun localized(language: String, english: String, indonesian: String): String =
        if (language == "en") english else indonesian

    fun openReleasePage(context: Context, info: AppUpdateInfo): Boolean {
        return try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(info.releaseUrl))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            true
        } catch (t: Throwable) {
            Log.w(TAG, "cannot open release page", t)
            false
        }
    }

    private fun downloadApk(
        url: String,
        target: File,
        onProgress: (Int) -> Unit,
    ): String {
        val connection = openConnection(url)
        return try {
            val code = connection.responseCode
            if (code !in 200..299) throw IllegalStateException("HTTP $code")
            val total = connection.contentLengthLong
            if (total > MAX_APK_BYTES) throw IllegalStateException("APK too large")
            val digest = MessageDigest.getInstance("SHA-256")
            var downloaded = 0L
            var lastPercent = -1
            connection.inputStream.use { input ->
                FileOutputStream(target, false).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        downloaded += read
                        if (downloaded > MAX_APK_BYTES) {
                            throw IllegalStateException("APK too large")
                        }
                        digest.update(buffer, 0, read)
                        output.write(buffer, 0, read)
                        if (total > 0) {
                            val percent = ((downloaded * 100) / total).toInt().coerceIn(0, 100)
                            if (percent != lastPercent) {
                                lastPercent = percent
                                onProgress(percent)
                            }
                        }
                    }
                    output.flush()
                }
            }
            digest.digest().joinToString("") { "%02x".format(it) }
        } finally {
            connection.disconnect()
        }
    }

    /**
     * Downloads the APK, checks its SHA-256 against the release SHA256SUMS
     * file and opens the system package installer. Callbacks run on the main
     * thread. Returns false when the process could not be started.
     */
    fun downloadAndInstall(
        activity: Activity,
        info: AppUpdateInfo,
        language: String,
        onProgress: (Int) -> Unit,
        onInstalling: () -> Unit,
        onError: (String) -> Unit,
    ): Boolean {
        val apkUrl = info.apkUrl
        val checksumsUrl = info.checksumsUrl
        if (apkUrl.isNullOrBlank() || checksumsUrl.isNullOrBlank()) {
            if (!openReleasePage(activity, info)) {
                onError(localized(language, "Could not open release page", "Gagal membuka halaman rilis"))
            }
            return false
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !activity.packageManager.canRequestPackageInstalls()
        ) {
            try {
                val intent = Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${activity.packageName}"),
                )
                activity.startActivity(intent)
            } catch (t: Throwable) {
                Log.w(TAG, "cannot open install permission settings", t)
            }
            onError(
                localized(
                    language,
                    "Allow ClipTool to install unknown apps, then tap Update again.",
                    "Izinkan ClipTool memasang aplikasi dari sumber tidak dikenal, lalu ketuk Update lagi.",
                )
            )
            return false
        }
        val appContext = activity.applicationContext
        val displayName = info.apkName ?: "ClipTool-update.apk"
        val safeName = displayName.substringAfterLast('/').ifBlank { "ClipTool-update.apk" }
        Thread({
            val updatesDir = File(appContext.cacheDir, "updates").apply { mkdirs() }
            val target = File(updatesDir, safeName)
            val part = File(updatesDir, "$safeName.part")
            try {
                val checksums = fetchText(checksumsUrl, MAX_JSON_BYTES)
                val expected = parseSha256ForFile(checksums, safeName)
                    ?: throw IllegalStateException(
                        localized(
                            language,
                            "Update checksum was not found",
                            "Checksum update tidak ditemukan",
                        ),
                    )
                part.delete()
                target.delete()
                var lastPosted = -1
                val actual = downloadApk(apkUrl, part) { percent ->
                    if (percent != lastPosted) {
                        lastPosted = percent
                        mainHandler.post { onProgress(percent) }
                    }
                }
                if (!actual.equals(expected, ignoreCase = true)) {
                    part.delete()
                    throw IllegalStateException(
                        localized(
                            language,
                            "Update checksum mismatch",
                            "Checksum update tidak cocok",
                        ),
                    )
                }
                if (!part.renameTo(target)) {
                    part.copyTo(target, overwrite = true)
                    part.delete()
                }
                mainHandler.post {
                    try {
                        val uri = FileProvider.getUriForFile(
                            appContext,
                            "${appContext.packageName}.fileprovider",
                            target,
                        )
                        val intent = Intent(Intent.ACTION_VIEW)
                            .setDataAndType(uri, "application/vnd.android.package-archive")
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        onInstalling()
                        appContext.startActivity(intent)
                    } catch (t: Throwable) {
                        Log.w(TAG, "cannot launch package installer", t)
                        onError(
                            localized(
                                language,
                                "Could not open installer: ${t.message ?: "unknown error"}",
                                "Gagal membuka installer: ${t.message ?: "kesalahan tidak diketahui"}",
                            ),
                        )
                    }
                }
            } catch (t: Throwable) {
                Log.w(TAG, "update download failed", t)
                part.delete()
                mainHandler.post {
                    val detail = t.message ?: t.javaClass.simpleName
                    onError(
                        localized(
                            language,
                            "Update failed: $detail",
                            "Update gagal: $detail",
                        ),
                    )
                }
            }
        }, "ClipToolUpdateDownload").start()
        return true
    }
}
