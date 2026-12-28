package io.github.mahansa.cliptool

import android.content.Context
import android.util.Base64
import android.util.Log
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Tiny localhost HTTP server (no FastAPI/Uvicorn) that serves the shared
 * `static/` WebView UI and adapts the desktop API routes to
 * [PythonBridge] and [MediaStoreHelper].
 */
class LocalHttpServer(
    private val context: Context,
    private val bridge: PythonBridge,
    private val preferredPort: Int = 8765,
) {
    @Volatile
    private var running = false
    @Volatile
    private var serverSocket: ServerSocket? = null
    private val sseSockets = CopyOnWriteArrayList<Socket>()

    @Volatile
    var port: Int = -1
        private set

    fun start(): Int {
        val socket = try {
            ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), preferredPort))
            }
        } catch (e: IOException) {
            ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0))
            }
        }
        serverSocket = socket
        port = socket.localPort
        running = true
        Thread({ acceptLoop(socket) }, "ClipToolHttpAccept").apply {
            isDaemon = true
            start()
        }
        Log.i(TAG, "local server listening on 127.0.0.1:$port")
        return port
    }

    fun stop() {
        running = false
        try {
            serverSocket?.close()
        } catch (_: Throwable) {
        }
        for (socket in sseSockets) {
            try {
                socket.close()
            } catch (_: Throwable) {
            }
        }
        sseSockets.clear()
    }

    private fun acceptLoop(socket: ServerSocket) {
        while (running) {
            try {
                val client = socket.accept()
                Thread({ handleClient(client) }, "ClipToolHttpConn").apply {
                    isDaemon = true
                    start()
                }
            } catch (_: IOException) {
                if (!running) break
            } catch (t: Throwable) {
                Log.w(TAG, "accept failed", t)
            }
        }
    }

    private fun handleClient(socket: Socket) {
        try {
            socket.use { client ->
                client.soTimeout = 15000
                val input = BufferedInputStream(client.getInputStream())
                val output = BufferedOutputStream(client.getOutputStream())
                val requestLine = readLine(input) ?: return
                val parts = requestLine.split(" ")
                if (parts.size < 2) return
                val method = parts[0].uppercase()
                val rawTarget = parts[1]
                val headers = mutableMapOf<String, String>()
                while (true) {
                    val line = readLine(input) ?: break
                    if (line.isEmpty()) break
                    val colon = line.indexOf(':')
                    if (colon > 0) {
                        headers[line.substring(0, colon).trim().lowercase()] =
                            line.substring(colon + 1).trim()
                    }
                }
                val length = headers["content-length"]?.toIntOrNull() ?: 0
                val body = readBody(input, length)
                route(method, rawTarget, body, output, client)
                output.flush()
            }
        } catch (_: IOException) {
        } catch (t: Throwable) {
            Log.w(TAG, "connection error", t)
        }
    }

    private fun route(
        method: String,
        rawTarget: String,
        body: String,
        output: BufferedOutputStream,
        socket: Socket,
    ) {
        val path = rawTarget.substringBefore('?')
        val decodedPath = try {
            java.net.URLDecoder.decode(path, "UTF-8")
        } catch (e: Exception) {
            path
        }

        try {
            when {
                method == "GET" && (decodedPath == "/" || decodedPath == "/index.html") -> {
                    serveAsset("index.html", output)
                }
                method == "GET" && decodedPath.startsWith("/static/") -> {
                    val asset = decodedPath.removePrefix("/static/")
                    if (asset.contains("..") || asset.startsWith("/") || asset.isBlank()) {
                        sendError(output, 404, "asset not found")
                    } else {
                        serveAsset(asset, output)
                    }
                }
                method == "GET" && decodedPath.startsWith("/clips/") -> {
                    val name = decodedPath.removePrefix("/clips/")
                    if (name.isBlank() || name.contains('/') ||
                        name.contains('\\') || name.contains("..") ||
                        name.contains('\u0000')
                    ) {
                        sendError(output, 404, "clip not found")
                    } else {
                        val clipsRoot = try {
                            bridge.clipsDir.canonicalFile
                        } catch (_: IOException) {
                            bridge.clipsDir.absoluteFile
                        }
                        val file = try {
                            File(clipsRoot, name).canonicalFile
                        } catch (_: Exception) {
                            null
                        }
                        if (file != null && file.parentFile == clipsRoot && file.isFile) {
                            val bytes = try {
                                file.readBytes()
                            } catch (_: IOException) {
                                null
                            }
                            if (bytes != null) {
                                sendResponse(
                                    output,
                                    200,
                                    contentTypeFor(name),
                                    bytes,
                                    "no-store",
                                )
                            } else {
                                sendError(output, 404, "clip not found")
                            }
                        } else {
                            sendError(output, 404, "clip not found")
                        }
                    }
                }
                method == "GET" && decodedPath == "/api/state" -> {
                    sendApiRaw(output, bridge.getState(), contentType = JSON_UTF8)
                }
                method == "GET" && decodedPath == "/api/events" -> {
                    streamEvents(output, socket)
                }
                method == "POST" && decodedPath == "/api/start" -> {
                    val obj = parseBodyObject(body)
                    if (obj == null) {
                        sendError(output, 400, "invalid JSON")
                    } else {
                        sendApiResult(output, bridge.start(obj.optString("url", "")))
                    }
                }
                method == "POST" && decodedPath == "/api/stop" -> {
                    sendApiResult(output, bridge.stop())
                }
                method == "POST" && decodedPath == "/api/rect" -> {
                    sendApiResult(output, bridge.saveRect(body))
                }
                method == "POST" && decodedPath == "/api/config" -> {
                    sendApiResult(output, bridge.saveConfig(body))
                }
                method == "GET" && decodedPath == "/api/preview" -> {
                    servePreview(output)
                }
                method == "POST" && decodedPath == "/api/open-clip" -> {
                    sendApiResult(output, bridge.openClip(body))
                }
                method == "POST" && decodedPath == "/api/open-folder" -> {
                    sendApiResult(output, bridge.openFolder(body))
                }
                method == "GET" && decodedPath == "/api/device-spec" -> {
                    sendApiRaw(output, bridge.deviceSpecJson(), contentType = JSON_UTF8)
                }
                else -> sendError(output, 404, "not found")
            }
        } catch (t: Throwable) {
            Log.w(TAG, "request $method $decodedPath failed", t)
            try {
                sendError(output, 500, t.message ?: "internal error")
            } catch (_: Throwable) {
            }
        }
    }

    private fun serveAsset(assetPath: String, output: BufferedOutputStream) {
        val bytes = try {
            context.assets.open(assetPath).use { it.readBytes() }
        } catch (_: IOException) {
            sendError(output, 404, "asset not found")
            return
        }
        sendResponse(output, 200, contentTypeFor(assetPath), bytes, "no-store")
    }

    private fun servePreview(output: BufferedOutputStream) {
        val raw = bridge.getPreview()
        val obj = try {
            JSONObject(raw)
        } catch (e: Exception) {
            JSONObject()
        }
        val data = obj.optString("data", "")
        if (data.isBlank()) {
            sendError(output, 404, "no frame yet")
            return
        }
        val bytes = try {
            Base64.decode(data, Base64.DEFAULT)
        } catch (e: Exception) {
            sendError(output, 500, "invalid preview image")
            return
        }
        sendResponse(
            output,
            200,
            obj.optString("mime", "image/jpeg"),
            bytes,
            "no-store",
        )
    }

    private fun streamEvents(output: BufferedOutputStream, socket: Socket) {
        val header = buildString {
            append("HTTP/1.1 200 OK\r\n")
            append("Content-Type: text/event-stream; charset=utf-8\r\n")
            append("Cache-Control: no-cache, no-store\r\n")
            append("Connection: keep-alive\r\n")
            append("\r\n")
        }
        output.write(header.toByteArray(Charsets.UTF_8))
        output.flush()
        sseSockets.add(socket)
        try {
            while (running && !socket.isClosed) {
                val state = try {
                    bridge.getState()
                } catch (t: Throwable) {
                    JSONObject().put("status", "error")
                        .put("error", t.message ?: "Python belum siap")
                        .toString()
                }
                val payload = "data: $state\n\n".toByteArray(Charsets.UTF_8)
                output.write(payload)
                output.flush()
                try {
                    Thread.sleep(1000)
                } catch (e: InterruptedException) {
                    Thread.currentThread().interrupt()
                    break
                }
            }
        } catch (_: IOException) {
        } finally {
            sseSockets.remove(socket)
        }
    }

    private fun parseBodyObject(body: String): JSONObject? {
        return try {
            if (body.isBlank()) JSONObject() else JSONObject(body)
        } catch (e: Exception) {
            null
        }
    }

    private fun sendApiRaw(
        output: BufferedOutputStream,
        json: String,
        contentType: String,
    ) {
        sendResponse(output, 200, contentType, json.toByteArray(Charsets.UTF_8), "no-store")
    }

    private fun sendApiResult(output: BufferedOutputStream, raw: String) {
        val obj = try {
            JSONObject(raw)
        } catch (e: Exception) {
            sendError(output, 500, raw.ifBlank { "respons tidak valid" })
            return
        }
        if (obj.has("ok") && !obj.optBoolean("ok", true)) {
            val detail = obj.optString("error", "permintaan gagal")
            sendError(output, 400, detail)
        } else {
            sendResponse(output, 200, JSON_UTF8, raw.toByteArray(Charsets.UTF_8), "no-store")
        }
    }

    private fun sendError(output: BufferedOutputStream, status: Int, detail: String) {
        val body = JSONObject().put("detail", detail).toString()
        sendResponse(
            output,
            status,
            JSON_UTF8,
            body.toByteArray(Charsets.UTF_8),
            "no-store",
        )
    }

    private fun sendResponse(
        output: BufferedOutputStream,
        status: Int,
        contentType: String,
        body: ByteArray,
        cacheControl: String?,
    ) {
        val reason = when (status) {
            200 -> "OK"
            400 -> "Bad Request"
            404 -> "Not Found"
            500 -> "Internal Server Error"
            else -> "Error"
        }
        val headers = buildString {
            append("HTTP/1.1 $status $reason\r\n")
            append("Content-Type: $contentType\r\n")
            append("Content-Length: ${body.size}\r\n")
            if (cacheControl != null) append("Cache-Control: $cacheControl\r\n")
            append("Connection: close\r\n")
            append("\r\n")
        }
        output.write(headers.toByteArray(Charsets.UTF_8))
        output.write(body)
        output.flush()
    }

    private fun readLine(input: BufferedInputStream): String? {
        val buffer = StringBuilder()
        while (true) {
            val value = input.read()
            if (value < 0) return if (buffer.isEmpty()) null else buffer.toString()
            if (value == '\n'.code) break
            if (value == '\r'.code) continue
            if (buffer.length < 16384) buffer.append(value.toChar())
        }
        return buffer.toString()
    }

    private fun readBody(input: BufferedInputStream, length: Int): String {
        if (length <= 0) return ""
        val capped = minOf(length, 2 * 1024 * 1024)
        val bytes = ByteArray(capped)
        var offset = 0
        while (offset < capped) {
            val read = input.read(bytes, offset, capped - offset)
            if (read < 0) break
            offset += read
        }
        return String(bytes, 0, offset, Charsets.UTF_8)
    }

    private fun contentTypeFor(path: String): String = when (path.substringAfterLast('.', "").lowercase()) {
        "html", "htm" -> "text/html; charset=utf-8"
        "js" -> "application/javascript; charset=utf-8"
        "css" -> "text/css; charset=utf-8"
        "svg" -> "image/svg+xml"
        "json" -> JSON_UTF8
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        "ico" -> "image/x-icon"
        "mp4", "m4v" -> "video/mp4"
        "ts" -> "video/mp2t"
        else -> "application/octet-stream"
    }

    companion object {
        private const val TAG = "ClipToolHttp"
        private const val JSON_UTF8 = "application/json; charset=utf-8"
    }
}
