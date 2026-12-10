package io.blackbox.srt.stream

import io.blackbox.srt.config.StreamSettings
import io.github.thibaultbee.srtdroid.core.enums.Transtype
import io.github.thibaultbee.srtdroid.core.models.SrtUrl
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

sealed class SrtConfigValidation {
    data class Valid(
        val host: String,
        val port: Int,
        val streamId: String,
        val passphrase: String?,
        val pbKeyLength: Int?,
        val latencyMs: Int,
        val uriString: String
    ) : SrtConfigValidation()

    data class Invalid(val reason: String) : SrtConfigValidation()
}

data class SrtConnectionOptions(
    val hostname: String,
    val port: Int,
    val connectTimeoutInMs: Int = 5_000,
    val flightFlagSize: Int? = null,
    val inputBandwidth: Long? = null,
    val iptos: Int? = null,
    val ipttl: Int? = null,
    val latencyInMs: Int,
    val maxBandwidth: Long? = null,
    val mode: SrtUrl.Mode = SrtUrl.Mode.CALLER,
    val maxSegmentSize: Int? = null,
    val nakReport: Boolean? = null,
    val overheadBandwidth: Int? = null,
    val passphrase: String?,
    val enforcedEncryption: Boolean?,
    val payloadSize: Int = 1316,
    val pbKeyLength: Int?,
    val streamId: String,
    val enableMessageApi: Boolean = true,
    val transtype: Transtype = Transtype.LIVE
)

/**
 * Validates SRT parameters and builds MediaMTX-compatible SRT URIs and [SrtUrl] descriptors.
 *
 * MediaMTX expects `streamid=publish:<path>`, with `passphrase` and `pbkeylen` passed
 * as top-level query parameters (NEVER embedded inside `streamid`).
 */
object SrtUriBuilder {
    val VALID_PB_KEY_LENGTHS = setOf(16, 24, 32)
    const val MIN_PASSPHRASE_LENGTH = 10
    const val MAX_PASSPHRASE_LENGTH = 79

    fun validateAndBuild(settings: StreamSettings): SrtConfigValidation {
        val host = settings.host.trim()
        if (host.isEmpty()) {
            return SrtConfigValidation.Invalid("服务器 Host 不能为空")
        }
        if (host.contains(" ") || host.contains("://")) {
            return SrtConfigValidation.Invalid("Host 请填写域名或 IP（不要带 srt:// 前缀或空格）")
        }
        if (settings.port !in 1..65535) {
            return SrtConfigValidation.Invalid("SRT 端口必须在 1..65535 之间")
        }
        val cleanPath = settings.streamPath.trim().trimStart('/')
        if (cleanPath.isEmpty()) {
            return SrtConfigValidation.Invalid("Stream Path 不能为空")
        }
        if (settings.latencyMs !in 20..10_000) {
            return SrtConfigValidation.Invalid("SRT 延迟建议在 20..10000 ms 之间")
        }

        val pass = settings.passphrase
        if (pass.isNotEmpty() && pass.length !in MIN_PASSPHRASE_LENGTH..MAX_PASSPHRASE_LENGTH) {
            return SrtConfigValidation.Invalid(
                "SRT 加密密钥长度必须为 $MIN_PASSPHRASE_LENGTH..$MAX_PASSPHRASE_LENGTH 个字符（或留空不加密）"
            )
        }
        val pbKeyLen = if (pass.isNotEmpty()) {
            if (settings.pbKeyLength in VALID_PB_KEY_LENGTHS) settings.pbKeyLength else 32
        } else {
            null
        }

        val streamId = "publish:$cleanPath"
        val formattedHost = if (host.contains(":") && !host.startsWith("[")) "[$host]" else host
        val query = buildList {
            add("streamid=${encode(streamId)}")
            add("latency=${settings.latencyMs}")
            add("mode=caller")
            if (pass.isNotEmpty()) {
                add("passphrase=${encode(pass)}")
                add("pbkeylen=$pbKeyLen")
            }
        }.joinToString("&")

        val uriString = "srt://$formattedHost:${settings.port}?$query"
        return SrtConfigValidation.Valid(
            host = host,
            port = settings.port,
            streamId = streamId,
            passphrase = pass.ifEmpty { null },
            pbKeyLength = pbKeyLen,
            latencyMs = settings.latencyMs,
            uriString = uriString
        )
    }

    fun toConnectionOptions(valid: SrtConfigValidation.Valid): SrtConnectionOptions {
        return SrtConnectionOptions(
            hostname = valid.host,
            port = valid.port,
            latencyInMs = valid.latencyMs,
            passphrase = valid.passphrase,
            enforcedEncryption = if (valid.passphrase != null) true else null,
            pbKeyLength = valid.pbKeyLength,
            streamId = valid.streamId
        )
    }

    fun toSrtUrl(valid: SrtConfigValidation.Valid): SrtUrl {
        val options = toConnectionOptions(valid)
        return SrtUrl(
            hostname = options.hostname,
            port = options.port,
            connectTimeoutInMs = options.connectTimeoutInMs,
            flightFlagSize = options.flightFlagSize,
            inputBandwidth = options.inputBandwidth,
            iptos = options.iptos,
            ipttl = options.ipttl,
            latencyInMs = options.latencyInMs,
            maxBandwidth = options.maxBandwidth,
            mode = options.mode,
            maxSegmentSize = options.maxSegmentSize,
            nakReport = options.nakReport,
            overheadBandwidth = options.overheadBandwidth,
            passphrase = options.passphrase,
            enforcedEncryption = options.enforcedEncryption,
            payloadSize = options.payloadSize,
            pbKeyLength = options.pbKeyLength,
            streamId = options.streamId,
            enableMessageApi = options.enableMessageApi,
            transtype = options.transtype
        )
    }

    private fun encode(value: String): String =
        URLEncoder.encode(value, StandardCharsets.UTF_8.name()).replace("+", "%20")
}
