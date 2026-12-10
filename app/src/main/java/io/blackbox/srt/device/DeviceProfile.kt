package io.blackbox.srt.device

import android.annotation.SuppressLint
import android.content.Context
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.os.Build

/**
 * Snapshot of hardware/ROM attributes used to match a [DeviceProfile].
 */
data class DeviceMatchContext(
    val manufacturer: String,
    val brand: String,
    val model: String,
    val device: String,
    val boardPlatform: String,
    val socModel: String,
    val sdkInt: Int,
    val romName: String,
    val romVersion: String
) {
    companion object {
        fun fromCurrentDevice(): DeviceMatchContext {
            val oplusRom = SystemPropertyReader.get("ro.build.version.oplusrom")
            val hyperOsVer = SystemPropertyReader.get("ro.mi.os.version.name")
            val miuiVer = SystemPropertyReader.get("ro.miui.ui.version.name")
            val (romName, romVersion) = resolveRomInfo(
                oplusRom = oplusRom,
                hyperOsVer = hyperOsVer,
                miuiVer = miuiVer,
                buildDisplay = Build.DISPLAY.orEmpty()
            )
            val socModel = SystemPropertyReader.get("ro.soc.model")
                .ifEmpty {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Build.SOC_MODEL else ""
                }
            val boardPlatform = SystemPropertyReader.get("ro.board.platform")
            return DeviceMatchContext(
                manufacturer = Build.MANUFACTURER.orEmpty(),
                brand = Build.BRAND.orEmpty(),
                model = Build.MODEL.orEmpty(),
                device = Build.DEVICE.orEmpty(),
                boardPlatform = boardPlatform,
                socModel = socModel,
                sdkInt = Build.VERSION.SDK_INT,
                romName = romName,
                romVersion = romVersion
            )
        }

        internal fun resolveRomInfo(
            oplusRom: String,
            hyperOsVer: String,
            miuiVer: String,
            buildDisplay: String
        ): Pair<String, String> {
            val romName = when {
                oplusRom.isNotEmpty() -> "ColorOS"
                hyperOsVer.isNotEmpty() -> "HyperOS"
                miuiVer.isNotEmpty() -> "MIUI"
                else -> "AOSP/Other"
            }
            val romVersion = oplusRom.ifEmpty {
                hyperOsVer.ifEmpty {
                    miuiVer.ifEmpty { buildDisplay }
                }
            }
            return romName to romVersion
        }
    }
}

object SystemPropertyReader {
    @SuppressLint("PrivateApi")
    fun get(key: String): String {
        return try {
            val clazz = Class.forName("android.os.SystemProperties")
            val method = clazz.getMethod("get", String::class.java, String::class.java)
            (method.invoke(null, key, "") as? String).orEmpty()
        } catch (_: Throwable) {
            ""
        }
    }
}

data class CameraPreferences(
    val preferredCameraId: String,
    val defaultZoomRatio: Float,
    val preferWideAngle: Boolean,
    val enableVideoStabilization: Boolean,
    val targetFps: Int,
    val preferredWidth: Int,
    val preferredHeight: Int
)

data class EncoderPreferences(
    val preferredMimeTypes: List<String>,
    val forbiddenMimeTypes: List<String>,
    val preferredBitrateBps: Int,
    val minBitrateBps: Int,
    val maxBitrateBps: Int,
    val keyFrameIntervalSec: Int,
    val enableIntraRefresh: Boolean
)

data class KeepAliveStepResult(
    val name: String,
    val success: Boolean,
    val detail: String
)

data class KeepAliveReport(
    val adapterId: String,
    val rootAvailable: Boolean,
    val steps: List<KeepAliveStepResult>,
    val timestampMillis: Long = System.currentTimeMillis()
) {
    val succeededCount: Int get() = steps.count { it.success }
}

/**
 * Pluggable root keep-alive strategy for a specific ROM/OEM.
 */
interface RootKeepAliveAdapter {
    val id: String
    suspend fun apply(context: Context, packageName: String, pid: Int): KeepAliveReport
    suspend fun verify(context: Context, packageName: String, pid: Int): KeepAliveReport
    suspend fun revert(context: Context, packageName: String): KeepAliveReport
}

/**
 * Pluggable device/ROM adaptation profile.
 * Forkers can implement this interface and register it in [DeviceProfileRegistry].
 */
interface DeviceProfile {
    val id: String
    val displayName: String
    val priority: Int
    fun matches(ctx: DeviceMatchContext): Boolean
    fun cameraPreferences(): CameraPreferences
    fun encoderPreferences(): EncoderPreferences
    fun rootKeepAliveAdapter(): RootKeepAliveAdapter
}

data class HardwareCodecInfo(
    val name: String,
    val mimeType: String,
    val isHardwareAccelerated: Boolean,
    val isVendor: Boolean
)

/**
 * Scans MediaCodecList for hardware-accelerated video encoders and guards against accidental
 * software fallback (such as AV1 software encoding on devices without HW AV1 encode).
 */
object HardwareCodecScanner {
    fun listVideoEncoders(): List<HardwareCodecInfo> {
        val list = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
        val results = mutableListOf<HardwareCodecInfo>()
        for (info in list) {
            if (!info.isEncoder) continue
            val isHw = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                info.isHardwareAccelerated
            } else {
                !isKnownSoftwareCodec(info.name)
            }
            val isVendor = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                info.isVendor
            } else {
                !info.name.startsWith("OMX.google.", ignoreCase = true)
            }
            for (mime in info.supportedTypes) {
                if (mime.startsWith("video/", ignoreCase = true)) {
                    results.add(
                        HardwareCodecInfo(
                            name = info.name,
                            mimeType = mime.lowercase(),
                            isHardwareAccelerated = isHw,
                            isVendor = isVendor
                        )
                    )
                }
            }
        }
        return results
    }

    fun hasHardwareEncoder(mimeType: String): Boolean {
        val target = mimeType.lowercase()
        return listVideoEncoders().any {
            it.mimeType == target && it.isHardwareAccelerated && !isKnownSoftwareCodec(it.name)
        }
    }

    /**
     * Resolves a safe hardware video encoder MIME type given user request and [EncoderPreferences].
     */
    fun selectHardwareMime(requestedMime: String, prefs: EncoderPreferences): String {
        val req = requestedMime.lowercase()
        if (req !in prefs.forbiddenMimeTypes && hasHardwareEncoder(req)) {
            return req
        }
        for (candidate in prefs.preferredMimeTypes) {
            val c = candidate.lowercase()
            if (c !in prefs.forbiddenMimeTypes && hasHardwareEncoder(c)) {
                return c
            }
        }
        return "video/avc"
    }

    private fun isKnownSoftwareCodec(name: String): Boolean {
        val lower = name.lowercase()
        return lower.startsWith("c2.android.") ||
            lower.startsWith("omx.google.") ||
            lower.contains(".sw.")
    }
}
