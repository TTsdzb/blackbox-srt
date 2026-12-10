package io.blackbox.srt.device.profiles

import io.blackbox.srt.device.CameraPreferences
import io.blackbox.srt.device.DeviceMatchContext
import io.blackbox.srt.device.DeviceProfile
import io.blackbox.srt.device.EncoderPreferences
import io.blackbox.srt.device.RootKeepAliveAdapter
import io.blackbox.srt.device.root.MiuiRootKeepAliveAdapter

/**
 * Tuned profile for Xiaomi Pad 6 Pro (`23046RP50C` / `liuqin`, Snapdragon 8+ Gen 1 / SM8475, MIUI 14 / HyperOS).
 * - Uses rear camera `"0"` at `1.0x` zoom (`zoomRatioRange=[1.0, 10.0]`, EIS `[0, 1]`, no 0.6x ultrawide).
 * - Prefers hardware HEVC (`c2.qti.hevc.encoder`) / AVC (`c2.qti.avc.encoder`), forbidding AV1 (no HW AV1 encoder).
 */
class XiaomiPad6ProProfile : DeviceProfile {
    override val id: String = "xiaomi_pad6pro_miui"
    override val displayName: String = "Xiaomi Pad 6 Pro (SM8475 / MIUI·HyperOS)"
    override val priority: Int = 100

    override fun matches(ctx: DeviceMatchContext): Boolean {
        val model = ctx.model.uppercase()
        val device = ctx.device.uppercase()
        val brand = ctx.brand.uppercase()
        val manufacturer = ctx.manufacturer.uppercase()
        val soc = ctx.socModel.uppercase()
        if (model == "23046RP50C" || device == "LIUQIN") return true
        val isXiaomi = brand == "XIAOMI" || manufacturer == "XIAOMI"
        val isMiuiOrHyperOs = ctx.romName.equals("MIUI", ignoreCase = true) ||
            ctx.romName.equals("HyperOS", ignoreCase = true) ||
            ctx.romName.equals("HyperOS/MIUI", ignoreCase = true)
        return isXiaomi && soc == "SM8475" && isMiuiOrHyperOs
    }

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
        // SM8475 has no hardware AV1 encoder; prevent falling back to CPU AV1 encoding
        forbiddenMimeTypes = listOf("video/av01"),
        preferredBitrateBps = 1_500_000,
        minBitrateBps = 400_000,
        maxBitrateBps = 3_000_000,
        keyFrameIntervalSec = 2,
        enableIntraRefresh = true
    )

    override fun rootKeepAliveAdapter(): RootKeepAliveAdapter = MiuiRootKeepAliveAdapter()
}
