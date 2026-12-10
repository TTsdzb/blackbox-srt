package io.blackbox.srt.service

import io.blackbox.srt.R
import io.blackbox.srt.config.StreamSettings
import io.blackbox.srt.stream.StreamPhase
import io.blackbox.srt.stream.StreamState
import io.blackbox.srt.xposed.plugins.NotificationDisguiseConfig
import io.blackbox.srt.xposed.plugins.NotificationDisguisePolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationDisguiseTest {

    @Test
    fun `stream settings use neutral gms-aligned notification defaults`() {
        val defaults = StreamSettings()
        assertEquals("设备同步服务", defaults.notificationTitle)
        assertEquals("正在同步设备配置与后台服务…", defaults.notificationText)
        assertFalse(defaults.showLiveStatusInNotification)
        assertTrue(defaults.disguiseNotificationIdentity)
        assertEquals("com.google.android.gms", defaults.disguiseTargetPackage)
        assertEquals("", defaults.disguiseAppLabel)
    }

    @Test
    fun `resolveTitleAndBody falls back cleanly when title or body is blank`() {
        val blankSettings = StreamSettings(
            notificationTitle = "   ",
            notificationText = "",
            showLiveStatusInNotification = false
        )
        val (title, body) = NotificationFactory.resolveTitleAndBody(blankSettings, StreamState())
        assertEquals("设备同步服务", title)
        assertEquals("正在同步设备配置与后台服务…", body)
    }

    @Test
    fun `resolveTitleAndBody appends live status only when enabled`() {
        val settings = StreamSettings(
            notificationTitle = "设备同步服务",
            notificationText = "配置同步中",
            showLiveStatusInNotification = true
        )
        val state = StreamState(
            phase = StreamPhase.STREAMING,
            currentBitrateBps = 2_400_000
        )
        val (title, body) = NotificationFactory.resolveTitleAndBody(settings, state)
        assertEquals("设备同步服务", title)
        assertEquals("配置同步中 · 运行中 (2400kbps)", body)
    }

    @Test
    fun `resolveSmallIconRes chooses disguised gms drawable when enabled`() {
        assertEquals(
            R.drawable.ic_notif_gms_disguised,
            NotificationFactory.resolveSmallIconRes(StreamSettings(disguiseNotificationIdentity = true))
        )
        assertEquals(
            R.drawable.ic_sync_disguised,
            NotificationFactory.resolveSmallIconRes(StreamSettings(disguiseNotificationIdentity = false))
        )
    }

    @Test
    fun `candidatePackages preserves preferred package and deduplicates fallbacks`() {
        assertEquals(
            listOf(
                "com.google.android.gms",
                "com.android.providers.downloads",
                "android"
            ),
            NotificationDisguisePolicy.candidatePackages("com.google.android.gms")
        )
        assertEquals(
            listOf(
                "com.example.custom",
                "com.google.android.gms",
                "com.android.providers.downloads",
                "android"
            ),
            NotificationDisguisePolicy.candidatePackages("  com.example.custom  ")
        )
        assertEquals(
            listOf(
                "com.android.providers.downloads",
                "com.google.android.gms",
                "android"
            ),
            NotificationDisguisePolicy.candidatePackages("com.android.providers.downloads")
        )
    }

    @Test
    fun `resolveDisplayLabel prefers custom label then localized label then package`() {
        assertEquals(
            "设备服务",
            NotificationDisguisePolicy.resolveDisplayLabel("  设备服务  ", "Google Play 服务", "com.google.android.gms")
        )
        assertEquals(
            "Google Play 服务",
            NotificationDisguisePolicy.resolveDisplayLabel("   ", "Google Play 服务", "com.google.android.gms")
        )
        assertEquals(
            "com.google.android.gms",
            NotificationDisguisePolicy.resolveDisplayLabel("", "  ", "com.google.android.gms")
        )
    }

    @Test
    fun `shouldDisguise only matches enabled config, target package, and notification id 1042`() {
        val targets = setOf("io.blackbox.srt", "io.blackbox.srt.debug")
        val enabledCfg = NotificationDisguiseConfig(enabled = true)
        val disabledCfg = NotificationDisguiseConfig(enabled = false)

        assertTrue(NotificationDisguisePolicy.shouldDisguise(enabledCfg, "io.blackbox.srt", 1042, targets))
        assertTrue(NotificationDisguisePolicy.shouldDisguise(enabledCfg, "io.blackbox.srt.debug", 1042, targets))
        assertFalse(NotificationDisguisePolicy.shouldDisguise(disabledCfg, "io.blackbox.srt", 1042, targets))
        assertFalse(NotificationDisguisePolicy.shouldDisguise(enabledCfg, "io.blackbox.srt", 1043, targets))
        assertFalse(NotificationDisguisePolicy.shouldDisguise(enabledCfg, "com.other.app", 1042, targets))
        assertFalse(NotificationDisguisePolicy.shouldDisguise(enabledCfg, null, 1042, targets))
    }
}
