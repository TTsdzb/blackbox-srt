package io.blackbox.srt.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.blackbox.srt.config.StreamSettings
import io.blackbox.srt.stream.StreamState
import io.blackbox.srt.ui.components.DisguisedNotificationPreviewCard
import io.blackbox.srt.ui.components.GroupedStatusItem
import io.blackbox.srt.ui.components.GroupedSwitchItem
import io.blackbox.srt.xposed.XposedServiceState

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun StealthContent(
    settings: StreamSettings,
    streamState: StreamState,
    hasCoreCapturePermissions: Boolean,
    hasLocationPermissions: Boolean,
    hasNotificationPermission: Boolean,
    isBatteryUnrestricted: Boolean,
    rootAvailable: Boolean,
    xposedState: XposedServiceState,
    onEditNotificationCopy: () -> Unit,
    onUpdateSettings: (StreamSettings) -> Unit,
    onRequestCapturePermissions: () -> Unit,
    onRequestLocationPermissions: () -> Unit,
    onRequestNotificationPermission: () -> Unit,
    onRequestBatteryExemption: () -> Unit,
    onOpenAdvancedDiagnostics: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    val lsposedHealthy = xposedState.connected &&
        xposedState.scopeContainsSystemServer &&
        xposedState.scopeContainsSystemUi

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(
            text = "伪装与系统守护",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold
        )

        DisguisedNotificationPreviewCard(
            settings = settings,
            streamState = streamState,
            onClick = onEditNotificationCopy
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
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "通知身份伪装 (LSPosed SystemUI)",
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = "通知栏与图标替换成系统组件",
                            style = MaterialTheme.typography.bodySmall,
                            color = scheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = settings.disguiseNotificationIdentity,
                        onCheckedChange = {
                            onUpdateSettings(settings.copy(disguiseNotificationIdentity = it))
                        }
                    )
                }

                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        "com.google.android.gms" to "Google Play 服务",
                        "com.android.systemui" to "系统界面",
                        "com.android.settings" to "系统设置"
                    ).forEach { (pkg, label) ->
                        FilterChip(
                            selected = settings.disguiseTargetPackage == pkg,
                            onClick = {
                                onUpdateSettings(
                                    settings.copy(
                                        disguiseTargetPackage = pkg,
                                        disguiseAppLabel = label
                                    )
                                )
                            },
                            label = { Text(label) }
                        )
                    }
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            GroupedStatusItem(
                index = 0,
                count = 5,
                icon = Icons.Rounded.CameraAlt,
                title = "相机与麦克风权限",
                statusText = if (hasCoreCapturePermissions) "已授权后台音视频采集" else "尚未完整授权",
                isHealthy = hasCoreCapturePermissions,
                actionLabel = if (hasCoreCapturePermissions) null else "去授权",
                onClick = if (hasCoreCapturePermissions) null else onRequestCapturePermissions
            )
            GroupedStatusItem(
                index = 1,
                count = 5,
                icon = Icons.Rounded.LocationOn,
                title = "前台与后台定位权限",
                statusText = if (hasLocationPermissions) "支持熄屏持续获取 GPS" else "需要允许始终定位以维持水印遥测",
                isHealthy = hasLocationPermissions,
                actionLabel = if (hasLocationPermissions) null else "去授权",
                onClick = if (hasLocationPermissions) null else onRequestLocationPermissions
            )
            GroupedStatusItem(
                index = 2,
                count = 5,
                icon = Icons.Rounded.NotificationsActive,
                title = "常驻通知权限",
                statusText = if (hasNotificationPermission) "前台服务通知可正常驻留" else "需开启通知权限用于保活",
                isHealthy = hasNotificationPermission,
                actionLabel = if (hasNotificationPermission) null else "去开启",
                onClick = if (hasNotificationPermission) null else onRequestNotificationPermission
            )
            GroupedStatusItem(
                index = 3,
                count = 5,
                icon = Icons.Rounded.BatteryChargingFull,
                title = "电池优化豁免",
                statusText = if (isBatteryUnrestricted) "当前已设为不受限制" else "可能被系统省电策略挂起",
                isHealthy = isBatteryUnrestricted,
                actionLabel = if (isBatteryUnrestricted) null else "去设置",
                onClick = if (isBatteryUnrestricted) null else onRequestBatteryExemption
            )
            GroupedStatusItem(
                index = 4,
                count = 5,
                icon = Icons.Rounded.Shield,
                title = "LSPosed 静态作用域",
                statusText = when {
                    lsposedHealthy -> "system + systemui 已激活 (${xposedState.frameworkName})"
                    xposedState.connected -> "模块已连接，请检查 system/systemui 作用域"
                    rootAvailable -> "Root 已就绪 · LSPosed 服务未连接"
                    else -> "请在 LSPosed 中启用本模块默认作用域"
                },
                isHealthy = lsposedHealthy,
                actionLabel = "详情",
                onClick = onOpenAdvancedDiagnostics
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            GroupedSwitchItem(
                index = 0,
                count = 2,
                title = "LSPosed 系统框架保活 Hook",
                subtitle = "推流期间屏蔽系统冻结与后台查杀",
                checked = settings.lsposedKeepAliveEnabled,
                onCheckedChange = { onUpdateSettings(settings.copy(lsposedKeepAliveEnabled = it)) }
            )
            GroupedSwitchItem(
                index = 1,
                count = 2,
                title = "推流启动后隐藏多任务卡片",
                subtitle = "保持界面不出现在最近任务列表中",
                checked = settings.autoHideFromRecents,
                onCheckedChange = { onUpdateSettings(settings.copy(autoHideFromRecents = it)) }
            )
        }

        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(24.dp))
                .clickable(onClick = onOpenAdvancedDiagnostics),
            shape = RoundedCornerShape(24.dp),
            color = scheme.surfaceContainer,
            contentColor = scheme.onSurface
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Tune,
                    contentDescription = null,
                    tint = scheme.primary
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "高级保活、Root 执行与编码器诊断",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "手动执行/撤销 su 保活命令、查看硬件编码器清单",
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant
                    )
                }
                Icon(
                    imageVector = Icons.Rounded.ChevronRight,
                    contentDescription = null,
                    tint = scheme.onSurfaceVariant
                )
            }
        }
    }
}
