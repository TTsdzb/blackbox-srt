package io.blackbox.srt.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.blackbox.srt.config.StreamSettings
import io.blackbox.srt.stream.StreamState
import io.blackbox.srt.ui.components.DisguisedNotificationPreviewCard
import io.blackbox.srt.ui.components.GroupedStatusItem
import io.blackbox.srt.xposed.XposedServiceState

@Composable
fun TabletOverviewSheet(
    settings: StreamSettings,
    streamState: StreamState,
    hasCorePermissions: Boolean,
    isBatteryUnrestricted: Boolean,
    xposedState: XposedServiceState,
    onEditNotificationCopy: () -> Unit,
    onEditRelay: () -> Unit,
    onGoToCaptureTab: () -> Unit,
    onGoToStealthTab: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    val maxDimension = maxOf(settings.width, settings.height)
    val resLabel = when {
        maxDimension >= 3840 -> "4K"
        maxDimension >= 1920 -> "1080p"
        else -> "720p"
    }
    val codecLabel = if (settings.codecMime == "video/avc") "H.264" else "HEVC"
    val lsposedHealthy = xposedState.connected &&
        xposedState.scopeContainsSystemServer &&
        xposedState.scopeContainsSystemUi

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(
            text = "实时概览",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold
        )

        DisguisedNotificationPreviewCard(
            settings = settings,
            streamState = streamState,
            onClick = onEditNotificationCopy
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Surface(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(24.dp))
                    .clickable(onClick = onEditRelay),
                shape = RoundedCornerShape(24.dp),
                color = scheme.surfaceContainer
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "SRT 中转",
                            style = MaterialTheme.typography.labelLarge,
                            color = scheme.onSurfaceVariant
                        )
                        Icon(
                            imageVector = Icons.Rounded.ChevronRight,
                            contentDescription = null,
                            tint = scheme.onSurfaceVariant
                        )
                    }
                    Text(
                        text = "${settings.host.ifBlank { "未配置" }}:${settings.port}",
                        style = MaterialTheme.typography.titleSmall.copy(fontFamily = FontFamily.Monospace),
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "延迟 ${settings.latencyMs} ms",
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant
                    )
                }
            }

            Surface(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(24.dp))
                    .clickable(onClick = onGoToCaptureTab),
                shape = RoundedCornerShape(24.dp),
                color = scheme.surfaceContainer
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "画质与编码",
                            style = MaterialTheme.typography.labelLarge,
                            color = scheme.onSurfaceVariant
                        )
                        Icon(
                            imageVector = Icons.Rounded.ChevronRight,
                            contentDescription = null,
                            tint = scheme.onSurfaceVariant
                        )
                    }
                    Text(
                        text = "$resLabel · $codecLabel · ${settings.fps}fps",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "目标 ${settings.startBitrateKbps} kbps",
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant
                    )
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            GroupedStatusItem(
                index = 0,
                count = 3,
                icon = Icons.Rounded.Security,
                title = "采集与定位权限",
                statusText = if (hasCorePermissions) "核心采集权限已就绪" else "点击前往守护面板授权",
                isHealthy = hasCorePermissions,
                onClick = onGoToStealthTab
            )
            GroupedStatusItem(
                index = 1,
                count = 3,
                icon = Icons.Rounded.BatteryChargingFull,
                title = "电池优化限制",
                statusText = if (isBatteryUnrestricted) "已豁免省电限制" else "建议设为不受限制",
                isHealthy = isBatteryUnrestricted,
                onClick = onGoToStealthTab
            )
            GroupedStatusItem(
                index = 2,
                count = 3,
                icon = Icons.Rounded.Shield,
                title = "LSPosed 静态作用域",
                statusText = if (lsposedHealthy) "system + systemui 已激活" else "查看作用域与保活详情",
                isHealthy = lsposedHealthy,
                onClick = onGoToStealthTab
            )
        }
    }
}
