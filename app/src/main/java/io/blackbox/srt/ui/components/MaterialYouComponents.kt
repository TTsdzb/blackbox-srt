package io.blackbox.srt.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BrandingWatermark
import androidx.compose.material.icons.rounded.Cameraswitch
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FiberManualRecord
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.blackbox.srt.config.StreamSettings
import io.blackbox.srt.overlay.LocationSnapshot
import io.blackbox.srt.service.NotificationFactory
import io.blackbox.srt.stream.StreamPhase
import io.blackbox.srt.stream.StreamState
import io.blackbox.srt.ui.UiFormatters

fun groupedItemShape(index: Int, count: Int): RoundedCornerShape {
    if (count <= 1) return RoundedCornerShape(24.dp)
    return when (index) {
        0 -> RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp, bottomStart = 6.dp, bottomEnd = 6.dp)
        count - 1 -> RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp, bottomStart = 24.dp, bottomEnd = 24.dp)
        else -> RoundedCornerShape(6.dp)
    }
}

@Composable
fun HeroRecordingCard(
    streamState: StreamState,
    locationState: LocationSnapshot,
    settings: StreamSettings,
    isServiceRunning: Boolean,
    elapsedTimeText: String,
    bitrateHistory: List<Float>,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    val targetBg = when (streamState.phase) {
        StreamPhase.STREAMING -> scheme.primaryContainer
        StreamPhase.CONNECTING, StreamPhase.RECONNECTING -> scheme.tertiaryContainer
        StreamPhase.ERROR -> scheme.errorContainer
        StreamPhase.IDLE -> scheme.surfaceContainerHigh
    }
    val targetFg = when (streamState.phase) {
        StreamPhase.STREAMING -> scheme.onPrimaryContainer
        StreamPhase.CONNECTING, StreamPhase.RECONNECTING -> scheme.onTertiaryContainer
        StreamPhase.ERROR -> scheme.onErrorContainer
        StreamPhase.IDLE -> scheme.onSurface
    }
    val containerColor by animateColorAsState(targetValue = targetBg, label = "heroBg")
    val contentColor by animateColorAsState(targetValue = targetFg, label = "heroFg")

    val statusText = when (streamState.phase) {
        StreamPhase.IDLE -> if (isServiceRunning) "服务预备中" else "待命"
        StreamPhase.CONNECTING -> "连接中"
        StreamPhase.STREAMING -> "推流中"
        StreamPhase.RECONNECTING -> "第 ${streamState.reconnectAttempt} 次重连"
        StreamPhase.ERROR -> "连接异常"
    }
    val dotColor = when (streamState.phase) {
        StreamPhase.STREAMING -> scheme.primary
        StreamPhase.CONNECTING, StreamPhase.RECONNECTING -> scheme.tertiary
        StreamPhase.ERROR -> scheme.error
        StreamPhase.IDLE -> scheme.onSurfaceVariant.copy(alpha = 0.55f)
    }
    val rightBadgeText = if (streamState.phase == StreamPhase.STREAMING || streamState.currentBitrateBps > 0) {
        UiFormatters.formatBitrate(streamState.currentBitrateBps)
    } else {
        "SRT ${settings.port}"
    }
    val hostDisplay = settings.host.ifBlank { "未配置主机" }
    val gpsLine = if (locationState.hasFix) {
        "GPS ±${locationState.accuracyMeters.toInt()}m · $hostDisplay"
    } else {
        "GPS ${locationState.statusMessage} · $hostDisplay"
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(28.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(28.dp),
        color = containerColor,
        contentColor = contentColor
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 22.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(dotColor)
                    )
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                Surface(
                    shape = CircleShape,
                    color = contentColor.copy(alpha = 0.10f),
                    contentColor = contentColor
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = rightBadgeText,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Medium
                        )
                        Icon(
                            imageVector = Icons.Rounded.ChevronRight,
                            contentDescription = "查看详情",
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }

            Text(
                text = elapsedTimeText,
                style = TextStyle(
                    fontSize = 44.sp,
                    lineHeight = 50.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFeatureSettings = "tnum"
                ),
                maxLines = 1
            )

            BitrateSparkBars(
                samples = bitrateHistory,
                barColor = contentColor.copy(alpha = if (streamState.phase == StreamPhase.STREAMING) 0.72f else 0.28f),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(20.dp)
            )

            Text(
                text = gpsLine,
                style = MaterialTheme.typography.bodyMedium,
                color = contentColor.copy(alpha = 0.82f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            val lastError = streamState.lastError
            if (!lastError.isNullOrBlank() && streamState.phase == StreamPhase.ERROR) {
                Text(
                    text = lastError,
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.error,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun BitrateSparkBars(
    samples: List<Float>,
    barColor: Color,
    modifier: Modifier = Modifier
) {
    val barCount = 18
    Canvas(modifier = modifier) {
        val gap = 4.dp.toPx()
        val barWidth = ((size.width - gap * (barCount - 1)) / barCount).coerceAtLeast(2f)
        val minHeight = 4.dp.toPx().coerceAtMost(size.height)
        for (i in 0 until barCount) {
            val sampleIndex = samples.size - barCount + i
            val level = if (sampleIndex in samples.indices) samples[sampleIndex].coerceIn(0f, 1f) else 0f
            val h = minHeight + (size.height - minHeight) * level
            val x = i * (barWidth + gap)
            val y = size.height - h
            drawRoundRect(
                color = barColor,
                topLeft = Offset(x, y),
                size = Size(barWidth, h),
                cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
            )
        }
    }
}

@Composable
fun PrimaryActionRow(
    isRunning: Boolean,
    onToggleStream: () -> Unit,
    onOpenPreview: () -> Unit,
    onHideFromRecents: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(if (isRunning) 10.dp else 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Button(
            onClick = onToggleStream,
            modifier = Modifier
                .weight(1f)
                .height(60.dp),
            shape = CircleShape,
            colors = ButtonDefaults.buttonColors(
                containerColor = if (isRunning) scheme.errorContainer else scheme.primary,
                contentColor = if (isRunning) scheme.onErrorContainer else scheme.onPrimary
            ),
            contentPadding = PaddingValues(horizontal = if (isRunning) 16.dp else 20.dp)
        ) {
            Icon(
                imageVector = if (isRunning) Icons.Rounded.Stop else Icons.Rounded.FiberManualRecord,
                contentDescription = null,
                modifier = Modifier.size(22.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = if (isRunning) "停止推流" else "开始黑匣子录制",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        if (isRunning) {
            FilledTonalButton(
                onClick = onOpenPreview,
                modifier = Modifier.height(60.dp),
                shape = CircleShape,
                colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = scheme.tertiaryContainer,
                    contentColor = scheme.onTertiaryContainer
                ),
                contentPadding = PaddingValues(horizontal = 16.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Fullscreen,
                    contentDescription = "全屏预览",
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "预览",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        FilledTonalButton(
            onClick = onHideFromRecents,
            modifier = Modifier.height(60.dp),
            shape = CircleShape,
            contentPadding = PaddingValues(horizontal = if (isRunning) 16.dp else 18.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.VisibilityOff,
                contentDescription = null,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = if (isRunning) "隐身" else "隐身后台",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun QuickControlTilesGrid(
    settings: StreamSettings,
    supportsWideAngle: Boolean,
    onCycleLens: () -> Unit,
    onToggleAudio: () -> Unit,
    onToggleWatermark: () -> Unit,
    onToggleLocalBackup: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            QuickControlTile(
                title = "镜头",
                subtitle = UiFormatters.lensLabel(
                    cameraId = settings.cameraId,
                    zoomRatio = settings.zoomRatio,
                    supportsWideAngle = supportsWideAngle
                ),
                icon = Icons.Rounded.Cameraswitch,
                selected = true,
                onClick = onCycleLens,
                modifier = Modifier.weight(1f)
            )
            QuickControlTile(
                title = "麦克风",
                subtitle = if (settings.enableAudio) "AAC ${settings.audioBitrateKbps}k" else "已静音",
                icon = if (settings.enableAudio) Icons.Rounded.Mic else Icons.Rounded.MicOff,
                selected = settings.enableAudio,
                onClick = onToggleAudio,
                modifier = Modifier.weight(1f)
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            QuickControlTile(
                title = "黑匣子水印",
                subtitle = when {
                    !settings.enableWatermark -> "已关闭"
                    settings.watermarkIncludeTelemetry -> "时间 + GPS"
                    else -> "仅时间"
                },
                icon = Icons.Rounded.BrandingWatermark,
                selected = settings.enableWatermark,
                onClick = onToggleWatermark,
                modifier = Modifier.weight(1f)
            )
            QuickControlTile(
                title = "本地兜底",
                subtitle = if (settings.enableLocalBackup) {
                    "分段 TS（${settings.maxLocalBackupFiles}）"
                } else {
                    "仅推流"
                },
                icon = Icons.Rounded.Save,
                selected = settings.enableLocalBackup,
                onClick = onToggleLocalBackup,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun QuickControlTile(
    title: String,
    subtitle: String,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    val containerColor by animateColorAsState(
        targetValue = if (selected) scheme.secondaryContainer else scheme.surfaceContainerLow,
        label = "tileBg"
    )
    val contentColor by animateColorAsState(
        targetValue = if (selected) scheme.onSecondaryContainer else scheme.onSurfaceVariant,
        label = "tileFg"
    )

    Surface(
        modifier = modifier
            .height(92.dp)
            .clip(RoundedCornerShape(24.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(24.dp),
        color = containerColor,
        contentColor = contentColor
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = title,
                    modifier = Modifier.size(22.dp)
                )
                Text(
                    text = if (selected) "已开启" else "未启用",
                    style = MaterialTheme.typography.labelSmall,
                    color = contentColor.copy(alpha = 0.72f)
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = contentColor.copy(alpha = 0.85f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
fun QuietGuardBanner(
    summary: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .height(56.dp)
            .clip(RoundedCornerShape(24.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(24.dp),
        color = scheme.surfaceContainer,
        contentColor = scheme.onSurface
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.Shield,
                contentDescription = null,
                tint = scheme.primary,
                modifier = Modifier.size(20.dp)
            )
            Text(
                text = summary,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Icon(
                imageVector = Icons.Rounded.ChevronRight,
                contentDescription = "进入守护",
                tint = scheme.onSurfaceVariant
            )
        }
    }
}

@Composable
fun GroupedSwitchItem(
    index: Int,
    count: Int,
    title: String,
    subtitle: String? = null,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clip(groupedItemShape(index, count))
            .clickable { onCheckedChange(!checked) },
        shape = groupedItemShape(index, count),
        color = scheme.surfaceContainerLow,
        contentColor = scheme.onSurface
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Switch(
                checked = checked,
                onCheckedChange = onCheckedChange
            )
        }
    }
}

@Composable
fun GroupedStatusItem(
    index: Int,
    count: Int,
    icon: ImageVector,
    title: String,
    statusText: String,
    isHealthy: Boolean,
    actionLabel: String? = null,
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    val clickModifier = if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clip(groupedItemShape(index, count))
            .then(clickModifier),
        shape = groupedItemShape(index, count),
        color = scheme.surfaceContainerLow,
        contentColor = scheme.onSurface
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (isHealthy) scheme.primary else scheme.error,
                modifier = Modifier.size(22.dp)
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (!actionLabel.isNullOrBlank() && onClick != null) {
                Surface(
                    shape = CircleShape,
                    color = scheme.secondaryContainer,
                    contentColor = scheme.onSecondaryContainer
                ) {
                    Text(
                        text = actionLabel,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }
            } else {
                Icon(
                    imageVector = if (isHealthy) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline,
                    contentDescription = null,
                    tint = if (isHealthy) scheme.primary else scheme.error,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

@Composable
fun DisguisedNotificationPreviewCard(
    settings: StreamSettings,
    streamState: StreamState,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    val (title, body) = NotificationFactory.resolveTitleAndBody(settings, streamState)
    val appLabel = if (settings.disguiseNotificationIdentity) {
        UiFormatters.disguiseDisplayName(settings.disguiseTargetPackage, settings.disguiseAppLabel)
    } else {
        "BlackBox SRT"
    }
    val glyph = if (settings.disguiseNotificationIdentity) {
        UiFormatters.disguiseAvatarGlyph(settings.disguiseTargetPackage)
    } else {
        "B"
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(24.dp),
        color = scheme.surfaceContainerHigh,
        contentColor = scheme.onSurface
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(
                            if (settings.disguiseNotificationIdentity) {
                                scheme.tertiaryContainer
                            } else {
                                scheme.primaryContainer
                            }
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = glyph,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = if (settings.disguiseNotificationIdentity) {
                            scheme.onTertiaryContainer
                        } else {
                            scheme.onPrimaryContainer
                        }
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = appLabel,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        Text(
                            text = "· 现在",
                            style = MaterialTheme.typography.labelSmall,
                            color = scheme.onSurfaceVariant
                        )
                    }
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Surface(
                    shape = CircleShape,
                    color = if (settings.disguiseNotificationIdentity) {
                        scheme.tertiaryContainer
                    } else {
                        scheme.surfaceContainerHighest
                    },
                    contentColor = if (settings.disguiseNotificationIdentity) {
                        scheme.onTertiaryContainer
                    } else {
                        scheme.onSurfaceVariant
                    }
                ) {
                    Text(
                        text = if (settings.disguiseNotificationIdentity) "伪装生效中" else "原生名称",
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }

            Text(
                text = body,
                style = MaterialTheme.typography.bodyMedium,
                color = scheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "系统通知栏预览 · 点击自定义文案",
                    style = MaterialTheme.typography.labelSmall,
                    color = scheme.primary
                )
                Icon(
                    imageVector = Icons.Rounded.ChevronRight,
                    contentDescription = null,
                    tint = scheme.primary,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun M3SegmentedSelector(
    label: String,
    options: List<Pair<String, String>>,
    selectedKey: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            options.forEachIndexed { index, (key, title) ->
                SegmentedButton(
                    selected = selectedKey == key,
                    onClick = { onSelect(key) },
                    shape = SegmentedButtonDefaults.itemShape(index = index, count = options.size),
                    label = {
                        Text(
                            text = title,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                )
            }
        }
    }
}
