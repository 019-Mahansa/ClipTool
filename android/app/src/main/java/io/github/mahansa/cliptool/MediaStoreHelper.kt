package io.github.mahansa.cliptool

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File

object MediaStoreHelper {

    const val CLIPS_RELATIVE_PATH = "Movies/ClipTool"
    const val EXTRA_SHOW_FOLDER_PATH = "io.github.mahansa.cliptool.SHOW_FOLDER_PATH"
    private const val CHANNEL_CLIPS = "cliptool_clips"
    private const val TAG = "ClipToolMediaStore"
    private const val EXTERNAL_STORAGE_DOCUMENTS = "com.android.externalstorage.documents"
    private const val MIME_MP4 = "video/mp4"
    private const val MIME_DIRECTORY = "application/vnd.android.document/directory"

    // ---- pure helpers (unit tested on the JVM) ----

    fun sanitizeClipFileName(raw: String): String {
        val base = raw.replace('\\', '/').substringAfterLast('/')
        val cleaned = base.map { ch ->
            if (ch.code < 32 || ch in "\\/:*?\"<>|") '_' else ch
        }.joinToString("").trim().trim('.').trim()
        val safe = if (cleaned.isEmpty()) "clip_${System.currentTimeMillis()}.mp4" else cleaned
        return if (safe.lowercase().endsWith(".mp4")) safe else "$safe.mp4"
    }

    fun displayPathFor(fileName: String): String =
        "$CLIPS_RELATIVE_PATH/${sanitizeClipFileName(fileName)}"

    /** Folder path (no filename) for a clip display path or folder display path. */
    fun folderPathFor(displayPath: String?): String {
        val normalized = (displayPath ?: "").replace('\\', '/').trim().trim('/')
        if (normalized.isEmpty()) return CLIPS_RELATIVE_PATH
        val parts = normalized.split('/').filter { it.isNotEmpty() }
        if (parts.isEmpty()) return CLIPS_RELATIVE_PATH
        val last = parts.last()
        val folderParts = if (last.contains('.') && parts.size > 1) parts.dropLast(1) else {
            if (last.contains('.')) return CLIPS_RELATIVE_PATH else parts
        }
        val joined = folderParts.joinToString("/")
        return if (joined.isEmpty()) CLIPS_RELATIVE_PATH else joined
    }

    fun encodeDocumentId(documentId: String): String {
        val bytes = documentId.toByteArray(Charsets.UTF_8)
        val out = StringBuilder()
        for (byte in bytes) {
            val value = byte.toInt() and 0xFF
            val ch = value.toChar()
            if (ch.isLetterOrDigit() && value < 128 || ch in "-_.~!*'()") {
                out.append(ch)
            } else {
                out.append('%')
                out.append("0123456789ABCDEF"[value shr 4])
                out.append("0123456789ABCDEF"[value and 0x0F])
            }
        }
        return out.toString()
    }

    fun folderDocumentUriString(folderDisplayPath: String = CLIPS_RELATIVE_PATH): String {
        val folder = folderPathFor(folderDisplayPath)
        val documentId = "primary:$folder"
        return "content://$EXTERNAL_STORAGE_DOCUMENTS/document/${encodeDocumentId(documentId)}"
    }

    fun legacyClipFile(moviesDir: File, fileName: String): File =
        File(File(moviesDir, "ClipTool"), sanitizeClipFileName(fileName))

    fun buildSuccessJson(uri: String, displayPath: String): String = JSONObject()
        .put("ok", true)
        .put("content_uri", uri)
        .put("display_path", displayPath)
        .toString()

    fun buildRegistryResult(uri: String, displayPath: String): String = JSONObject()
        .put("content_uri", uri)
        .put("display_path", displayPath)
        .toString()

    fun buildErrorJson(message: String): String = JSONObject()
        .put("ok", false)
        .put("error", message)
        .toString()

    // ---- publish clip to Gallery ----

    /**
     * Copies a finished temp MP4 into the public Gallery folder `Movies/ClipTool`
     * (MediaStore on Android 10+, public Movies dir + MediaScanner on 7-9),
     * deletes the temp file after publishing and shows a tap-to-open notification.
     */
    fun publishClipAndNotify(context: Context, metaJson: String, sourcePath: String): String {
        val result = try {
            publishClip(context, metaJson, sourcePath)
        } catch (t: Throwable) {
            Log.e(TAG, "publish clip failed", t)
            return buildErrorJson(t.message ?: "gagal menyimpan klip ke Galeri")
        }
        try {
            val json = JSONObject(result)
            val uri = json.optString("content_uri")
            val displayPath = json.optString("display_path")
            if (uri.isNotEmpty()) {
                showClipNotification(context, uri, displayPath)
            }
        } catch (t: Throwable) {
            Log.w(TAG, "clip notification failed", t)
        }
        return result
    }

    private fun publishClip(context: Context, metaJson: String, sourcePath: String): String {
        val source = File(sourcePath)
        if (!source.isFile) {
            throw IllegalStateException("file klip tidak ditemukan: $sourcePath")
        }
        val meta = try {
            JSONObject(metaJson)
        } catch (e: Exception) {
            JSONObject()
        }
        val rawName = meta.optString("file", source.name).ifBlank { source.name }
        val fileName = sanitizeClipFileName(rawName)
        val displayPath = "$CLIPS_RELATIVE_PATH/$fileName"
        val resolver = context.contentResolver

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Video.Media.MIME_TYPE, MIME_MP4)
                put(MediaStore.Video.Media.RELATIVE_PATH, CLIPS_RELATIVE_PATH)
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            val collection = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            val uri = resolver.insert(collection, values)
                ?: throw IllegalStateException("MediaStore menolak membuat entri klip")
            try {
                resolver.openOutputStream(uri)?.use { out ->
                    source.inputStream().use { input -> input.copyTo(out) }
                } ?: throw IllegalStateException("tidak dapat membuka output MediaStore")
                val done = ContentValues().apply {
                    put(MediaStore.Video.Media.IS_PENDING, 0)
                }
                resolver.update(uri, done, null, null)
            } catch (t: Throwable) {
                try {
                    resolver.delete(uri, null, null)
                } catch (_: Throwable) {
                }
                throw t
            }
            source.delete()
            // MediaStore may rename duplicates (e.g. "clip (1).mp4"); expose
            // the actual display name so the UI and fallbacks stay accurate.
            var finalName = fileName
            try {
                resolver.query(
                    uri,
                    arrayOf(MediaStore.Video.Media.DISPLAY_NAME),
                    null,
                    null,
                    null,
                )?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val queried = cursor.getString(0)
                        if (!queried.isNullOrBlank()) finalName = queried
                    }
                }
            } catch (_: Throwable) {
            }
            buildRegistryResult(uri.toString(), "$CLIPS_RELATIVE_PATH/$finalName")
        } else {
            @Suppress("DEPRECATION")
            val moviesDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES)
            val target = legacyClipFile(moviesDir, fileName)
            val dir = target.parentFile
            if (dir != null && !dir.exists() && !dir.mkdirs()) {
                throw IllegalStateException("tidak dapat membuat folder Movies/ClipTool")
            }
            source.inputStream().use { input ->
                target.outputStream().use { out -> input.copyTo(out) }
            }
            MediaScannerConnection.scanFile(
                context,
                arrayOf(target.absolutePath),
                arrayOf(MIME_MP4),
                null,
            )
            val uri = FileProvider.getUriForFile(
                context,
                context.packageName + ".fileprovider",
                target,
            )
            source.delete()
            buildRegistryResult(uri.toString(), displayPath)
        }
    }

    // ---- open clip / folder ----

    fun openClip(context: Context, uriString: String, displayPath: String): String {
        val candidates = mutableListOf<Uri>()
        if (uriString.isNotBlank()) {
            try {
                val parsed = Uri.parse(uriString)
                if (parsed.scheme == "file") {
                    val path = parsed.path
                    if (!path.isNullOrBlank()) {
                        val file = File(path)
                        if (file.exists()) {
                            candidates.add(
                                FileProvider.getUriForFile(
                                    context,
                                    context.packageName + ".fileprovider",
                                    file,
                                )
                            )
                        }
                    }
                } else {
                    candidates.add(parsed)
                }
            } catch (t: Throwable) {
                Log.w(TAG, "invalid clip uri $uriString", t)
            }
        }
        if (displayPath.isNotBlank()) {
            try {
                val file = resolvePublicFile(displayPath)
                if (file != null && file.exists()) {
                    candidates.add(
                        FileProvider.getUriForFile(
                            context,
                            context.packageName + ".fileprovider",
                            file,
                        )
                    )
                }
            } catch (t: Throwable) {
                Log.w(TAG, "display path fallback failed", t)
            }
        }
        if (candidates.isEmpty()) {
            return buildErrorJson("lokasi klip tidak ditemukan")
        }
        for (uri in candidates) {
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, MIME_MP4)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            try {
                context.startActivity(intent)
                return JSONObject().put("ok", true).put("uri", uri.toString()).toString()
            } catch (_: ActivityNotFoundException) {
            } catch (_: SecurityException) {
            }
        }
        return buildErrorJson("tidak ada aplikasi pemutar video yang dapat membuka klip")
    }

    private fun resolvePublicFile(displayPath: String): File? {
        val normalized = displayPath.replace('\\', '/').trim().trimStart('/')
        if (normalized.isEmpty() || normalized.contains("..")) return null
        return if (normalized == CLIPS_RELATIVE_PATH || normalized.endsWith("/")) {
            null
        } else {
            @Suppress("DEPRECATION")
            val movies = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES)
            val relative = if (normalized.startsWith("$CLIPS_RELATIVE_PATH/")) {
                normalized.removePrefix("$CLIPS_RELATIVE_PATH/")
            } else {
                sanitizeClipFileName(normalized)
            }
            File(File(movies, "ClipTool"), relative)
        }
    }

    /**
     * Tries to deep-link to `Movies/ClipTool` via the Documents provider.  If
     * no file manager on the device accepts it, falls back to opening the
     * Gallery and asking [MainActivity] to show the exact path with a Copy
     * Path button.
     */
    fun openClipsFolder(context: Context, displayPath: String): String {
        val folder = folderPathFor(displayPath)
        val folderUri = Uri.parse(folderDocumentUriString(folder))
        val directoryIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(folderUri, MIME_DIRECTORY)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            context.startActivity(directoryIntent)
            return JSONObject()
                .put("ok", true)
                .put("method", "documents")
                .put("display_path", folder)
                .toString()
        } catch (_: ActivityNotFoundException) {
        } catch (_: SecurityException) {
        }

        // Some file managers only accept the legacy folder MIME type.
        val resourceIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(folderUri, "resource/folder")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            context.startActivity(resourceIntent)
            return JSONObject()
                .put("ok", true)
                .put("method", "documents")
                .put("display_path", folder)
                .toString()
        } catch (_: ActivityNotFoundException) {
        } catch (_: SecurityException) {
        }

        // Safe fallback: open Gallery, then show the path dialog in MainActivity.
        try {
            val galleryIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, "video/*")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(galleryIntent)
        } catch (_: Throwable) {
        }
        return try {
            val pathIntent = Intent(context, MainActivity::class.java).apply {
                action = Intent.ACTION_MAIN
                putExtra(EXTRA_SHOW_FOLDER_PATH, folder)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
            context.startActivity(pathIntent)
            JSONObject()
                .put("ok", true)
                .put("fallback", true)
                .put("display_path", folder)
                .toString()
        } catch (t: Throwable) {
            buildErrorJson("tidak dapat membuka folder klip: ${t.message}")
        }
    }

    fun copyPathToClipboard(context: Context, path: String) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        clipboard?.setPrimaryClip(ClipData.newPlainText("ClipTool path", path))
    }

    // ---- notifications ----

    fun ensureClipChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (manager.getNotificationChannel(CHANNEL_CLIPS) == null) {
                val channel = NotificationChannel(
                    CHANNEL_CLIPS,
                    "Klip Siap",
                    NotificationManager.IMPORTANCE_DEFAULT,
                ).apply {
                    description = "Notifikasi saat klip selesai disimpan ke Galeri"
                }
                manager.createNotificationChannel(channel)
            }
        }
    }

    private fun showClipNotification(context: Context, uriString: String, displayPath: String) {
        ensureClipChannel(context)
        val uri = Uri.parse(uriString)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, MIME_MP4)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val pending = PendingIntent.getActivity(
            context,
            (System.currentTimeMillis() and 0x7FFFFFFF).toInt(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val text = if (displayPath.isNotBlank()) {
            "Ketuk untuk buka di Galeri • $displayPath"
        } else {
            "Ketuk untuk buka di Galeri"
        }
        val notification = NotificationCompat.Builder(context, CHANNEL_CLIPS)
            .setSmallIcon(R.drawable.ic_stat_cliptool)
            .setContentTitle("Klip siap")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(pending)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(
                (System.currentTimeMillis() and 0x7FFFFFFF).toInt(),
                notification,
            )
        } catch (t: Throwable) {
            Log.w(TAG, "cannot show clip notification", t)
        }
    }
}
