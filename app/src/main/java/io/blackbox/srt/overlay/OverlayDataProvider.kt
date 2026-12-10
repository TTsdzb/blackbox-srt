package io.blackbox.srt.overlay

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

/**
 * Pluggable HUD line provider for the video watermark.
 * Forkers can implement [OverlayDataProvider] to add battery, cell tower, OBD, etc.
 */
interface OverlayDataProvider {
    val id: String
    fun currentLine(): String?
}

/**
 * Formats high-precision wall-clock timestamp with explicit UTC offset.
 */
class TimestampOverlayProvider(
    private val clockMillis: () -> Long = { System.currentTimeMillis() },
    private val zoneId: ZoneId = ZoneId.systemDefault()
) : OverlayDataProvider {
    override val id: String = "timestamp"

    private val formatter: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.S xxx", Locale.US)

    override fun currentLine(): String {
        val instant = Instant.ofEpochMilli(clockMillis())
        return formatter.format(instant.atZone(zoneId))
    }
}

/**
 * Formats GPS coordinates, accuracy, and speed without GMS dependencies.
 */
class LocationOverlayProvider(
    private val locationProvider: () -> LocationSnapshot
) : OverlayDataProvider {
    override val id: String = "location"

    override fun currentLine(): String {
        val snap = locationProvider()
        if (!snap.hasFix) {
            return "GPS: ${snap.statusMessage}"
        }
        val latDir = if (snap.latitude >= 0) "N" else "S"
        val lonDir = if (snap.longitude >= 0) "E" else "W"
        val kmh = snap.speedMps * 3.6f
        return String.format(
            Locale.US,
            "%.6f%s %.6f%s ±%.0fm %.1fkm/h",
            abs(snap.latitude),
            latDir,
            abs(snap.longitude),
            lonDir,
            snap.accuracyMeters,
            kmh
        )
    }
}

/**
 * Optional compact encoding/link telemetry line.
 */
class TelemetryOverlayProvider(
    private val telemetryProvider: () -> String?
) : OverlayDataProvider {
    override val id: String = "telemetry"

    override fun currentLine(): String? = telemetryProvider()?.takeIf { it.isNotBlank() }
}
