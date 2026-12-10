package io.blackbox.srt.stream

import io.blackbox.srt.config.StreamSettings
import io.github.thibaultbee.srtdroid.core.enums.Transtype
import io.github.thibaultbee.srtdroid.core.models.SrtUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SrtUriBuilderTest {

    @Test
    fun `validates and builds MediaMTX SRT URL with top-level passphrase`() {
        val settings = StreamSettings(
            host = "192.168.1.50",
            port = 8890,
            streamPath = "/cam1",
            passphrase = "super_secret_pass_123",
            pbKeyLength = 32,
            latencyMs = 300
        )

        val result = SrtUriBuilder.validateAndBuild(settings)
        assertTrue(result is SrtConfigValidation.Valid)
        val valid = result as SrtConfigValidation.Valid

        assertEquals("192.168.1.50", valid.host)
        assertEquals(8890, valid.port)
        assertEquals("publish:cam1", valid.streamId)
        assertEquals("super_secret_pass_123", valid.passphrase)
        assertEquals(32, valid.pbKeyLength)
        assertTrue(valid.uriString.startsWith("srt://192.168.1.50:8890?"))
        assertTrue(valid.uriString.contains("streamid=publish%3Acam1"))
        assertTrue(valid.uriString.contains("&passphrase=super_secret_pass_123"))
        assertTrue(valid.uriString.contains("&pbkeylen=32"))
        assertTrue(valid.uriString.contains("&latency=300"))
    }

    @Test
    fun `empty passphrase omits passphrase and pbkeylen`() {
        val settings = StreamSettings(
            host = "home.example.com",
            port = 8890,
            streamPath = "blackbox",
            passphrase = ""
        )

        val valid = SrtUriBuilder.validateAndBuild(settings) as SrtConfigValidation.Valid
        assertNull(valid.passphrase)
        assertNull(valid.pbKeyLength)
        assertTrue(!valid.uriString.contains("passphrase="))
    }

    @Test
    fun `rejects short non-empty passphrase`() {
        val settings = StreamSettings(
            host = "10.0.0.2",
            port = 8890,
            streamPath = "blackbox",
            passphrase = "short"
        )
        val res = SrtUriBuilder.validateAndBuild(settings)
        assertTrue(res is SrtConfigValidation.Invalid)
    }

    @Test
    fun `rejects empty host and invalid port`() {
        assertTrue(
            SrtUriBuilder.validateAndBuild(StreamSettings(host = "")) is SrtConfigValidation.Invalid
        )
        assertTrue(
            SrtUriBuilder.validateAndBuild(
                StreamSettings(host = "1.2.3.4", port = 70000)
            ) is SrtConfigValidation.Invalid
        )
    }

    @Test
    fun `toConnectionOptions configures live message api and omits stream defaults`() {
        val valid = SrtUriBuilder.validateAndBuild(
            StreamSettings(
                host = "192.168.168.6",
                port = 8890,
                streamPath = "blackbox",
                passphrase = "secret-passphrase-value",
                pbKeyLength = 32,
                latencyMs = 500
            )
        ) as SrtConfigValidation.Valid

        val options = SrtUriBuilder.toConnectionOptions(valid)
        assertEquals("192.168.168.6", options.hostname)
        assertEquals(8890, options.port)
        assertEquals(SrtUrl.Mode.CALLER, options.mode)
        assertEquals(Transtype.LIVE, options.transtype)
        assertEquals(true, options.enableMessageApi)
        assertEquals(1316, options.payloadSize)
        assertEquals(500, options.latencyInMs)
        assertEquals(5_000, options.connectTimeoutInMs)
        assertEquals("publish:blackbox", options.streamId)
        assertEquals("secret-passphrase-value", options.passphrase)
        assertEquals(true, options.enforcedEncryption)
        assertEquals(32, options.pbKeyLength)
        assertNull(options.flightFlagSize)
        assertNull(options.inputBandwidth)
        assertNull(options.iptos)
        assertNull(options.ipttl)
        assertNull(options.maxBandwidth)
        assertNull(options.maxSegmentSize)
        assertNull(options.nakReport)
        assertNull(options.overheadBandwidth)
    }

    @Test
    fun `toConnectionOptions clears encryption options when passphrase is blank`() {
        val valid = SrtUriBuilder.validateAndBuild(
            StreamSettings(
                host = "192.168.168.6",
                port = 8890,
                streamPath = "blackbox",
                passphrase = "",
                pbKeyLength = 32
            )
        ) as SrtConfigValidation.Valid

        val options = SrtUriBuilder.toConnectionOptions(valid)
        assertNull(options.passphrase)
        assertNull(options.enforcedEncryption)
        assertNull(options.pbKeyLength)
        assertEquals(Transtype.LIVE, options.transtype)
        assertEquals(true, options.enableMessageApi)
    }
}
