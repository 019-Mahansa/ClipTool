package io.github.mahansa.cliptool

import android.content.Context
import android.util.Log
import com.antonkarpenko.ffmpegkit.FFmpegKit
import com.antonkarpenko.ffmpegkit.FFmpegSession
import com.antonkarpenko.ffmpegkit.FFmpegSessionCompleteCallback
import com.antonkarpenko.ffmpegkit.FFprobeKit
import com.antonkarpenko.ffmpegkit.FFprobeSessionCompleteCallback
import com.antonkarpenko.ffmpegkit.LogCallback
import com.antonkarpenko.ffmpegkit.StatisticsCallback
import com.chaquo.python.PyObject
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Thin Kotlin <-> Python bridge.
 *
 * All clipping logic lives in the shared `core` package.  This class only
 * starts Chaquopy, forwards FFmpeg/FFprobe calls to FFmpegKit and exposes the
 * small JSON API used by [LocalHttpServer] and [SettingsDialog].
 */
class PythonBridge(private val context: Context) {

    private val appContext: Context = context.applicationContext

    @Volatile
    private var api: PyObject? = null

    @Volatile
    var ytdlpVersionCache: String = ""

    val dataDir: File = File(appContext.filesDir, "data")
    val bufferDir: File = File(appContext.cacheDir, "buffer")
    val clipsDir: File = File(appContext.cacheDir, "clips")
    val ytdlpOverrideDir: File = File(appContext.filesDir, "ytdlp_override")

    val nativeBridge: NativeBridge = NativeBridge(appContext)

    /**
     * Starts Python (if necessary) and builds the `core.android_api.AndroidApi`
     * instance.  This can take a few seconds on first launch, so always call it
     * from a background thread.
     */
    fun initialize() {
        if (!Python.isStarted()) {
            Python.start(AndroidPlatform(appContext))
        }
        val py = Python.getInstance()
        val module = py.getModule("core.android_api")
        dataDir.mkdirs()
        bufferDir.mkdirs()
        clipsDir.mkdirs()
        val instance = module.callAttr(
            "create",
            dataDir.absolutePath,
            bufferDir.absolutePath,
            clipsDir.absolutePath,
            nativeBridge,
        )
        api = instance
        try {
            val result = instance.callAttr(
                "activate_ytdlp_override", ytdlpOverrideDir.absolutePath
            ).toString()
            ytdlpVersionCache = parseVersionFromJson(result)
        } catch (t: Throwable) {
            Log.w(TAG, "activate yt-dlp override failed", t)
        }
    }

    val isReady: Boolean
        get() = api != null

    private fun requireApi(): PyObject = api
        ?: throw IllegalStateException("Python belum siap")

    @Synchronized
    fun getState(): String = requireApi().callAttr("state").toString()

    @Synchronized
    fun start(url: String): String = requireApi().callAttr("start", url).toString()

    @Synchronized
    fun stop(): String = requireApi().callAttr("stop").toString()

    @Synchronized
    fun saveRect(bodyJson: String): String =
        requireApi().callAttr("save_rect", bodyJson).toString()

    @Synchronized
    fun saveConfig(bodyJson: String): String =
        requireApi().callAttr("save_config", bodyJson).toString()

    fun getPreview(): String = requireApi().callAttr("preview").toString()

    @Synchronized
    fun openClip(bodyJson: String): String =
        requireApi().callAttr("open_clip", bodyJson).toString()

    @Synchronized
    fun openFolder(bodyJson: String): String =
        requireApi().callAttr("open_folder", bodyJson).toString()

    @Synchronized
    fun activateYtDlpOverride(path: String): String =
        requireApi().callAttr("activate_ytdlp_override", path).toString()

    @Synchronized
    fun ytdlpVersion(): String {
        val version = requireApi().callAttr("ytdlp_version").toString()
        ytdlpVersionCache = version
        return version
    }

    fun deviceSpecJson(): String = DeviceSpecHelper.deviceSpecJson(appContext)

    private fun parseVersionFromJson(raw: String): String {
        return try {
            JSONObject(raw).optString("version", "")
        } catch (e: Exception) {
            ""
        }
    }

    /**
     * Object handed to Python as `core.android_api.AndroidApi(bridge=...)`.
     * Method names are part of the Python/Kotlin contract.
     */
    class NativeBridge(private val context: Context) {

        fun runMedia(args: Array<String>, cwd: String?, timeoutMs: Long): String =
            FfmpegRunner.run(args, cwd, timeoutMs)

        fun startProcess(
            args: Array<String>,
            cwd: String?,
            logPath: String?,
        ): MediaProcessHandle = FfmpegRunner.start(args, cwd, logPath)

        fun publishClip(metaJson: String, path: String): String =
            MediaStoreHelper.publishClipAndNotify(context, metaJson, path)

        fun openClip(uri: String?, displayPath: String?): String =
            MediaStoreHelper.openClip(context, uri ?: "", displayPath ?: "")

        fun openClipsFolder(displayPath: String?): String =
            MediaStoreHelper.openClipsFolder(context, displayPath ?: "Movies/ClipTool")
    }

    companion object {
        private const val TAG = "ClipToolBridge"
    }
}

/**
 * Handle returned to Python for long-running ffmpeg processes (live recording).
 * Implements the same duck-typed interface as `subprocess.Popen` for the small
 * subset used by `core/recorder.py`.
 */
class MediaProcessHandle internal constructor(logPath: String?) {

    private val done = CountDownLatch(1)
    @Volatile
    private var exitCode: Int? = null
    @Volatile
    private var session: FFmpegSession? = null
    @Volatile
    private var cancelled = false
    private val logStream: FileOutputStream? = openLog(logPath)
    private val logLock = Any()

    private fun openLog(path: String?): FileOutputStream? {
        if (path.isNullOrBlank()) return null
        return try {
            val file = File(path)
            file.parentFile?.mkdirs()
            FileOutputStream(file, false)
        } catch (t: Throwable) {
            Log.w("ClipToolBridge", "cannot open ffmpeg log $path", t)
            null
        }
    }

    internal fun attachSession(value: FFmpegSession) {
        session = value
        if (cancelled) {
            try {
                value.cancel()
            } catch (_: Throwable) {
            }
        }
    }

    internal fun complete(code: Int) {
        exitCode = code
        done.countDown()
        closeLog()
    }

    internal fun appendLog(message: String) {
        val stream = logStream ?: return
        synchronized(logLock) {
            try {
                val text = if (message.endsWith("\n")) message else "$message\n"
                stream.write(text.toByteArray(Charsets.UTF_8))
                stream.flush()
            } catch (_: Throwable) {
            }
        }
    }

    private fun closeLog() {
        synchronized(logLock) {
            try {
                logStream?.flush()
                logStream?.close()
            } catch (_: Throwable) {
            }
        }
    }

    /** Poll semantics match Popen.poll(): null while still running. */
    fun poll(): Int? = exitCode

    /** Returns the exit code, or -1 if the timeout expires first. */
    fun waitForExit(timeoutMs: Long): Int {
        return try {
            val finished = if (timeoutMs < 0) {
                done.await()
                true
            } else {
                done.await(timeoutMs, TimeUnit.MILLISECONDS)
            }
            if (finished) exitCode ?: -1 else -1
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            -1
        }
    }

    fun terminate() {
        cancelled = true
        try {
            session?.cancel()
        } catch (_: Throwable) {
        }
    }

    fun kill() {
        terminate()
    }
}

internal object FfmpegRunner {

    private const val TAG = "ClipToolFfmpeg"

    // Options that consume the following token as their value.  Needed so
    // relative positional paths can be resolved against a working directory
    // even though FFmpegKit itself has no cwd concept.
    private val VALUE_OPTIONS = setOf(
        "-i", "-f", "-c", "-c:v", "-c:a", "-preset", "-crf", "-b:v", "-b:a",
        "-filter_complex", "-map", "-t", "-movflags", "-q:v", "-vf", "-af",
        "-ar", "-ac", "-r", "-s", "-loglevel", "-v", "-segment_time",
        "-segment_list", "-segment_list_type", "-show_entries", "-of",
        "-select_streams", "-read_intervals", "-pix_fmt", "-frames:v",
        "-max_muxing_queue_size", "-safe", "-rc", "-cq", "-vsync", "-fps_mode",
        "-threads", "-filter_threads", "-filter_complex_threads", "-maxrate",
        "-bufsize", "-g", "-keyint_min", "-sc_threshold", "-profile:v",
        "-level", "-tune", "-x264-params", "-segment_format",
        "-ss", "-headers", "-user_agent", "-cookies", "-bsf:a",
        "-protocol_whitelist", "-muxdelay", "-muxpreload",
    )

    fun run(args: Array<String>, cwd: String?, timeoutMs: Long): String {
        if (args.isEmpty()) {
            return errorJson("empty media command")
        }
        return try {
            val resolved = resolveArgs(args, cwd)
            val isProbe = args[0].substringAfterLast('/').contains("ffprobe")
            val latch = CountDownLatch(1)
            val outputRef = AtomicReference("")
            val returnCodeRef = AtomicReference(1)
            val sessionRef = AtomicReference<Any?>(null)

            if (isProbe) {
                val session = FFprobeKit.executeWithArgumentsAsync(
                    resolved,
                    FFprobeSessionCompleteCallback { s ->
                        val logs = s.output ?: ""
                        val extra = s.failStackTrace?.let { "\n$it" } ?: ""
                        outputRef.set(logs + extra)
                        returnCodeRef.set(s.returnCode?.value ?: 1)
                        latch.countDown()
                    },
                )
                sessionRef.set(session)
            } else {
                val session = FFmpegKit.executeWithArgumentsAsync(
                    resolved,
                    FFmpegSessionCompleteCallback { s ->
                        val logs = s.output ?: ""
                        val extra = s.failStackTrace?.let { "\n$it" } ?: ""
                        outputRef.set(logs + extra)
                        returnCodeRef.set(s.returnCode?.value ?: 1)
                        latch.countDown()
                    },
                )
                sessionRef.set(session)
            }

            val finished = if (timeoutMs > 0) {
                latch.await(timeoutMs, TimeUnit.MILLISECONDS)
            } else {
                latch.await()
                true
            }

            if (!finished) {
                try {
                    when (val s = sessionRef.get()) {
                        is FFmpegSession -> FFmpegKit.cancel(s.sessionId)
                        is com.antonkarpenko.ffmpegkit.FFprobeSession ->
                            FFmpegKit.cancel(s.sessionId)
                    }
                } catch (_: Throwable) {
                }
                latch.await(2, TimeUnit.SECONDS)
                return JSONObject()
                    .put("returncode", 124)
                    .put("stdout", outputRef.get())
                    .put("stderr", outputRef.get() + "\ntimeout")
                    .toString()
            }

            JSONObject()
                .put("returncode", returnCodeRef.get())
                .put("stdout", outputRef.get())
                .put("stderr", outputRef.get())
                .toString()
        } catch (t: Throwable) {
            Log.e(TAG, "media command failed", t)
            errorJson(formatThrowable(t))
        }
    }

    fun start(args: Array<String>, cwd: String?, logPath: String?): MediaProcessHandle {
        val handle = MediaProcessHandle(logPath)
        if (args.isEmpty()) {
            handle.complete(1)
            return handle
        }
        return try {
            val resolved = resolveArgs(args, cwd)
            val session = FFmpegKit.executeWithArgumentsAsync(
                resolved,
                FFmpegSessionCompleteCallback { s ->
                    handle.complete(s.returnCode?.value ?: 1)
                },
                LogCallback { log -> handle.appendLog(log.message ?: "") },
                StatisticsCallback { },
            )
            handle.attachSession(session)
            handle
        } catch (t: Throwable) {
            Log.e(TAG, "ffmpeg start failed", t)
            handle.appendLog(formatThrowable(t))
            handle.complete(1)
            handle
        }
    }

    /** Flatten an exception chain (message + root stack trace) for logs/JSON. */
    fun formatThrowable(t: Throwable): String {
        val chain = ArrayList<Throwable>()
        val seen = java.util.IdentityHashMap<Throwable, Boolean>()
        var current: Throwable? = t
        while (current != null && chain.size < 8 && !seen.containsKey(current)) {
            seen[current] = true
            chain.add(current)
            current = current.cause
        }
        val summary = StringBuilder()
        chain.forEachIndexed { index, error ->
            if (index > 0) summary.append("\nCaused by: ")
            summary.append(error.javaClass.name)
            val message = error.message
            if (!message.isNullOrBlank()) summary.append(": ").append(message)
        }
        val trace = chain.last().stackTraceToString().take(2000)
        if (trace.isNotBlank()) summary.append("\n").append(trace)
        return summary.toString()
    }

    internal fun resolveArgs(args: Array<String>, cwd: String?): Array<String> {
        if (args.isEmpty()) return args
        val out = args.drop(1).toMutableList()
        if (cwd.isNullOrBlank()) return out.toTypedArray()
        val cwdFile = File(cwd)
        var inputFormat: String? = null
        var i = 0
        while (i < out.size) {
            val token = out[i]
            if (token == "-f" && i + 1 < out.size) {
                inputFormat = out[i + 1]
                i += 2
                continue
            }
            if (token == "-i") {
                if (i + 1 < out.size) {
                    val value = out[i + 1]
                    if (inputFormat != "lavfi" && isRelativePath(value)) {
                        out[i + 1] = File(cwdFile, value).absolutePath
                    }
                    inputFormat = null
                }
                i += 2
                continue
            }
            if (token == "-segment_list") {
                if (i + 1 < out.size) {
                    val value = out[i + 1]
                    if (isRelativePath(value)) {
                        out[i + 1] = File(cwdFile, value).absolutePath
                    }
                }
                i += 2
                continue
            }
            if (token in VALUE_OPTIONS) {
                i += 2
                continue
            }
            if (!token.startsWith("-") && isRelativePath(token)) {
                out[i] = File(cwdFile, token).absolutePath
            }
            i += 1
        }
        return out.toTypedArray()
    }

    internal fun isRelativePath(value: String): Boolean {
        if (value.isEmpty() || value == "-") return false
        if (value.startsWith("/")) return false
        if (value.contains("://")) return false
        if (value.startsWith("concat:") || value.startsWith("pipe:") ||
            value.startsWith("data:") || value.startsWith("file:")
        ) {
            return false
        }
        // Plain numeric option values should never be treated as file names.
        if (value.all { it.isDigit() || it == '.' }) return false
        return true
    }

    private fun errorJson(message: String): String = JSONObject()
        .put("returncode", 1)
        .put("stdout", "")
        .put("stderr", message)
        .toString()
}
