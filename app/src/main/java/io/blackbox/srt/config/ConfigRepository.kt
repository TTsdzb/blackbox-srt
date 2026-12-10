package io.blackbox.srt.config

import android.content.Context
import android.content.SharedPreferences
import io.blackbox.srt.device.DeviceProfile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Persists [StreamSettings] in SharedPreferences with profile-aware defaults.
 */
class ConfigRepository(
    context: Context,
    private val defaultProfile: DeviceProfile
) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _settings = MutableStateFlow(load())
    val settings: StateFlow<StreamSettings> = _settings.asStateFlow()

    fun update(transform: (StreamSettings) -> StreamSettings) {
        val next = transform(_settings.value)
        save(next)
        _settings.value = next
    }

    fun replace(newSettings: StreamSettings) {
        save(newSettings)
        _settings.value = newSettings
    }

    private fun load(): StreamSettings {
        val base = StreamSettings.defaultsForProfile(defaultProfile)
        return StreamSettings(
            host = prefs.getString("host", base.host) ?: base.host,
            port = prefs.getInt("port", base.port),
            streamPath = prefs.getString("streamPath", base.streamPath) ?: base.streamPath,
            passphrase = prefs.getString("passphrase", base.passphrase) ?: base.passphrase,
            pbKeyLength = prefs.getInt("pbKeyLength", base.pbKeyLength),
            latencyMs = prefs.getInt("latencyMs", base.latencyMs),
            codecMime = prefs.getString("codecMime", base.codecMime) ?: base.codecMime,
            width = prefs.getInt("width", base.width),
            height = prefs.getInt("height", base.height),
            fps = prefs.getInt("fps", base.fps),
            startBitrateKbps = prefs.getInt("startBitrateKbps", base.startBitrateKbps),
            minBitrateKbps = prefs.getInt("minBitrateKbps", base.minBitrateKbps),
            maxBitrateKbps = prefs.getInt("maxBitrateKbps", base.maxBitrateKbps),
            cameraId = prefs.getString("cameraId", base.cameraId) ?: base.cameraId,
            zoomRatio = prefs.getFloat("zoomRatio", base.zoomRatio),
            enableStabilization = prefs.getBoolean("enableStabilization", base.enableStabilization),
            enableAudio = prefs.getBoolean("enableAudio", base.enableAudio),
            audioBitrateKbps = prefs.getInt("audioBitrateKbps", base.audioBitrateKbps),
            audioSampleRate = prefs.getInt("audioSampleRate", base.audioSampleRate),
            enableWatermark = prefs.getBoolean("enableWatermark", base.enableWatermark),
            watermarkIncludeTelemetry = prefs.getBoolean(
                "watermarkIncludeTelemetry",
                base.watermarkIncludeTelemetry
            ),
            enableLocalBackup = prefs.getBoolean("enableLocalBackup", base.enableLocalBackup),
            maxLocalBackupFiles = prefs.getInt("maxLocalBackupFiles", base.maxLocalBackupFiles),
            autoReconnect = prefs.getBoolean("autoReconnect", base.autoReconnect),
            notificationTitle = prefs.getString("notificationTitle", base.notificationTitle)
                ?: base.notificationTitle,
            notificationText = prefs.getString("notificationText", base.notificationText)
                ?: base.notificationText,
            showLiveStatusInNotification = prefs.getBoolean(
                "showLiveStatusInNotification",
                base.showLiveStatusInNotification
            ),
            disguiseNotificationIdentity = prefs.getBoolean(
                "disguiseNotificationIdentity",
                base.disguiseNotificationIdentity
            ),
            disguiseTargetPackage = prefs.getString(
                "disguiseTargetPackage",
                base.disguiseTargetPackage
            ) ?: base.disguiseTargetPackage,
            disguiseAppLabel = prefs.getString(
                "disguiseAppLabel",
                base.disguiseAppLabel
            ) ?: base.disguiseAppLabel,
            autoHideFromRecents = prefs.getBoolean("autoHideFromRecents", base.autoHideFromRecents),
            lsposedKeepAliveEnabled = prefs.getBoolean(
                "lsposedKeepAliveEnabled",
                base.lsposedKeepAliveEnabled
            ),
            applyRootKeepAlive = prefs.getBoolean("applyRootKeepAlive", base.applyRootKeepAlive)
        )
    }

    private fun save(s: StreamSettings) {
        prefs.edit()
            .putString("host", s.host)
            .putInt("port", s.port)
            .putString("streamPath", s.streamPath)
            .putString("passphrase", s.passphrase)
            .putInt("pbKeyLength", s.pbKeyLength)
            .putInt("latencyMs", s.latencyMs)
            .putString("codecMime", s.codecMime)
            .putInt("width", s.width)
            .putInt("height", s.height)
            .putInt("fps", s.fps)
            .putInt("startBitrateKbps", s.startBitrateKbps)
            .putInt("minBitrateKbps", s.minBitrateKbps)
            .putInt("maxBitrateKbps", s.maxBitrateKbps)
            .putString("cameraId", s.cameraId)
            .putFloat("zoomRatio", s.zoomRatio)
            .putBoolean("enableStabilization", s.enableStabilization)
            .putBoolean("enableAudio", s.enableAudio)
            .putInt("audioBitrateKbps", s.audioBitrateKbps)
            .putInt("audioSampleRate", s.audioSampleRate)
            .putBoolean("enableWatermark", s.enableWatermark)
            .putBoolean("watermarkIncludeTelemetry", s.watermarkIncludeTelemetry)
            .putBoolean("enableLocalBackup", s.enableLocalBackup)
            .putInt("maxLocalBackupFiles", s.maxLocalBackupFiles)
            .putBoolean("autoReconnect", s.autoReconnect)
            .putString("notificationTitle", s.notificationTitle)
            .putString("notificationText", s.notificationText)
            .putBoolean("showLiveStatusInNotification", s.showLiveStatusInNotification)
            .putBoolean("disguiseNotificationIdentity", s.disguiseNotificationIdentity)
            .putString("disguiseTargetPackage", s.disguiseTargetPackage)
            .putString("disguiseAppLabel", s.disguiseAppLabel)
            .putBoolean("autoHideFromRecents", s.autoHideFromRecents)
            .putBoolean("lsposedKeepAliveEnabled", s.lsposedKeepAliveEnabled)
            .putBoolean("applyRootKeepAlive", s.applyRootKeepAlive)
            .apply()
    }

    companion object {
        private const val PREFS_NAME = "blackbox_srt_config"
    }
}
