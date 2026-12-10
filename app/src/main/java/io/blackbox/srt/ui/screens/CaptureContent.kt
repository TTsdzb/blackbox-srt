package io.blackbox.srt.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.blackbox.srt.config.StreamSettings
import io.blackbox.srt.ui.components.GroupedSwitchItem
import io.blackbox.srt.ui.components.M3SegmentedSelector
import kotlin.math.roundToInt

@Composable
fun CaptureContent(
    settings: StreamSettings,
    onEditRelay: () -> Unit,
    onUpdateSettings: (StreamSettings) -> Unit,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    val maxDimension = maxOf(settings.width, settings.height)
    val selectedResolutionKey = when {
        maxDimension >= 3840 -> "4k"
        maxDimension >= 1920 -> "1080p"
        else -> "720p"
    }
    val isLandscape = settings.width > settings.height

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(
            text = "推流与画质配置",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold
        )

        Surface(
            shape = RoundedCornerShape(24.dp),
            color = scheme.surfaceContainer,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "MediaMTX SRT 中转通道",
                            style = MaterialTheme.typography.labelLarge,
                            color = scheme.onSurfaceVariant
                        )
                        Text(
                            text = "${settings.host.ifBlank { "未配置主机" }}:${settings.port}",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    FilledTonalButton(
                        onClick = onEditRelay,
                        shape = CircleShape,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Edit,
                            contentDescription = null
                        )
                        Text(
                            text = "编辑",
                            modifier = Modifier.padding(start = 6.dp)
                        )
                    }
                }

                val cryptoText = if (settings.passphrase.isNotEmpty()) {
                    "AES-${settings.pbKeyLength * 8}"
                } else {
                    "未加密"
                }
                Text(
                    text = "流路径 ${settings.streamPath} · 延迟 ${settings.latencyMs} ms · $cryptoText",
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    color = scheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        Surface(
            shape = RoundedCornerShape(24.dp),
            color = scheme.surfaceContainer,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                M3SegmentedSelector(
                    label = "采集分辨率",
                    options = listOf("720p" to "720p", "1080p" to "1080p", "4k" to "4K"),
                    selectedKey = selectedResolutionKey,
                    onSelect = { key ->
                        val (w, h) = when (key) {
                            "4k" -> if (isLandscape) 3840 to 2160 else 2160 to 3840
                            "1080p" -> if (isLandscape) 1920 to 1080 else 1080 to 1920
                            else -> if (isLandscape) 1280 to 720 else 720 to 1280
                        }
                        onUpdateSettings(settings.copy(width = w, height = h))
                    }
                )

                M3SegmentedSelector(
                    label = "硬件编码格式",
                    options = listOf("video/hevc" to "HEVC (H.265)", "video/avc" to "H.264"),
                    selectedKey = if (settings.codecMime == "video/avc") "video/avc" else "video/hevc",
                    onSelect = { mime ->
                        onUpdateSettings(settings.copy(codecMime = mime))
                    }
                )

                M3SegmentedSelector(
                    label = "目标帧率",
                    options = listOf("30" to "30 fps", "60" to "60 fps"),
                    selectedKey = if (settings.fps >= 60) "60" else "30",
                    onSelect = { fpsStr ->
                        onUpdateSettings(settings.copy(fps = fpsStr.toIntOrNull() ?: 30))
                    }
                )

                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "初始目标码率",
                            style = MaterialTheme.typography.labelLarge,
                            color = scheme.onSurfaceVariant
                        )
                        Text(
                            text = "${settings.startBitrateKbps} kbps（范围 ${settings.minBitrateKbps}..${settings.maxBitrateKbps}）",
                            style = MaterialTheme.typography.labelMedium,
                            color = scheme.primary,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Slider(
                        value = settings.startBitrateKbps.toFloat().coerceIn(500f, 12_000f),
                        onValueChange = { raw ->
                            val snapped = ((raw / 500f).roundToInt() * 500).coerceIn(500, 12_000)
                            onUpdateSettings(
                                settings.copy(
                                    startBitrateKbps = snapped,
                                    minBitrateKbps = minOf(settings.minBitrateKbps, snapped),
                                    maxBitrateKbps = maxOf(settings.maxBitrateKbps, snapped)
                                )
                            )
                        },
                        valueRange = 500f..12_000f,
                        steps = 22
                    )
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            GroupedSwitchItem(
                index = 0,
                count = 3,
                title = "视频防抖 (EIS / OIS)",
                subtitle = "降低手持与车载颠簸画面抖动",
                checked = settings.enableStabilization,
                onCheckedChange = { onUpdateSettings(settings.copy(enableStabilization = it)) }
            )
            GroupedSwitchItem(
                index = 1,
                count = 3,
                title = "水印携带 GPS 遥测信息",
                subtitle = "在时间水印旁附加经纬度、精度与速度",
                checked = settings.watermarkIncludeTelemetry,
                onCheckedChange = { onUpdateSettings(settings.copy(watermarkIncludeTelemetry = it)) }
            )
            GroupedSwitchItem(
                index = 2,
                count = 3,
                title = "网络波动断线自动重连",
                subtitle = "切网或 frp 重启后保持指数退避重连",
                checked = settings.autoReconnect,
                onCheckedChange = { onUpdateSettings(settings.copy(autoReconnect = it)) }
            )
        }
    }
}
