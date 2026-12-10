package io.blackbox.srt.ui

import java.util.Locale

/**
 * Pure formatting and state-mapping helpers for the Material You UI.
 */
object UiFormatters {

    fun formatElapsedTimer(connectedSinceMillis: Long, nowMillis: Long): String {
        if (connectedSinceMillis <= 0L || nowMillis <= connectedSinceMillis) {
            return "00:00:00"
        }
        val totalSeconds = ((nowMillis - connectedSinceMillis) / 1000L).coerceAtLeast(0L)
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        return String.format(Locale.US, "%02d:%02d:%02d", hours, minutes, seconds)
    }

    fun formatBitrate(bitrateBps: Int): String {
        if (bitrateBps <= 0) return "0 kbps"
        return if (bitrateBps >= 1_000_000) {
            String.format(Locale.US, "%.1f Mbps", bitrateBps / 1_000_000.0)
        } else {
            "${bitrateBps / 1000} kbps"
        }
    }

    fun formatByteCount(bytes: Long): String {
        if (bytes <= 0L) return "0 B"
        val kb = bytes / 1024.0
        if (kb < 1024.0) return String.format(Locale.US, "%.0f KB", kb)
        val mb = kb / 1024.0
        if (mb < 1024.0) return String.format(Locale.US, "%.1f MB", mb)
        val gb = mb / 1024.0
        return String.format(Locale.US, "%.2f GB", gb)
    }

    fun cycleLensOption(
        currentCameraId: String,
        currentZoom: Float,
        supportsWideAngle: Boolean
    ): Pair<String, Float> {
        return if (supportsWideAngle) {
            when {
                currentCameraId == "1" -> "0" to 0.6f
                currentZoom < 0.85f -> "0" to 1.0f
                else -> "1" to 1.0f
            }
        } else {
            if (currentCameraId == "1") {
                "0" to 1.0f
            } else {
                "1" to 1.0f
            }
        }
    }

    fun lensLabel(
        cameraId: String,
        zoomRatio: Float,
        supportsWideAngle: Boolean
    ): String {
        return when {
            cameraId == "1" -> "前置"
            supportsWideAngle && zoomRatio < 0.85f ->
                String.format(Locale.US, "%.1fx 超广角", zoomRatio)
            else ->
                String.format(Locale.US, "%.1fx 主摄", zoomRatio.coerceAtLeast(1.0f))
        }
    }

    fun disguiseDisplayName(targetPackage: String, customLabel: String): String {
        if (customLabel.isNotBlank()) return customLabel.trim()
        return when (targetPackage.trim()) {
            "com.google.android.gms" -> "Google Play 服务"
            "com.android.systemui" -> "系统界面"
            "com.android.settings" -> "系统设置"
            else -> targetPackage.trim().ifBlank { "系统服务" }
        }
    }

    fun disguiseAvatarGlyph(targetPackage: String): String {
        return when (targetPackage.trim()) {
            "com.google.android.gms" -> "G"
            "com.android.systemui" -> "S"
            "com.android.settings" -> "⚙"
            else -> {
                val tail = targetPackage.trim().substringAfterLast('.')
                val ch = tail.firstOrNull { it.isLetterOrDigit() } ?: 'S'
                ch.uppercaseChar().toString()
            }
        }
    }

    fun guardBannerSummary(
        xposedConnected: Boolean,
        rootAvailable: Boolean,
        notificationsAllowed: Boolean,
        batteryUnrestricted: Boolean
    ): String {
        val parts = buildList {
            when {
                xposedConnected -> add("LSPosed 已激活")
                rootAvailable -> add("Root 已就绪")
                else -> add("基础守护")
            }
            when {
                !notificationsAllowed -> add("需开启通知权限")
                !batteryUnrestricted -> add("建议关闭电池限制")
                else -> add("电池不受限")
            }
        }
        return "守护：${parts.joinToString(" · ")}"
    }

    fun shortDeviceBadge(manufacturer: String, model: String): String {
        val normalizedModel = model.trim()
        val normalizedMfr = manufacturer.trim()
        return when {
            normalizedModel.equals("23046RP50C", ignoreCase = true) -> "Pad 6 Pro"
            normalizedModel.equals("PJD110", ignoreCase = true) -> "Ace 3"
            normalizedModel.isNotEmpty() && normalizedMfr.isNotEmpty() -> {
                val combined = "$normalizedMfr $normalizedModel"
                if (combined.length <= 12) combined else normalizedModel.take(12)
            }
            normalizedModel.isNotEmpty() -> normalizedModel.take(12)
            normalizedMfr.isNotEmpty() -> normalizedMfr.take(12)
            else -> "Android"
        }
    }
}
