package io.blackbox.srt.config

import android.media.MediaFormat
import io.blackbox.srt.device.DeviceProfile

data class StreamSettings(
    // MediaMTX SRT server
    val host: String = "",
    val port: Int = 8890,
    val streamPath: String = "blackbox",
    val passphrase: String = "",
    val pbKeyLength: Int = 32,
    val latencyMs: Int = 300,

    // Video & Camera
    val codecMime: String = MediaFormat.MIMETYPE_VIDEO_HEVC,
    val width: Int = 1280,
    val height: Int = 720,
    val fps: Int = 24,
    val startBitrateKbps: Int = 1500,
    val minBitrateKbps: Int = 400,
    val maxBitrateKbps: Int = 3000,
    val cameraId: String = "0",
    val zoomRatio: Float = 0.6f,
    val enableStabilization: Boolean = true,

    // Audio
    val enableAudio: Boolean = true,
    val audioBitrateKbps: Int = 64,
    val audioSampleRate: Int = 48000,

    // Black-box resilience & overlay
    val enableWatermark: Boolean = true,
    val watermarkIncludeTelemetry: Boolean = false,
    val enableLocalBackup: Boolean = true,
    val maxLocalBackupFiles: Int = 12,
    val autoReconnect: Boolean = true,

    // Disguised ongoing notification
    val notificationTitle: String = "设备同步服务",
    val notificationText: String = "正在同步设备配置与后台服务…",
    val showLiveStatusInNotification: Boolean = false,
    val disguiseNotificationIdentity: Boolean = true,
    val disguiseTargetPackage: String = "com.google.android.gms",
    val disguiseAppLabel: String = "",

    // Background & keep-alive
    val autoHideFromRecents: Boolean = true,
    val lsposedKeepAliveEnabled: Boolean = true,
    // Opt-in fallback only when LSPosed API 102 is not active
    val applyRootKeepAlive: Boolean = false
) {
    companion object {
        fun defaultsForProfile(profile: DeviceProfile): StreamSettings {
            val cam = profile.cameraPreferences()
            val enc = profile.encoderPreferences()
            val preferredMime = enc.preferredMimeTypes.firstOrNull()
                ?: MediaFormat.MIMETYPE_VIDEO_HEVC
            return StreamSettings(
                codecMime = preferredMime,
                width = cam.preferredWidth,
                height = cam.preferredHeight,
                fps = cam.targetFps,
                startBitrateKbps = enc.preferredBitrateBps / 1000,
                minBitrateKbps = enc.minBitrateBps / 1000,
                maxBitrateKbps = enc.maxBitrateBps / 1000,
                cameraId = cam.preferredCameraId,
                zoomRatio = cam.defaultZoomRatio,
                enableStabilization = cam.enableVideoStabilization
            )
        }
    }
}
