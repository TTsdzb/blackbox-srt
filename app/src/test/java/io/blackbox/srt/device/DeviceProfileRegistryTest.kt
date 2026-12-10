package io.blackbox.srt.device

import io.blackbox.srt.device.profiles.OnePlusAce3ColorOs15Profile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class DeviceProfileRegistryTest {

    @Before
    fun setup() {
        DeviceProfileRegistry.registerDefaults()
    }

    @Test
    fun `resolves OnePlus Ace 3 profile for PJE110`() {
        val ctx = DeviceMatchContext(
            manufacturer = "OnePlus",
            brand = "OnePlus",
            model = "PJE110",
            device = "OP5CF9L1",
            boardPlatform = "kalama",
            socModel = "SM8550",
            sdkInt = 35,
            romName = "ColorOS",
            romVersion = "V15.0.2"
        )

        val profile = DeviceProfileRegistry.resolve(ctx)
        assertEquals("oneplus_ace3_coloros15", profile.id)
        assertEquals(0.6f, profile.cameraPreferences().defaultZoomRatio, 0.001f)
        assertTrue("video/av01" in profile.encoderPreferences().forbiddenMimeTypes)
        assertEquals("coloros15_root", profile.rootKeepAliveAdapter().id)
    }

    @Test
    fun `resolves Xiaomi Pad 6 Pro profile for 23046RP50C on MIUI 14`() {
        val ctx = DeviceMatchContext(
            manufacturer = "Xiaomi",
            brand = "Xiaomi",
            model = "23046RP50C",
            device = "liuqin",
            boardPlatform = "taro",
            socModel = "SM8475",
            sdkInt = 33,
            romName = "MIUI",
            romVersion = "V140"
        )

        val profile = DeviceProfileRegistry.resolve(ctx)
        assertEquals("xiaomi_pad6pro_miui", profile.id)
        val cam = profile.cameraPreferences()
        assertEquals("0", cam.preferredCameraId)
        assertEquals(1.0f, cam.defaultZoomRatio, 0.001f)
        assertFalse(cam.preferWideAngle)
        assertTrue(cam.enableVideoStabilization)
        assertEquals(1280, cam.preferredWidth)
        assertEquals(720, cam.preferredHeight)
        assertEquals(24, cam.targetFps)
        assertTrue("video/av01" in profile.encoderPreferences().forbiddenMimeTypes)
        assertEquals("miui_hyperos_root", profile.rootKeepAliveAdapter().id)
    }

    @Test
    fun `resolves Xiaomi Pad 6 Pro profile via Xiaomi SM8475 HyperOS fallback`() {
        val ctx = DeviceMatchContext(
            manufacturer = "Xiaomi",
            brand = "Xiaomi",
            model = "23046RP50C-GLOBAL",
            device = "liuqin_global",
            boardPlatform = "taro",
            socModel = "SM8475",
            sdkInt = 34,
            romName = "HyperOS",
            romVersion = "OS1.0.4.0"
        )

        val profile = DeviceProfileRegistry.resolve(ctx)
        assertEquals("xiaomi_pad6pro_miui", profile.id)
    }

    @Test
    fun `resolveRomInfo distinguishes MIUI 14, HyperOS, ColorOS, and AOSP`() {
        assertEquals(
            "MIUI" to "V140",
            DeviceMatchContext.resolveRomInfo("", "", "V140", "TKQ1")
        )
        assertEquals(
            "HyperOS" to "OS1.0.5.0.UMYCNXM",
            DeviceMatchContext.resolveRomInfo("", "OS1.0.5.0.UMYCNXM", "V816", "UKQ1")
        )
        assertEquals(
            "ColorOS" to "V15.0.2",
            DeviceMatchContext.resolveRomInfo("V15.0.2", "", "", "PJE110")
        )
        assertEquals(
            "AOSP/Other" to "AP2A",
            DeviceMatchContext.resolveRomInfo("", "", "", "AP2A")
        )
    }

    @Test
    fun `falls back to generic profile for unknown device`() {
        val ctx = DeviceMatchContext(
            manufacturer = "Acme",
            brand = "Acme",
            model = "PhoneX",
            device = "phonex",
            boardPlatform = "generic",
            socModel = "unknown",
            sdkInt = 34,
            romName = "AOSP",
            romVersion = "14"
        )

        val profile = DeviceProfileRegistry.resolve(ctx)
        assertEquals("generic_android", profile.id)
    }

    @Test
    fun `custom registered profile overrides built-ins when priority is higher`() {
        val custom = object : DeviceProfile {
            override val id = "custom_pixel"
            override val displayName = "Custom Pixel"
            override val priority = 200
            override fun matches(ctx: DeviceMatchContext) = ctx.model == "Pixel 9"
            override fun cameraPreferences() = OnePlusAce3ColorOs15Profile().cameraPreferences()
            override fun encoderPreferences() = OnePlusAce3ColorOs15Profile().encoderPreferences()
            override fun rootKeepAliveAdapter() = OnePlusAce3ColorOs15Profile().rootKeepAliveAdapter()
        }
        DeviceProfileRegistry.register(custom)

        val ctx = DeviceMatchContext(
            manufacturer = "Google",
            brand = "google",
            model = "Pixel 9",
            device = "tokay",
            boardPlatform = "zumapro",
            socModel = "Tensor G4",
            sdkInt = 35,
            romName = "AOSP",
            romVersion = "15"
        )
        assertEquals("custom_pixel", DeviceProfileRegistry.resolve(ctx).id)
    }
}
