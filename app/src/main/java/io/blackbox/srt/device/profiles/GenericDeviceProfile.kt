package io.blackbox.srt.device.profiles

import io.blackbox.srt.device.CameraPreferences
import io.blackbox.srt.device.DeviceMatchContext
import io.blackbox.srt.device.DeviceProfile
import io.blackbox.srt.device.EncoderPreferences
import io.blackbox.srt.device.RootKeepAliveAdapter
import io.blackbox.srt.device.root.GenericRootKeepAliveAdapter

/**
 * Fallback profile matching any Android device.
 */
class GenericDeviceProfile : DeviceProfile {
    override val id: String = "generic_android"
    override val displayName: String = "Generic Android Device"
    override val priority: Int = 0

    override fun matches(ctx: DeviceMatchContext): Boolean = true

    override fun cameraPreferences(): CameraPreferences = CameraPreferences(
        preferredCameraId = "0",
        defaultZoomRatio = 1.0f,
        preferWideAngle = false,
        enableVideoStabilization = true,
        targetFps = 24,
        preferredWidth = 1280,
        preferredHeight = 720
    )

    override fun encoderPreferences(): EncoderPreferences = EncoderPreferences(
        preferredMimeTypes = listOf("video/hevc", "video/avc"),
        forbiddenMimeTypes = listOf("video/av01"),
        preferredBitrateBps = 1_500_000,
        minBitrateBps = 400_000,
        maxBitrateBps = 3_000_000,
        keyFrameIntervalSec = 2,
        enableIntraRefresh = true
    )

    override fun rootKeepAliveAdapter(): RootKeepAliveAdapter = GenericRootKeepAliveAdapter()
}
