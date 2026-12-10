package io.blackbox.srt.overlay

import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OverlayDataProviderTest {

    @Test
    fun `timestamp provider formats deterministic UTC timestamp`() {
        val provider = TimestampOverlayProvider(
            clockMillis = { 1765291500500L },
            zoneId = ZoneOffset.UTC
        )
        val line = provider.currentLine()
        assertTrue(line.matches(Regex("""\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2}\.\d \+00:00""")))
    }

    @Test
    fun `location provider formats coordinates and speed`() {
        val snap = LocationSnapshot(
            hasFix = true,
            latitude = 31.230416,
            longitude = 121.473701,
            accuracyMeters = 6.2f,
            speedMps = 5.0f
        )
        val line = LocationOverlayProvider { snap }.currentLine()
        assertTrue(line.contains("31.230416N"))
        assertTrue(line.contains("121.473701E"))
        assertTrue(line.contains("±6m"))
        assertTrue(line.contains("18.0km/h"))
    }

    @Test
    fun `location provider shows status when no fix`() {
        val line = LocationOverlayProvider { LocationSnapshot(hasFix = false, statusMessage = "ACQUIRING") }
            .currentLine()
        assertEquals("GPS: ACQUIRING", line)
    }
}
