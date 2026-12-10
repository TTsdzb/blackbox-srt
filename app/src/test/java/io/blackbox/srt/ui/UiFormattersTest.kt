package io.blackbox.srt.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class UiFormattersTest {

    @Test
    fun formatElapsedTimerHandlesZeroAndHours() {
        assertEquals("00:00:00", UiFormatters.formatElapsedTimer(0L, 5000L))
        assertEquals("00:00:00", UiFormatters.formatElapsedTimer(5000L, 4000L))
        assertEquals("00:01:05", UiFormatters.formatElapsedTimer(1000L, 66_000L))
        assertEquals("02:03:04", UiFormatters.formatElapsedTimer(10_000L, 10_000L + 7384_000L))
    }

    @Test
    fun formatBitrateScalesBetweenKbpsAndMbps() {
        assertEquals("0 kbps", UiFormatters.formatBitrate(0))
        assertEquals("750 kbps", UiFormatters.formatBitrate(750_000))
        assertEquals("2.5 Mbps", UiFormatters.formatBitrate(2_500_000))
    }

    @Test
    fun cycleLensOptionRespectsWideAngleSupport() {
        // Device with ultrawide cycles 0.6x -> 1.0x -> front -> 0.6x
        assertEquals("0" to 1.0f, UiFormatters.cycleLensOption("0", 0.6f, supportsWideAngle = true))
        assertEquals("1" to 1.0f, UiFormatters.cycleLensOption("0", 1.0f, supportsWideAngle = true))
        assertEquals("0" to 0.6f, UiFormatters.cycleLensOption("1", 1.0f, supportsWideAngle = true))

        // Device without ultrawide toggles strictly between back 1.0x and front
        assertEquals("1" to 1.0f, UiFormatters.cycleLensOption("0", 1.0f, supportsWideAngle = false))
        assertEquals("0" to 1.0f, UiFormatters.cycleLensOption("1", 1.0f, supportsWideAngle = false))
    }

    @Test
    fun lensLabelFormatsCleanly() {
        assertEquals("0.6x 超广角", UiFormatters.lensLabel("0", 0.6f, supportsWideAngle = true))
        assertEquals("1.0x 主摄", UiFormatters.lensLabel("0", 0.6f, supportsWideAngle = false))
        assertEquals("1.0x 主摄", UiFormatters.lensLabel("0", 1.0f, supportsWideAngle = true))
        assertEquals("前置", UiFormatters.lensLabel("1", 1.0f, supportsWideAngle = true))
    }

    @Test
    fun disguiseDisplayAndGlyphFallbackWorks() {
        assertEquals("Google Play 服务", UiFormatters.disguiseDisplayName("com.google.android.gms", ""))
        assertEquals("自定义名称", UiFormatters.disguiseDisplayName("com.google.android.gms", " 自定义名称 "))
        assertEquals("系统界面", UiFormatters.disguiseDisplayName("com.android.systemui", ""))
        assertEquals("G", UiFormatters.disguiseAvatarGlyph("com.google.android.gms"))
        assertEquals("S", UiFormatters.disguiseAvatarGlyph("com.android.systemui"))
        assertEquals("W", UiFormatters.disguiseAvatarGlyph("com.example.weather"))
    }

    @Test
    fun guardBannerAndDeviceBadgeSummarizeAccurately() {
        assertEquals(
            "守护：LSPosed 已激活 · 电池不受限",
            UiFormatters.guardBannerSummary(
                xposedConnected = true,
                rootAvailable = true,
                notificationsAllowed = true,
                batteryUnrestricted = true
            )
        )
        assertEquals(
            "守护：Root 已就绪 · 建议关闭电池限制",
            UiFormatters.guardBannerSummary(
                xposedConnected = false,
                rootAvailable = true,
                notificationsAllowed = true,
                batteryUnrestricted = false
            )
        )
        assertEquals("Pad 6 Pro", UiFormatters.shortDeviceBadge("Xiaomi", "23046RP50C"))
        assertEquals("Ace 3", UiFormatters.shortDeviceBadge("OnePlus", "PJD110"))
    }
}
