package io.github.mahansa.cliptool

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.util.Log
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.Toast
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import org.json.JSONObject

/**
 * WebView shell hosting the shared `static/` dashboard served by
 * [ClipToolService]'s localhost HTTP server.  Handles the YouTube share
 * intent, runtime permissions and the native settings entry point.
 */
class MainActivity : Activity() {

    private lateinit var webView: WebView
    private var service: ClipToolService? = null
    private var bound = false
    private var loadedPort = -1
    private var pendingSharedUrl: String? = null
    private var pendingFolderPath: String? = null
    @Volatile private var uiLanguage: String = "en"

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            val localBinder = binder as? ClipToolService.LocalBinder ?: return
            val svc = localBinder.service
            service = svc
            svc.whenReady { port ->
                runOnUiThread { loadDashboard(port) }
            }
            handleFolderPathIntent(intent)
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            service = null
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        uiLanguage = getSharedPreferences("cliptool_ui", MODE_PRIVATE)
            .getString("language", "en")
            .let { if (it == "id") "id" else "en" }
        setContentView(R.layout.activity_main)
        setupEdgeToEdge()
        setupWebView()
        requestRuntimePermissions()
        pendingSharedUrl = extractSharedUrl(intent)
        pendingFolderPath = intent.getStringExtra(MediaStoreHelper.EXTRA_SHOW_FOLDER_PATH)
        startAndBindService()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val shared = extractSharedUrl(intent)
        if (!shared.isNullOrBlank()) {
            if (loadedPort > 0) {
                deliverSharedUrl(shared)
            } else {
                pendingSharedUrl = shared
            }
        }
        val folderPath = intent.getStringExtra(MediaStoreHelper.EXTRA_SHOW_FOLDER_PATH)
        if (!folderPath.isNullOrBlank()) {
            pendingFolderPath = folderPath
            handleFolderPathIntent(intent)
        }
    }

    override fun onDestroy() {
        if (bound) {
            try {
                unbindService(serviceConnection)
            } catch (_: Throwable) {
            }
            bound = false
        }
        super.onDestroy()
    }

    private fun setupEdgeToEdge() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val root = findViewById<FrameLayout>(R.id.root)
        val initialLeft = root.paddingLeft
        val initialTop = root.paddingTop
        val initialRight = root.paddingRight
        val initialBottom = root.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime()
            )
            view.setPadding(
                initialLeft + bars.left,
                initialTop + bars.top,
                initialRight + bars.right,
                initialBottom + bars.bottom,
            )
            insets
        }
        WindowInsetsControllerCompat(window, root).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebView() {
        webView = findViewById(R.id.webview)
        webView.setBackgroundColor(android.graphics.Color.parseColor("#0D0F12"))
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            allowFileAccess = false
            allowContentAccess = false
            cacheMode = WebSettings.LOAD_DEFAULT
        }
        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?,
            ): Boolean {
                val uri = request?.url ?: return false
                val host = uri.host ?: ""
                if (host == "127.0.0.1" || host == "localhost") {
                    return false
                }
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, uri))
                } catch (_: Throwable) {
                }
                return true
            }
        }
        webView.webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean {
                if (consoleMessage != null) {
                    Log.d(
                        "ClipToolWebView",
                        "${consoleMessage.message()} (${consoleMessage.sourceId()}:${consoleMessage.lineNumber()})",
                    )
                }
                return true
            }
        }
        webView.addJavascriptInterface(JsBridge(), "ClipToolAndroid")
    }

    private inner class JsBridge {
        @JavascriptInterface
        fun openSettings() {
            runOnUiThread { openSettingsDialog() }
        }

        @JavascriptInterface
        fun setLanguage(language: String?) {
            uiLanguage = if (language == "id") "id" else "en"
            getSharedPreferences("cliptool_ui", MODE_PRIVATE)
                .edit()
                .putString("language", uiLanguage)
                .apply()
        }
    }

    private fun openSettingsDialog() {
        val bridge = service?.bridge
        if (bridge == null || !bridge.isReady) {
            Toast.makeText(this, UiStrings.text("device_not_ready", uiLanguage), Toast.LENGTH_SHORT).show()
            return
        }
        SettingsDialog.show(this, bridge, uiLanguage)
    }

    private fun startAndBindService() {
        val intent = Intent(this, ClipToolService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent)
        } else {
            startService(intent)
        }
        try {
            bound = bindService(intent, serviceConnection, Context.BIND_AUTO_CREATE)
        } catch (t: Throwable) {
            Log.e(TAG, "bindService failed", t)
        }
    }

    private fun loadDashboard(port: Int) {
        if (loadedPort == port && webView.url != null) return
        loadedPort = port
        val builder = Uri.Builder()
            .scheme("http")
            .encodedAuthority("127.0.0.1:$port")
            .path("/")
        val shared = pendingSharedUrl
        if (!shared.isNullOrBlank()) {
            builder.appendQueryParameter("share", shared)
            pendingSharedUrl = null
        }
        webView.loadUrl(builder.build().toString())
    }

    private fun deliverSharedUrl(url: String) {
        val quoted = JSONObject.quote(url)
        webView.evaluateJavascript(
            "(function(u){if(window.setSharedUrl){window.setSharedUrl(u);}" +
                "else{window.__clipToolSharedUrl=u;}})($quoted);",
            null,
        )
    }

    private fun handleFolderPathIntent(intent: Intent?) {
        val path = intent?.getStringExtra(MediaStoreHelper.EXTRA_SHOW_FOLDER_PATH)
            ?: pendingFolderPath
        if (path.isNullOrBlank()) return
        pendingFolderPath = null
        intent?.removeExtra(MediaStoreHelper.EXTRA_SHOW_FOLDER_PATH)
        showFolderPathDialog(path)
    }

    private fun showFolderPathDialog(folderPath: String) {
        AlertDialog.Builder(this)
            .setTitle(UiStrings.text("clips_location_title", uiLanguage))
            .setMessage(String.format(UiStrings.text("folder_fallback", uiLanguage), folderPath))
            .setPositiveButton(UiStrings.text("copy_path", uiLanguage)) { _, _ ->
                MediaStoreHelper.copyPathToClipboard(this, folderPath)
                Toast.makeText(
                    this,
                    String.format(UiStrings.text("path_copied", uiLanguage), folderPath),
                    Toast.LENGTH_SHORT,
                ).show()
            }
            .setNegativeButton(UiStrings.text("close", uiLanguage), null)
            .show()
    }

    private fun requestRuntimePermissions() {
        val permissions = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            permissions.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
            permissions.add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            permissions.add(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
        val missing = permissions.filter {
            checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            requestPermissions(missing.toTypedArray(), REQUEST_PERMISSIONS)
        }
    }

    private fun extractSharedUrl(intent: Intent?): String? {
        if (intent == null) return null
        val raw = when {
            intent.action == Intent.ACTION_SEND -> {
                val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
                val subject = intent.getStringExtra(Intent.EXTRA_SUBJECT) ?: ""
                text?.takeIf { it.isNotBlank() } ?: subject
            }
            intent.action == Intent.ACTION_VIEW -> intent.dataString
            else -> null
        } ?: return null
        return extractUrlFromText(raw)
    }

    companion object {
        private const val TAG = "ClipToolMain"
        private const val REQUEST_PERMISSIONS = 1001
        private val YOUTUBE_URL = Regex(
            "https?://(?:www\\.|m\\.)?(?:youtube\\.com|youtu\\.be)/\\S+",
            RegexOption.IGNORE_CASE,
        )
        private val ANY_URL = Regex("https?://\\S+", RegexOption.IGNORE_CASE)

        fun extractUrlFromText(text: String?): String? {
            if (text.isNullOrBlank()) return null
            val match = YOUTUBE_URL.find(text) ?: ANY_URL.find(text)
            return if (match != null) {
                match.value.trimEnd(')', ']', ',', '.', ';')
            } else {
                text.trim().takeIf { it.isNotBlank() }
            }
        }
    }
}
