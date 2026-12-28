package io.github.mahansa.cliptool

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

/**
 * Foreground service that keeps Python/Chaquopy, FFmpegKit and the local HTTP
 * server alive while the app is backgrounded or the screen is off.
 */
class ClipToolService : Service() {

    fun interface ReadyListener {
        fun onServiceReady(port: Int)
    }

    inner class LocalBinder : Binder() {
        val service: ClipToolService
            get() = this@ClipToolService
    }

    private val binder = LocalBinder()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val initExecutor = Executors.newSingleThreadExecutor()
    private var pollExecutor: ScheduledExecutorService? = null

    @Volatile
    var bridge: PythonBridge? = null
        private set

    @Volatile
    private var server: LocalHttpServer? = null

    private val readyLock = Any()
    private var readyPort = -1
    private val pendingReady = mutableListOf<ReadyListener>()

    @Volatile
    private var lastStatus = "idle"
    @Volatile
    private var lastNotificationText = ""

    private var wakeLock: PowerManager.WakeLock? = null
    @Volatile
    private var destroyed = false

    override fun onCreate() {
        super.onCreate()
        createChannels()
        startForegroundCompat(buildStatusNotification(uiText("service_preparing")))
        initExecutor.execute { initializeRuntime() }
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            initExecutor.execute {
                try {
                    bridge?.stop()
                } catch (t: Throwable) {
                    Log.w(TAG, "stop action failed", t)
                }
            }
        }
        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (lastStatus !in ACTIVE_STATUSES) {
            stopSelf()
        }
        super.onTaskRemoved(rootIntent)
    }

    // Android 14/15 enforce time limits for long-running foreground service
    // types. Stop gracefully instead of letting the system ANR the app.
    override fun onTimeout(startId: Int, fgsType: Int) {
        handleForegroundTimeout()
    }

    override fun onTimeout(startId: Int) {
        handleForegroundTimeout()
    }

    private fun handleForegroundTimeout() {
        if (destroyed) return
        Log.w(TAG, "foreground service timeout; stopping monitor")
        val pythonBridge = bridge
        if (pythonBridge != null) {
            try {
                initExecutor.execute {
                    try {
                        pythonBridge.stop()
                    } catch (_: Throwable) {
                    }
                }
            } catch (_: Throwable) {
            }
        }
        updateForegroundNotification(
            uiText("service_timeout"),
            "error",
        )
        try {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        } catch (_: Throwable) {
        }
        stopSelf()
    }

    override fun onDestroy() {
        destroyed = true
        pollExecutor?.shutdownNow()
        initExecutor.shutdownNow()
        releaseWakeLock()
        server?.stop()
        super.onDestroy()
    }

    fun whenReady(listener: ReadyListener) {
        val current: Int
        synchronized(readyLock) {
            current = readyPort
            if (current <= 0) pendingReady.add(listener)
        }
        if (current > 0) {
            mainHandler.post { listener.onServiceReady(current) }
        }
    }

    private fun initializeRuntime() {
        try {
            val pythonBridge = PythonBridge(applicationContext)
            pythonBridge.initialize()
            if (destroyed) return
            bridge = pythonBridge
            val httpServer = LocalHttpServer(applicationContext, pythonBridge, 8765)
            val port = httpServer.start()
            if (destroyed) {
                httpServer.stop()
                return
            }
            server = httpServer
            val listeners: List<ReadyListener>
            synchronized(readyLock) {
                readyPort = port
                listeners = pendingReady.toList()
                pendingReady.clear()
            }
            mainHandler.post {
                for (listener in listeners) {
                    try {
                        listener.onServiceReady(port)
                    } catch (t: Throwable) {
                        Log.w(TAG, "ready listener failed", t)
                    }
                }
            }
            startPolling()
        } catch (t: Throwable) {
            Log.e(TAG, "runtime init failed", t)
            updateForegroundNotification(
                String.format(
                    Locale.US,
                    uiText("service_start_error"),
                    t.message ?: t.javaClass.simpleName,
                ),
                "error",
            )
        }
    }

    private fun startPolling() {
        val executor = Executors.newSingleThreadScheduledExecutor { runnable ->
            Thread(runnable, "ClipToolStatePoll").apply { isDaemon = true }
        }
        pollExecutor = executor
        executor.scheduleWithFixedDelay(
            { pollStateOnce() },
            500,
            1000,
            TimeUnit.MILLISECONDS,
        )
    }

    private fun pollStateOnce() {
        if (destroyed) return
        val pythonBridge = bridge ?: return
        if (!pythonBridge.isReady) return
        try {
            val state = JSONObject(pythonBridge.getState())
            val status = state.optString("status", "idle")
            val rate = state.optDouble("rate", 0.0)
            val clips = state.optJSONArray("clips")?.length() ?: 0
            val error = state.optString("error", "")
            val text = when (status) {
                "starting" -> uiText("service_connecting")
                "live" -> String.format(Locale.US, uiText("service_live"), rate, clips)
                "vod" -> String.format(Locale.US, uiText("service_replay_processing"), clips)
                "done" -> String.format(Locale.US, uiText("service_replay_done"), clips)
                "error" -> String.format(
                    Locale.US,
                    uiText("service_error"),
                    error.ifBlank { if (uiLanguage() == "en") "an error occurred" else "terjadi kesalahan" },
                )
                else -> uiText("service_ready")
            }
            lastStatus = status
            val active = status in ACTIVE_STATUSES
            setWakeLock(active)
            updateForegroundNotification(text, status)
        } catch (t: Throwable) {
            Log.w(TAG, "state poll failed", t)
        }
    }

    private fun uiLanguage(): String =
        if (getSharedPreferences("cliptool_ui", MODE_PRIVATE).getString("language", "en") == "id") "id" else "en"

    private fun uiText(key: String): String = UiStrings.text(key, uiLanguage())

    private fun updateForegroundNotification(text: String, status: String) {
        if (text == lastNotificationText) return
        val notification = buildStatusNotification(text, status)
        try {
            NotificationManagerCompat.from(this).notify(NOTIFICATION_ID, notification)
            lastNotificationText = text
        } catch (t: Throwable) {
            Log.w(TAG, "cannot update notification", t)
        }
    }

    private fun buildStatusNotification(
        text: String,
        status: String = "idle",
    ): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val contentPending = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = NotificationCompat.Builder(this, CHANNEL_STATUS)
            .setSmallIcon(R.drawable.ic_stat_cliptool)
            .setContentTitle("ClipTool")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(contentPending)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
        if (status in ACTIVE_STATUSES) {
            val stopIntent = Intent(this, ClipToolService::class.java).setAction(ACTION_STOP)
            val stopPending = PendingIntent.getService(
                this,
                1,
                stopIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            builder.addAction(0, uiText("stop"), stopPending)
        }
        return builder.build()
    }

    private fun startForegroundCompat(notification: Notification) {
        val type = foregroundType()
        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
        } catch (t: Throwable) {
            Log.e(TAG, "startForeground failed", t)
        }
    }

    private fun foregroundType(): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING or
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        } else {
            0
        }
    }

    private fun createChannels() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = manager.getNotificationChannel(CHANNEL_STATUS)
            ?: NotificationChannel(
                CHANNEL_STATUS,
                uiText("notification_channel"),
                NotificationManager.IMPORTANCE_LOW,
            )
        channel.name = uiText("notification_channel")
        channel.description = uiText("notification_description")
        channel.setShowBadge(false)
        manager.createNotificationChannel(channel)
        MediaStoreHelper.ensureClipChannel(this)
    }

    private fun setWakeLock(active: Boolean) {
        try {
            if (active) {
                if (wakeLock == null) {
                    val powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
                    wakeLock = powerManager.newWakeLock(
                        PowerManager.PARTIAL_WAKE_LOCK,
                        "ClipTool:liveRecording",
                    ).apply {
                        setReferenceCounted(false)
                    }
                }
                val lock = wakeLock
                if (lock != null && !lock.isHeld) {
                    lock.acquire(6 * 60 * 60 * 1000L)
                }
            } else {
                releaseWakeLock()
            }
        } catch (t: Throwable) {
            Log.w(TAG, "wake lock update failed", t)
        }
    }

    private fun releaseWakeLock() {
        try {
            val lock = wakeLock
            if (lock != null && lock.isHeld) {
                lock.release()
            }
        } catch (_: Throwable) {
        }
    }

    companion object {
        private const val TAG = "ClipToolService"
        const val CHANNEL_STATUS = "cliptool_status"
        const val NOTIFICATION_ID = 4201
        const val ACTION_STOP = "io.github.mahansa.cliptool.action.STOP"
        private val ACTIVE_STATUSES = setOf("starting", "live", "vod")
    }
}
