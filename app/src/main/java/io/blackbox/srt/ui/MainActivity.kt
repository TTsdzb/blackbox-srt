package io.blackbox.srt.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaFormat
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.os.Process
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import io.blackbox.srt.BlackBoxApp
import io.blackbox.srt.config.StreamSettings
import io.blackbox.srt.device.HardwareCodecScanner
import io.blackbox.srt.device.root.RootShell
import io.blackbox.srt.service.BlackBoxService
import io.blackbox.srt.stream.SrtConfigValidation
import io.blackbox.srt.stream.SrtUriBuilder
import io.blackbox.srt.stream.StreamPhase
import io.blackbox.srt.xposed.XposedServiceBridge
import io.blackbox.srt.xposed.XposedServiceState
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                BlackBoxScreen(
                    onHideFromRecents = {
                        finishAndRemoveTask()
                    }
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun BlackBoxScreen(onHideFromRecents: () -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext as BlackBoxApp
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    val settings by app.configRepository.settings.collectAsState()
    val isRunning by BlackBoxService.isServiceRunning.collectAsState()
    val streamState by BlackBoxService.streamState.collectAsState()
    val locationState by BlackBoxService.locationState.collectAsState()
    val keepAliveReport by app.keepAliveReport.collectAsState()

    var rootAvailable by remember { mutableStateOf<Boolean?>(null) }
    val xposedState by XposedServiceBridge.state.collectAsState()
    val powerManager = remember {
        context.getSystemService(android.content.Context.POWER_SERVICE) as? PowerManager
    }
    var ignoringBatteryOpt by remember {
        mutableStateOf(powerManager?.isIgnoringBatteryOptimizations(context.packageName) == true)
    }
    val hwEncoders = remember {
        HardwareCodecScanner.listVideoEncoders().filter { it.isHardwareAccelerated }
    }

    LaunchedEffect(Unit) {
        rootAvailable = RootShell.isRootAvailable()
        XposedServiceBridge.refreshScope()
        ignoringBatteryOpt = powerManager?.isIgnoringBatteryOptimizations(context.packageName) == true
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val denied = results.filterValues { !it }.keys
        scope.launch {
            if (denied.isEmpty()) {
                snackbarHostState.showSnackbar("核心权限已全部授予")
            } else {
                snackbarHostState.showSnackbar("仍有权限未授予: ${denied.joinToString()}")
            }
        }
    }

    val bgLocationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        scope.launch {
            snackbarHostState.showSnackbar(
                if (granted) "后台定位权限已授予" else "后台定位权限未授予，熄屏后定位可能受限"
            )
        }
    }

    val validation = remember(settings) { SrtUriBuilder.validateAndBuild(settings) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("BlackBox SRT", fontWeight = FontWeight.Bold)
                        Text(
                            app.deviceProfile.displayName,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // 1. Live Status Card
            StatusCard(
                phase = streamState.phase,
                activeMime = streamState.activeMimeType,
                bitrateBps = streamState.currentBitrateBps,
                packetsWritten = streamState.packetsWritten,
                packetsLost = streamState.packetsLost,
                packetsRetx = streamState.packetsRetransmitted,
                localBackupFile = streamState.localBackupFile,
                lastError = streamState.lastError,
                reconnectAttempt = streamState.reconnectAttempt,
                locationText = if (locationState.hasFix) {
                    "%.5f, %.5f (±%.0fm)".format(
                        locationState.latitude,
                        locationState.longitude,
                        locationState.accuracyMeters
                    )
                } else {
                    locationState.statusMessage
                },
                profileName = app.deviceProfile.id,
                rootAvailable = rootAvailable,
                xposedState = xposedState,
                ignoringBatteryOpt = ignoringBatteryOpt
            )

            // 2. Primary Action Controls
            val toggleColor = if (isRunning) {
                ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
            } else {
                ButtonDefaults.buttonColors(containerColor = Color(0xFF2E7D32))
            }

            Button(
                onClick = {
                    if (isRunning) {
                        BlackBoxService.stop(context)
                    } else {
                        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) !=
                            PackageManager.PERMISSION_GRANTED
                        ) {
                            scope.launch {
                                snackbarHostState.showSnackbar("请先授予相机等运行权限")
                            }
                            return@Button
                        }
                        if (validation is SrtConfigValidation.Invalid) {
                            scope.launch {
                                snackbarHostState.showSnackbar(validation.reason)
                            }
                            return@Button
                        }
                        BlackBoxService.start(context)
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp),
                colors = toggleColor
            ) {
                Icon(
                    imageVector = if (isRunning) Icons.Default.Stop else Icons.Default.FiberManualRecord,
                    contentDescription = null
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    if (isRunning) "停止推流" else "开始黑匣子推流",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onHideFromRecents,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.VisibilityOff, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("隐藏界面后台运行")
                }

                OutlinedButton(
                    onClick = {
                        val perms = buildList {
                            add(Manifest.permission.CAMERA)
                            add(Manifest.permission.RECORD_AUDIO)
                            add(Manifest.permission.ACCESS_FINE_LOCATION)
                            add(Manifest.permission.ACCESS_COARSE_LOCATION)
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                add(Manifest.permission.POST_NOTIFICATIONS)
                            }
                        }.toTypedArray()
                        permissionLauncher.launch(perms)
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                            ContextCompat.checkSelfPermission(
                                context,
                                Manifest.permission.ACCESS_FINE_LOCATION
                            ) == PackageManager.PERMISSION_GRANTED &&
                            ContextCompat.checkSelfPermission(
                                context,
                                Manifest.permission.ACCESS_BACKGROUND_LOCATION
                            ) != PackageManager.PERMISSION_GRANTED
                        ) {
                            bgLocationLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
                        }
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.Security, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("一键申请权限")
                }
            }

            @SuppressLint("BatteryLife")
            OutlinedButton(
                onClick = {
                    val already = powerManager?.isIgnoringBatteryOptimizations(context.packageName) == true
                    ignoringBatteryOpt = already
                    if (already) {
                        scope.launch {
                            snackbarHostState.showSnackbar("系统电池优化已处于“不受限制”状态（零 Root）")
                        }
                    } else {
                        val intent = Intent(
                            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                            Uri.parse("package:${context.packageName}")
                        )
                        val fallback = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                        runCatching { context.startActivity(intent) }
                            .onFailure { runCatching { context.startActivity(fallback) } }
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.Shield, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text(
                    if (ignoringBatteryOpt) {
                        "系统电池优化：已不受限制（零 Root）"
                    } else {
                        "申请系统电池不受限（零 Root）"
                    }
                )
            }

            // 3. Collapsible Sections
            CollapsibleSection(title = "1. MediaMTX SRT 服务器", initiallyExpanded = true) {
                var showPass by remember { mutableStateOf(false) }

                OutlinedTextField(
                    value = settings.host,
                    onValueChange = { v -> app.configRepository.update { it.copy(host = v) } },
                    label = { Text("服务器域名或 IP (Host)") },
                    placeholder = { Text("例如 192.168.1.10 或 home.example.com") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = settings.port.toString(),
                        onValueChange = { v ->
                            v.toIntOrNull()?.let { p ->
                                app.configRepository.update { it.copy(port = p) }
                            }
                        },
                        label = { Text("UDP 端口") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = settings.latencyMs.toString(),
                        onValueChange = { v ->
                            v.toIntOrNull()?.let { l ->
                                app.configRepository.update { it.copy(latencyMs = l) }
                            }
                        },
                        label = { Text("延迟 (ms)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }

                OutlinedTextField(
                    value = settings.streamPath,
                    onValueChange = { v -> app.configRepository.update { it.copy(streamPath = v) } },
                    label = { Text("Stream Path (自动拼为 publish:<path>)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = settings.passphrase,
                    onValueChange = { v -> app.configRepository.update { it.copy(passphrase = v) } },
                    label = { Text("SRT 加密密钥 (10–79 字符，留空不加密)") },
                    singleLine = true,
                    visualTransformation = if (showPass) {
                        VisualTransformation.None
                    } else {
                        PasswordVisualTransformation()
                    },
                    supportingText = {
                        val len = settings.passphrase.length
                        if (len in 1 until SrtUriBuilder.MIN_PASSPHRASE_LENGTH ||
                            len > SrtUriBuilder.MAX_PASSPHRASE_LENGTH
                        ) {
                            Text(
                                "libsrt 要求密钥长度为 10–79 个字符（当前 $len）",
                                color = MaterialTheme.colorScheme.error
                            )
                        } else {
                            Text("对应 mediamtx.yml 中的 srtPublishPassphrase")
                        }
                    },
                    trailingIcon = {
                        OutlinedButton(onClick = { showPass = !showPass }) {
                            Text(if (showPass) "隐" else "显")
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )

                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(16 to "AES-128", 24 to "AES-192", 32 to "AES-256").forEach { (len, label) ->
                        FilterChip(
                            selected = settings.pbKeyLength == len,
                            onClick = { app.configRepository.update { it.copy(pbKeyLength = len) } },
                            label = { Text(label) }
                        )
                    }
                }

                when (validation) {
                    is SrtConfigValidation.Valid -> Text(
                        "目标地址: ${
                            validation.uriString.replace(
                                Regex("passphrase=[^&]+"),
                                "passphrase=***"
                            )
                        }",
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.primary
                    )

                    is SrtConfigValidation.Invalid -> Text(
                        validation.reason,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }

            CollapsibleSection(title = "2. 视频编码与镜头", initiallyExpanded = false) {
                Text("编码器（硬件加速）", style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = settings.codecMime == MediaFormat.MIMETYPE_VIDEO_HEVC,
                        onClick = {
                            app.configRepository.update {
                                it.copy(codecMime = MediaFormat.MIMETYPE_VIDEO_HEVC)
                            }
                        },
                        label = { Text("H.265 / HEVC (推荐)") }
                    )
                    FilterChip(
                        selected = settings.codecMime == MediaFormat.MIMETYPE_VIDEO_AVC,
                        onClick = {
                            app.configRepository.update {
                                it.copy(codecMime = MediaFormat.MIMETYPE_VIDEO_AVC)
                            }
                        },
                        label = { Text("H.264 / AVC") }
                    )
                }

                Text("分辨率 & 帧率", style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        Triple(1280, 720, "720p"),
                        Triple(1920, 1080, "1080p")
                    ).forEach { (w, h, label) ->
                        FilterChip(
                            selected = settings.width == w && settings.height == h,
                            onClick = {
                                app.configRepository.update { it.copy(width = w, height = h) }
                            },
                            label = { Text(label) }
                        )
                    }
                    listOf(15, 24, 30).forEach { fps ->
                        FilterChip(
                            selected = settings.fps == fps,
                            onClick = { app.configRepository.update { it.copy(fps = fps) } },
                            label = { Text("${fps}fps") }
                        )
                    }
                }

                val camPrefs = app.deviceProfile.cameraPreferences()
                Text(
                    if (camPrefs.preferWideAngle) {
                        "镜头与视角（支持 0.6x 超广角）"
                    } else {
                        "镜头与视角（当前设备默认 1.0x 主摄）"
                    },
                    style = MaterialTheme.typography.labelMedium
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (camPrefs.preferWideAngle) {
                        FilterChip(
                            selected = settings.cameraId == "0" && settings.zoomRatio < 0.9f,
                            onClick = {
                                app.configRepository.update { it.copy(cameraId = "0", zoomRatio = 0.6f) }
                            },
                            label = { Text("后置超广角 0.6x") }
                        )
                    }
                    FilterChip(
                        selected = settings.cameraId == "0" && settings.zoomRatio >= 0.9f,
                        onClick = {
                            app.configRepository.update { it.copy(cameraId = "0", zoomRatio = 1.0f) }
                        },
                        label = { Text("后置主摄 1.0x") }
                    )
                    FilterChip(
                        selected = settings.cameraId == "1",
                        onClick = {
                            app.configRepository.update { it.copy(cameraId = "1", zoomRatio = 1.0f) }
                        },
                        label = { Text("前置镜头") }
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = settings.startBitrateKbps.toString(),
                        onValueChange = { v ->
                            v.toIntOrNull()?.let { b ->
                                app.configRepository.update { it.copy(startBitrateKbps = b) }
                            }
                        },
                        label = { Text("起始码率(kbps)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = settings.minBitrateKbps.toString(),
                        onValueChange = { v ->
                            v.toIntOrNull()?.let { b ->
                                app.configRepository.update { it.copy(minBitrateKbps = b) }
                            }
                        },
                        label = { Text("最低(kbps)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = settings.maxBitrateKbps.toString(),
                        onValueChange = { v ->
                            v.toIntOrNull()?.let { b ->
                                app.configRepository.update { it.copy(maxBitrateKbps = b) }
                            }
                        },
                        label = { Text("最高(kbps)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }

                SettingSwitchRow(
                    title = "开启 EIS 视频防抖",
                    checked = settings.enableStabilization,
                    onCheckedChange = { c ->
                        app.configRepository.update { it.copy(enableStabilization = c) }
                    }
                )
                SettingSwitchRow(
                    title = "录制麦克风音频 (AAC)",
                    checked = settings.enableAudio,
                    onCheckedChange = { c ->
                        app.configRepository.update { it.copy(enableAudio = c) }
                    }
                )
            }

            CollapsibleSection(title = "3. 取证水印与断网容灾", initiallyExpanded = false) {
                SettingSwitchRow(
                    title = "画面烧录时间戳与 GPS 坐标水印",
                    checked = settings.enableWatermark,
                    onCheckedChange = { c ->
                        app.configRepository.update { it.copy(enableWatermark = c) }
                    }
                )
                SettingSwitchRow(
                    title = "水印附带码率/编码遥测行",
                    checked = settings.watermarkIncludeTelemetry,
                    onCheckedChange = { c ->
                        app.configRepository.update { it.copy(watermarkIncludeTelemetry = c) }
                    }
                )
                SettingSwitchRow(
                    title = "同时本地保留断流不坏档 TS 备份",
                    checked = settings.enableLocalBackup,
                    onCheckedChange = { c ->
                        app.configRepository.update { it.copy(enableLocalBackup = c) }
                    }
                )
                SettingSwitchRow(
                    title = "断网自动重连 + 切网立即唤醒",
                    checked = settings.autoReconnect,
                    onCheckedChange = { c ->
                        app.configRepository.update { it.copy(autoReconnect = c) }
                    }
                )
                SettingSwitchRow(
                    title = "LSPosed API 102 系统层内存保活（推荐，零 su）",
                    checked = settings.lsposedKeepAliveEnabled,
                    onCheckedChange = { c ->
                        app.configRepository.update { it.copy(lsposedKeepAliveEnabled = c) }
                        XposedServiceBridge.syncKeepAlivePreference(
                            enabled = c,
                            streamActive = isRunning
                        )
                    }
                )
            }

            CollapsibleSection(title = "4. 可选：无 LSPosed 时的 Root (su) 兜底", initiallyExpanded = false) {
                Text(
                    "已启用 LSPosed API 102 时无需开启此项；仅修改当前应用自身的白名单与进程参数，可随时一键还原。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                SettingSwitchRow(
                    title = "推流启动时应用 Root (su) 兜底",
                    checked = settings.applyRootKeepAlive,
                    onCheckedChange = { c ->
                        app.configRepository.update { it.copy(applyRootKeepAlive = c) }
                    }
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                val report = app.deviceProfile.rootKeepAliveAdapter()
                                    .apply(context, context.packageName, Process.myPid())
                                app.updateKeepAliveReport(report)
                                rootAvailable = report.rootAvailable
                                snackbarHostState.showSnackbar(
                                    if (report.rootAvailable) {
                                        "Root 兜底已应用 (${report.succeededCount}/${report.steps.size} 成功)"
                                    } else {
                                        "未检测到 Root (su) 权限"
                                    }
                                )
                            }
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("应用 Root 兜底")
                    }
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                val report = app.deviceProfile.rootKeepAliveAdapter()
                                    .revert(context, context.packageName)
                                app.updateKeepAliveReport(report)
                                rootAvailable = report.rootAvailable
                                snackbarHostState.showSnackbar(
                                    if (report.rootAvailable) {
                                        "Root 修改已还原 (${report.succeededCount}/${report.steps.size} 成功)"
                                    } else {
                                        "未检测到 Root (su) 权限"
                                    }
                                )
                            }
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("一键还原 Root 修改")
                    }
                }
            }

            CollapsibleSection(title = "5. 伪装常驻通知设置", initiallyExpanded = false) {
                SettingSwitchRow(
                    title = "LSPosed 通知身份伪装（替换系统图标与来源名）",
                    checked = settings.disguiseNotificationIdentity,
                    onCheckedChange = { c ->
                        app.configRepository.update { it.copy(disguiseNotificationIdentity = c) }
                        XposedServiceBridge.syncNotificationDisguisePreference(
                            enabled = c,
                            targetPackage = settings.disguiseTargetPackage,
                            customLabel = settings.disguiseAppLabel
                        )
                        BlackBoxService.refreshNotification(context)
                    }
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        Triple("com.google.android.gms", "Google Play 服务", "设备同步服务" to "正在同步设备配置与后台服务…"),
                        Triple("com.android.providers.downloads", "系统下载服务", "后台配置更新" to "正在校验增量资源与元数据…"),
                        Triple("android", "Android 系统", "系统同步服务" to "正在后台保持系统数据同步…")
                    ).forEach { (pkg, label, defaultCopy) ->
                        FilterChip(
                            selected = settings.disguiseTargetPackage == pkg,
                            onClick = {
                                app.configRepository.update {
                                    it.copy(
                                        disguiseTargetPackage = pkg,
                                        notificationTitle = defaultCopy.first,
                                        notificationText = defaultCopy.second
                                    )
                                }
                                XposedServiceBridge.syncNotificationDisguisePreference(
                                    enabled = settings.disguiseNotificationIdentity,
                                    targetPackage = pkg,
                                    customLabel = settings.disguiseAppLabel
                                )
                                BlackBoxService.refreshNotification(context)
                            },
                            label = { Text(label) }
                        )
                    }
                }
                OutlinedTextField(
                    value = settings.disguiseTargetPackage,
                    onValueChange = { v ->
                        app.configRepository.update { it.copy(disguiseTargetPackage = v) }
                        XposedServiceBridge.syncNotificationDisguisePreference(
                            enabled = settings.disguiseNotificationIdentity,
                            targetPackage = v,
                            customLabel = settings.disguiseAppLabel
                        )
                        BlackBoxService.refreshNotification(context)
                    },
                    label = { Text("伪装目标包名 (例如 com.google.android.gms)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = settings.disguiseAppLabel,
                    onValueChange = { v ->
                        app.configRepository.update { it.copy(disguiseAppLabel = v) }
                        XposedServiceBridge.syncNotificationDisguisePreference(
                            enabled = settings.disguiseNotificationIdentity,
                            targetPackage = settings.disguiseTargetPackage,
                            customLabel = v
                        )
                        BlackBoxService.refreshNotification(context)
                    },
                    label = { Text("自定义来源名（留空则自动读取目标应用名称）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = settings.notificationTitle,
                    onValueChange = { v ->
                        app.configRepository.update { it.copy(notificationTitle = v) }
                        BlackBoxService.refreshNotification(context)
                    },
                    label = { Text("通知标题（可伪装）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = settings.notificationText,
                    onValueChange = { v ->
                        app.configRepository.update { it.copy(notificationText = v) }
                        BlackBoxService.refreshNotification(context)
                    },
                    label = { Text("通知正文（可伪装）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                SettingSwitchRow(
                    title = "在通知末尾显示实时码率与状态",
                    checked = settings.showLiveStatusInNotification,
                    onCheckedChange = { c ->
                        app.configRepository.update { it.copy(showLiveStatusInNotification = c) }
                        BlackBoxService.refreshNotification(context)
                    }
                )
            }

            CollapsibleSection(title = "6. 设备适配与诊断信息", initiallyExpanded = false) {
                val ctx = app.matchContext
                Text(
                    "设备: ${ctx.brand} ${ctx.model} (${ctx.device}) | SoC: ${ctx.socModel.ifEmpty { ctx.boardPlatform }} | ROM: ${ctx.romName} ${ctx.romVersion} (API ${ctx.sdkInt})",
                    style = MaterialTheme.typography.bodySmall
                )
                Text(
                    "命中 Profile: ${app.deviceProfile.id} (priority=${app.deviceProfile.priority})",
                    style = MaterialTheme.typography.bodySmall
                )
                Text(
                    if (xposedState.connected) {
                        "LSPosed 服务: ${xposedState.frameworkName} ${xposedState.frameworkVersion} (API ${xposedState.apiVersion}) | 作用域(system): ${if (xposedState.scopeContainsSystemServer) "已勾选" else "未勾选"} | 作用域(systemui): ${if (xposedState.scopeContainsSystemUi) "已勾选" else "未勾选"} | 远程配置: ${if (xposedState.remotePrefsSupported) "支持" else "不支持"}"
                    } else {
                        "LSPosed 服务: 未连接（请在 LSPosed 中启用模块并勾选 系统框架/系统界面，然后重启）"
                    },
                    style = MaterialTheme.typography.bodySmall
                )
                if (xposedState.connected && !xposedState.scopeContainsSystemServer) {
                    OutlinedButton(
                        onClick = {
                            XposedServiceBridge.requestSystemServerScope { _, msg ->
                                scope.launch { snackbarHostState.showSnackbar(msg) }
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("向 LSPosed 请求 system 系统框架作用域")
                    }
                }
                if (xposedState.connected && !xposedState.scopeContainsSystemUi) {
                    OutlinedButton(
                        onClick = {
                            XposedServiceBridge.requestSystemUiScope { _, msg ->
                                scope.launch { snackbarHostState.showSnackbar(msg) }
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("向 LSPosed 请求 com.android.systemui 作用域（用于伪装通知）")
                    }
                }
                HorizontalDivider()
                Text("检测到的硬件视频编码器:", style = MaterialTheme.typography.labelMedium)
                hwEncoders.forEach { enc ->
                    Text(
                        "• ${enc.name} (${enc.mimeType})",
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace
                    )
                }
                if (keepAliveReport != null) {
                    HorizontalDivider()
                    Text(
                        "最近一次 Root 保活报告 (${keepAliveReport!!.adapterId}):",
                        style = MaterialTheme.typography.labelMedium
                    )
                    keepAliveReport!!.steps.forEach { step ->
                        val mark = if (step.success) "OK" else "FAIL"
                        Text(
                            "[$mark] ${step.name}: ${step.detail}",
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }
            }

            Spacer(Modifier.height(24.dp))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StatusCard(
    phase: StreamPhase,
    activeMime: String,
    bitrateBps: Int,
    packetsWritten: Long,
    packetsLost: Long,
    packetsRetx: Long,
    localBackupFile: String?,
    lastError: String?,
    reconnectAttempt: Int,
    locationText: String,
    profileName: String,
    rootAvailable: Boolean?,
    xposedState: XposedServiceState,
    ignoringBatteryOpt: Boolean
) {
    val phaseColor = when (phase) {
        StreamPhase.STREAMING -> Color(0xFF4CAF50)
        StreamPhase.CONNECTING, StreamPhase.RECONNECTING -> Color(0xFFFFB300)
        StreamPhase.ERROR -> MaterialTheme.colorScheme.error
        StreamPhase.IDLE -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    ElevatedCard(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.elevatedCardColors()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = when (phase) {
                        StreamPhase.IDLE -> "IDLE · 待机"
                        StreamPhase.CONNECTING -> "CONNECTING · 连接中"
                        StreamPhase.STREAMING -> "LIVE · 推流录制中"
                        StreamPhase.RECONNECTING -> "RECONNECTING · 第 $reconnectAttempt 次重连"
                        StreamPhase.ERROR -> "ERROR · 推流异常"
                    },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = phaseColor
                )
                if (bitrateBps > 0) {
                    Text(
                        "${bitrateBps / 1000} kbps",
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            }

            if (activeMime.isNotEmpty() || packetsWritten > 0L) {
                Text(
                    "编码: ${activeMime.ifEmpty { "-" }} | 发包: $packetsWritten | 丢包: $packetsLost | 重传: $packetsRetx",
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace
                )
            }
            Text(
                "定位: $locationText",
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace
            )
            if (localBackupFile != null) {
                Text(
                    "本地兜底: $localBackupFile",
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace
                )
            }
            if (!lastError.isNullOrBlank()) {
                Text(
                    "错误: $lastError",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }

            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                AssistChip(onClick = {}, label = { Text("Profile: $profileName") })
                AssistChip(
                    onClick = {},
                    label = {
                        Text(
                            when (rootAvailable) {
                                true -> "Root: OK"
                                false -> "Root: 未授权"
                                null -> "Root: 检测中"
                            }
                        )
                    }
                )
                AssistChip(
                    onClick = {},
                    label = {
                        Text(
                            when {
                                !xposedState.connected -> "LSPosed: 未连接"
                                xposedState.scopeContainsSystemServer ->
                                    "LSPosed API ${xposedState.apiVersion} (system ✓)"
                                else -> "LSPosed API ${xposedState.apiVersion} (缺 system 作用域)"
                            }
                        )
                    }
                )
                AssistChip(
                    onClick = {},
                    label = {
                        Text(if (ignoringBatteryOpt) "电池: 不受限" else "电池: 受限")
                    }
                )
            }
        }
    }
}

@Composable
private fun CollapsibleSection(
    title: String,
    initiallyExpanded: Boolean,
    content: @Composable () -> Unit
) {
    var expanded by remember { mutableStateOf(initiallyExpanded) }
    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                OutlinedButton(onClick = { expanded = !expanded }) {
                    Icon(
                        imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = null
                    )
                }
            }
            AnimatedVisibility(visible = expanded) {
                Column(
                    modifier = Modifier.padding(top = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    content()
                }
            }
        }
    }
}

@Composable
private fun SettingSwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            title,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier
                .weight(1f)
                .padding(end = 8.dp)
        )
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
