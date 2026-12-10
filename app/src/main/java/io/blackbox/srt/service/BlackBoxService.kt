package io.blackbox.srt.service

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import android.os.Build
import android.os.PowerManager
import android.os.Process
import android.util.Log
import android.view.Surface
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import io.blackbox.srt.BlackBoxApp
import io.blackbox.srt.config.StreamSettings
import io.blackbox.srt.overlay.LocationOverlayProvider
import io.blackbox.srt.overlay.LocationSnapshot
import io.blackbox.srt.overlay.LocationTracker
import io.blackbox.srt.overlay.TelemetryOverlayProvider
import io.blackbox.srt.overlay.TimestampOverlayProvider
import io.blackbox.srt.overlay.WatermarkBitmapRenderer
import io.blackbox.srt.stream.ReconnectController
import io.blackbox.srt.stream.StreamPackEngine
import io.blackbox.srt.stream.StreamPhase
import io.blackbox.srt.stream.StreamState
import io.blackbox.srt.xposed.XposedServiceBridge
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Long-lived Foreground Service hosting the headless Camera2 -> GL Watermark -> MediaCodec -> SRT
 * pipeline, zero-GMS location tracking, root keep-alive hardening, and automatic reconnects.
 */
class BlackBoxService : LifecycleService() {

    private val app: BlackBoxApp get() = application as BlackBoxApp

    private lateinit var locationTracker: LocationTracker
    private lateinit var bitmapRenderer: WatermarkBitmapRenderer
    private lateinit var streamEngine: StreamPackEngine
    private lateinit var reconnectController: ReconnectController

    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var startStopJob: Job? = null
    private var lastNotificationContent: Pair<String, String>? = null

    @Volatile
    private var userRequestedRunning = false

    override fun onCreate() {
        super.onCreate()
        locationTracker = LocationTracker(applicationContext)
        bitmapRenderer = WatermarkBitmapRenderer()
        reconnectController = ReconnectController(lifecycleScope)
        streamEngine = StreamPackEngine(
            context = applicationContext,
            deviceProfile = app.deviceProfile,
            bitmapRenderer = bitmapRenderer,
            onUnexpectedError = { err ->
                handleUnexpectedStreamDrop(err)
            }
        )

        registerServicePreviewBridge()
        lifecycleScope.launch {
            streamEngine.state.collect { st ->
                _streamState.value = st
                updateNotification(app.configRepository.settings.value, st)
            }
        }
        lifecycleScope.launch {
            locationTracker.location.collect { loc ->
                _locationState.value = loc
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        when (intent?.action) {
            ACTION_STOP -> {
                stopBlackBox()
                return START_NOT_STICKY
            }

            ACTION_UPDATE_NOTIFICATION -> {
                val settings = app.configRepository.settings.value
                XposedServiceBridge.syncNotificationDisguisePreference(
                    enabled = settings.disguiseNotificationIdentity,
                    targetPackage = settings.disguiseTargetPackage,
                    customLabel = settings.disguiseAppLabel
                )
                updateNotification(settings, _streamState.value, force = true)
                return if (userRequestedRunning) START_STICKY else START_NOT_STICKY
            }

            else -> {
                startBlackBox()
                return START_STICKY
            }
        }
    }

    private fun startBlackBox() {
        val settings = app.configRepository.settings.value
        promoteForeground(settings)

        if (userRequestedRunning && startStopJob?.isActive == true) {
            return
        }
        userRequestedRunning = true
        _isServiceRunning.value = true

        acquireWakeAndWifiLocks()
        registerNetworkMonitor()
        configureWatermarkProviders(settings)
        locationTracker.start()
        XposedServiceBridge.syncKeepAlivePreference(
            enabled = settings.lsposedKeepAliveEnabled,
            streamActive = true
        )
        XposedServiceBridge.syncNotificationDisguisePreference(
            enabled = settings.disguiseNotificationIdentity,
            targetPackage = settings.disguiseTargetPackage,
            customLabel = settings.disguiseAppLabel
        )

        startStopJob?.cancel()
        startStopJob = lifecycleScope.launch {
            if (settings.applyRootKeepAlive) {
                val report = app.deviceProfile.rootKeepAliveAdapter()
                    .apply(applicationContext, packageName, Process.myPid())
                app.updateKeepAliveReport(report)
            }
            val started = attemptStartEngine(settings)
            if (started) {
                reconnectController.markConnected()
            } else if (settings.autoReconnect && userRequestedRunning) {
                scheduleReconnectLoop(_streamState.value.lastError)
            }
        }
    }

    private fun stopBlackBox() {
        userRequestedRunning = false
        _isServiceRunning.value = false
        lastNotificationContent = null
        XposedServiceBridge.syncKeepAlivePreference(
            enabled = app.configRepository.settings.value.lsposedKeepAliveEnabled,
            streamActive = false
        )
        reconnectController.cancel()
        unregisterNetworkMonitor()
        locationTracker.stop()
        startStopJob?.cancel()
        startStopJob = lifecycleScope.launch {
            runCatching { streamEngine.stop() }
            releaseWakeAndWifiLocks()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun handleUnexpectedStreamDrop(err: Throwable) {
        if (!userRequestedRunning) return
        val settings = app.configRepository.settings.value
        if (!settings.autoReconnect) return
        Log.w(TAG, "Stream dropped unexpectedly, scheduling reconnect: ${err.message}")
        scheduleReconnectLoop(err.message)
    }

    private fun scheduleReconnectLoop(initialReason: String? = null) {
        reconnectController.scheduleReconnect(
            onWaiting = { attempt, delayMs ->
                Log.i(TAG, "Reconnect attempt #$attempt in ${delayMs}ms")
                streamEngine.updatePhaseForReconnect(attempt, initialReason)
            }
        ) {
            if (!userRequestedRunning) return@scheduleReconnect true
            attemptStartEngine(app.configRepository.settings.value)
        }
    }

    private suspend fun attemptStartEngine(settings: StreamSettings): Boolean {
        return try {
            configureWatermarkProviders(settings)
            streamEngine.start(settings)
            true
        } catch (t: Throwable) {
            Log.e(TAG, "attemptStartEngine failed", t)
            false
        }
    }

    private fun configureWatermarkProviders(settings: StreamSettings) {
        val providers = buildList {
            add(TimestampOverlayProvider())
            add(LocationOverlayProvider { locationTracker.location.value })
            if (settings.watermarkIncludeTelemetry) {
                add(
                    TelemetryOverlayProvider {
                        val st = _streamState.value
                        val kbps = st.currentBitrateBps / 1000
                        val codecTag = if (st.activeMimeType.contains("hevc", ignoreCase = true)) {
                            "HEVC"
                        } else {
                            "AVC"
                        }
                        "SRT ${kbps}kbps $codecTag ${settings.zoomRatio}x"
                    }
                )
            }
        }
        bitmapRenderer.setProviders(providers)
    }

    private fun promoteForeground(settings: StreamSettings) {
        lastNotificationContent = NotificationFactory.resolveTitleAndBody(settings, _streamState.value)
        val notification = NotificationFactory.build(this, settings, _streamState.value)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val fgsType = computeAllowedForegroundServiceTypes()
            if (fgsType != 0) {
                startForeground(NotificationFactory.NOTIFICATION_ID, notification, fgsType)
            } else {
                startForeground(NotificationFactory.NOTIFICATION_ID, notification)
            }
        } else {
            startForeground(NotificationFactory.NOTIFICATION_ID, notification)
        }
    }

    private fun computeAllowedForegroundServiceTypes(): Int {
        var mask = 0
        if (hasPermission(Manifest.permission.CAMERA)) {
            mask = mask or ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
        }
        if (hasPermission(Manifest.permission.RECORD_AUDIO)) {
            mask = mask or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        }
        if (hasPermission(Manifest.permission.ACCESS_FINE_LOCATION) ||
            hasPermission(Manifest.permission.ACCESS_COARSE_LOCATION)
        ) {
            mask = mask or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
        }
        return mask
    }

    private fun hasPermission(permission: String): Boolean =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    private fun updateNotification(
        settings: StreamSettings,
        state: StreamState,
        force: Boolean = false
    ) {
        if (!userRequestedRunning) return
        val content = NotificationFactory.resolveTitleAndBody(settings, state)
        if (!force && content == lastNotificationContent) return
        lastNotificationContent = content
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(
            NotificationFactory.NOTIFICATION_ID,
            NotificationFactory.build(this, settings, state)
        )
    }

    @SuppressLint("WakelockTimeout")
    private fun acquireWakeAndWifiLocks() {
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
        if (wakeLock == null && pm != null) {
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "BlackBoxSRT::StreamLock")
                .apply {
                    setReferenceCounted(false)
                    acquire()
                }
        }

        val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        if (wifiLock == null && wm != null) {
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                WifiManager.WIFI_MODE_FULL_LOW_LATENCY
            } else {
                @Suppress("DEPRECATION")
                WifiManager.WIFI_MODE_FULL_HIGH_PERF
            }
            wifiLock = wm.createWifiLock(mode, "BlackBoxSRT::WifiLock").apply {
                setReferenceCounted(false)
                acquire()
            }
        }
    }

    private fun releaseWakeAndWifiLocks() {
        runCatching {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        }
        wakeLock = null
        runCatching {
            if (wifiLock?.isHeld == true) wifiLock?.release()
        }
        wifiLock = null
    }

    private fun registerNetworkMonitor() {
        if (networkCallback != null) return
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        val req = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                if (!userRequestedRunning) return
                val phase = _streamState.value.phase
                if (phase == StreamPhase.RECONNECTING || phase == StreamPhase.ERROR) {
                    Log.i(TAG, "Network available; triggering immediate reconnect")
                    reconnectController.triggerImmediate(
                        onWaiting = { attempt, _ ->
                            streamEngine.updatePhaseForReconnect(attempt, "网络恢复，正在重连…")
                        }
                    ) {
                        if (!userRequestedRunning) return@triggerImmediate true
                        attemptStartEngine(app.configRepository.settings.value)
                    }
                }
            }
        }
        runCatching {
            cm.registerNetworkCallback(req, cb)
            networkCallback = cb
        }
    }

    private fun unregisterNetworkMonitor() {
        val cb = networkCallback ?: return
        networkCallback = null
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        runCatching { cm.unregisterNetworkCallback(cb) }
    }

    override fun onDestroy() {
        synchronized(previewBridgeLock) {
            if (activeInstance === this) {
                activeInstance = null
            }
        }
        userRequestedRunning = false
        _isServiceRunning.value = false
        XposedServiceBridge.syncKeepAlivePreference(
            enabled = app.configRepository.settings.value.lsposedKeepAliveEnabled,
            streamActive = false
        )
        reconnectController.cancel()
        unregisterNetworkMonitor()
        locationTracker.stop()
        streamEngine.release()
        bitmapRenderer.release()
        releaseWakeAndWifiLocks()
        super.onDestroy()
    }

    private fun registerServicePreviewBridge() {
        val (pendingSurface, pendingW, pendingH) = synchronized(previewBridgeLock) {
            activeInstance = this
            Triple(pendingPreviewSurface, pendingPreviewWidth, pendingPreviewHeight)
        }
        if (pendingSurface != null && pendingSurface.isValid) {
            streamEngine.attachPreviewSurface(pendingSurface, pendingW, pendingH)
        }
    }

    companion object {
        private const val TAG = "BlackBoxService"
        const val ACTION_START = "io.blackbox.srt.action.START"
        const val ACTION_STOP = "io.blackbox.srt.action.STOP"
        const val ACTION_UPDATE_NOTIFICATION = "io.blackbox.srt.action.UPDATE_NOTIFICATION"

        private val _isServiceRunning = MutableStateFlow(false)
        val isServiceRunning: StateFlow<Boolean> = _isServiceRunning.asStateFlow()

        private val _streamState = MutableStateFlow(StreamState())
        val streamState: StateFlow<StreamState> = _streamState.asStateFlow()

        private val _locationState = MutableStateFlow(LocationSnapshot())
        val locationState: StateFlow<LocationSnapshot> = _locationState.asStateFlow()

        private val previewBridgeLock = Any()
        private var activeInstance: BlackBoxService? = null
        private var pendingPreviewSurface: Surface? = null
        private var pendingPreviewWidth: Int = 0
        private var pendingPreviewHeight: Int = 0

        fun attachPreviewSurface(surface: Surface, width: Int, height: Int) {
            val instance = synchronized(previewBridgeLock) {
                pendingPreviewSurface = surface
                pendingPreviewWidth = width
                pendingPreviewHeight = height
                activeInstance
            }
            instance?.streamEngine?.attachPreviewSurface(surface, width, height)
        }

        fun updatePreviewSurfaceSize(surface: Surface, width: Int, height: Int) {
            val instance = synchronized(previewBridgeLock) {
                if (pendingPreviewSurface === surface) {
                    pendingPreviewWidth = width
                    pendingPreviewHeight = height
                }
                activeInstance
            }
            instance?.streamEngine?.updatePreviewSurfaceSize(surface, width, height)
        }

        fun detachPreviewSurface(surface: Surface) {
            val instance = synchronized(previewBridgeLock) {
                if (pendingPreviewSurface === surface) {
                    pendingPreviewSurface = null
                    pendingPreviewWidth = 0
                    pendingPreviewHeight = 0
                }
                activeInstance
            }
            instance?.streamEngine?.detachPreviewSurface(surface)
        }

        fun start(context: Context) {
            val intent = Intent(context, BlackBoxService::class.java).apply {
                action = ACTION_START
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, BlackBoxService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }

        fun refreshNotification(context: Context) {
            if (!_isServiceRunning.value) return
            val intent = Intent(context, BlackBoxService::class.java).apply {
                action = ACTION_UPDATE_NOTIFICATION
            }
            context.startService(intent)
        }
    }
}
