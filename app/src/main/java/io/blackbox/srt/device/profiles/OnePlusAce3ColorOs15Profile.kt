package io.blackbox.srt.device.profiles

import io.blackbox.srt.device.CameraPreferences
import io.blackbox.srt.device.DeviceMatchContext
import io.blackbox.srt.device.DeviceProfile
import io.blackbox.srt.device.EncoderPreferences
import io.blackbox.srt.device.RootKeepAliveAdapter
import io.blackbox.srt.device.root.ColorOsRootKeepAliveAdapter

/**
 * Tuned profile for OnePlus Ace 3 (PJE110 / OP5CF9L1, Snapdragon 8 Gen 2 / SM8550, ColorOS 15).
 * - Uses logical rear camera "0" with 0.6x zoom ratio (seamless wide-angle for blind carry).
 * - Prefers hardware HEVC (`c2.qti.hevc.encoder`) with intra-refresh, forbidding AV1 (decode-only on SM8550).
 */
class OnePlusAce3ColorOs15Profile : DeviceProfile {
    override val id: String = "oneplus_ace3_coloros15"
    override val displayName: String = "OnePlus Ace 3 (SM8550 / ColorOS)"
    override val priority: Int = 100

    override fun matches(ctx: DeviceMatchContext): Boolean {
        val model = ctx.model.uppercase()
        val device = ctx.device.uppercase()
        val brand = ctx.brand.uppercase()
        val soc = ctx.socModel.uppercase()
        if (model == "PJE110" || device == "OP5CF9L1") return true
        return brand == "ONEPLUS" && soc == "SM8550" && ctx.romName.equals("ColorOS", ignoreCase = true)
    }

    override fun cameraPreferences(): CameraPreferences = CameraPreferences(
        preferredCameraId = "0",
        defaultZoomRatio = 0.6f,
        preferWideAngle = true,
        enableVideoStabilization = true,
        targetFps = 24,
        preferredWidth = 1280,
        preferredHeight = 720
    )

    override fun encoderPreferences(): EncoderPreferences = EncoderPreferences(
        preferredMimeTypes = listOf("video/hevc", "video/avc"),
        // SM8550 has hardware AV1 decode only; prevent falling back to CPU AV1 encoding
        forbiddenMimeTypes = listOf("video/av01"),
        preferredBitrateBps = 1_500_000,
        minBitrateBps = 400_000,
        maxBitrateBps = 3_000_000,
        keyFrameIntervalSec = 2,
        enableIntraRefresh = true
    )

    override fun rootKeepAliveAdapter(): RootKeepAliveAdapter = ColorOsRootKeepAliveAdapter()
}
