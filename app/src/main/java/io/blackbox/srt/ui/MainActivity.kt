package io.blackbox.srt.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.os.Process
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FiberManualRecord
import androidx.compose.material.icons.rounded.RadioButtonChecked
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import io.blackbox.srt.BlackBoxApp
import io.blackbox.srt.config.StreamSettings
import io.blackbox.srt.device.HardwareCodecScanner
import io.blackbox.srt.device.root.RootShell
import io.blackbox.srt.service.BlackBoxService
import io.blackbox.srt.stream.SrtConfigValidation
import io.blackbox.srt.stream.SrtUriBuilder
import io.blackbox.srt.stream.StreamPhase
import io.blackbox.srt.ui.components.HeroRecordingCard
import io.blackbox.srt.ui.components.PrimaryActionRow
import io.blackbox.srt.ui.components.QuickControlTilesGrid
import io.blackbox.srt.ui.components.QuietGuardBanner
import io.blackbox.srt.ui.screens.AdvancedDiagnosticsSheet
import io.blackbox.srt.ui.screens.CaptureContent
import io.blackbox.srt.ui.screens.FullscreenStreamPreviewOverlay
import io.blackbox.srt.ui.screens.NotificationCopySheet
import io.blackbox.srt.ui.screens.SrtServerEditSheet
import io.blackbox.srt.ui.screens.StealthContent
import io.blackbox.srt.ui.screens.TabletOverviewSheet
import io.blackbox.srt.ui.screens.TelemetryDetailSheet
import io.blackbox.srt.ui.theme.BlackBoxTheme
import io.blackbox.srt.xposed.XposedServiceBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class NavDestination(
    val label: String,
    val icon: ImageVector
) {
    MONITOR("录制", Icons.Rounded.RadioButtonChecked),
    CAPTURE("配置", Icons.Rounded.Tune),
    STEALTH("守护", Icons.Rounded.Shield)
}

class MainActivity : ComponentActivity() {

    private var permissionRevision by mutableIntStateOf(0)

    private val multiplePermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            permissionRevision++
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                hasForegroundLocationPermissions() &&
                !hasBackgroundLocationPermission()
            ) {
                Toast.makeText(
                    this,
                    "请在系统位置权限中选择“始终允许”以保障熄屏定位",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }

    private val backgroundLocationLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) {
            permissionRevision++
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        val app = application as BlackBoxApp
        setContent {
            BlackBoxTheme {
                BlackBoxMainRoute(
                    app = app,
                    permissionRevision = permissionRevision,
                    onRequestCapturePermissions = { requestCoreCapturePermissions() },
                    onRequestLocationPermissions = { requestLocationFlowPermissions() },
                    onRequestNotificationPermission = { requestPostNotificationPermission() },
                    onRequestBatteryExemption = { openBatteryOptimizationPrompt() },
                    onHideFromRecents = { finishAndRemoveTask() },
                    isChangingConfigurations = { isChangingConfigurations }
                )
            }
        }
    }

    private fun hasForegroundLocationPermissions(): Boolean {
        return ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun hasBackgroundLocationPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.ACCESS_BACKGROUND_LOCATION
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    private fun requestCoreCapturePermissions() {
        val needed = buildList {
            if (ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.CAMERA)
                != PackageManager.PERMISSION_GRANTED
            ) {
                add(Manifest.permission.CAMERA)
            }
            if (ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED
            ) {
                add(Manifest.permission.RECORD_AUDIO)
            }
            if (!hasForegroundLocationPermissions()) {
                add(Manifest.permission.ACCESS_FINE_LOCATION)
                add(Manifest.permission.ACCESS_COARSE_LOCATION)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(
                    this@MainActivity,
                    Manifest.permission.POST_NOTIFICATIONS
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        if (needed.isNotEmpty()) {
            multiplePermissionLauncher.launch(needed.toTypedArray())
        }
    }

    private fun requestLocationFlowPermissions() {
        if (!hasForegroundLocationPermissions()) {
            multiplePermissionLauncher.launch(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                )
            )
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && !hasBackgroundLocationPermission()) {
            backgroundLocationLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        }
    }

    private fun requestPostNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            multiplePermissionLauncher.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
        }
    }

    private fun openBatteryOptimizationPrompt() {
        val directIntent = Intent(
            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            Uri.parse("package:$packageName")
        )
        runCatching { startActivity(directIntent) }
            .onFailure {
                runCatching {
                    startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                }
            }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BlackBoxMainRoute(
    app: BlackBoxApp,
    permissionRevision: Int,
    onRequestCapturePermissions: () -> Unit,
    onRequestLocationPermissions: () -> Unit,
    onRequestNotificationPermission: () -> Unit,
    onRequestBatteryExemption: () -> Unit,
    onHideFromRecents: () -> Unit,
    isChangingConfigurations: () -> Boolean
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current

    val settings by app.configRepository.settings.collectAsState()
    val streamState by BlackBoxService.streamState.collectAsState()
    val locationState by BlackBoxService.locationState.collectAsState()
    val isServiceRunning by BlackBoxService.isServiceRunning.collectAsState()
    val keepAliveReport by app.keepAliveReport.collectAsState()
    val xposedState by XposedServiceBridge.state.collectAsState()

    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    var showSrtSheet by remember { mutableStateOf(false) }
    var showNotificationCopySheet by remember { mutableStateOf(false) }
    var showTelemetrySheet by remember { mutableStateOf(false) }
    var showDiagnosticsSheet by remember { mutableStateOf(false) }
    var showFullscreenPreview by rememberSaveable { mutableStateOf(false) }

    var rootAvailable by remember { mutableStateOf(false) }
    var encoders by remember { mutableStateOf<List<String>>(emptyList()) }
    var resumeTick by remember { mutableIntStateOf(0) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    resumeTick++
                    XposedServiceBridge.refreshScope()
                }
                Lifecycle.Event.ON_STOP -> {
                    if (!isChangingConfigurations()) {
                        showFullscreenPreview = false
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(Unit) {
        XposedServiceBridge.refreshScope()
        val (hasRoot, hwEncoders) = withContext(Dispatchers.IO) {
            val encoderLines = HardwareCodecScanner.listVideoEncoders()
                .sortedByDescending { it.isHardwareAccelerated }
                .map { info ->
                    val tag = if (info.isHardwareAccelerated) "HW" else "SW"
                    "[$tag] ${info.mimeType} · ${info.name}"
                }
            RootShell.isRootAvailable() to encoderLines
        }
        rootAvailable = hasRoot
        encoders = hwEncoders
    }

    val permissionState = remember(permissionRevision, resumeTick) {
        readRuntimeChecks(context)
    }

    val isActivePhase = isServiceRunning ||
        streamState.phase == StreamPhase.CONNECTING ||
        streamState.phase == StreamPhase.STREAMING ||
        streamState.phase == StreamPhase.RECONNECTING

    LaunchedEffect(isActivePhase) {
        if (!isActivePhase) {
            showFullscreenPreview = false
        }
    }

    var nowMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val bitrateHistory = remember { mutableStateListOf<Float>() }

    LaunchedEffect(isActivePhase, streamState.connectedSinceMillis) {
        if (!isActivePhase) {
            bitrateHistory.clear()
            return@LaunchedEffect
        }
        while (true) {
            nowMillis = System.currentTimeMillis()
            val normalized = if (streamState.currentBitrateBps > 0) {
                (streamState.currentBitrateBps / 6_000_000f).coerceIn(0.12f, 1.0f)
            } else {
                0.08f
            }
            bitrateHistory.add(normalized)
            while (bitrateHistory.size > 18) {
                bitrateHistory.removeAt(0)
            }
            delay(1_000L)
        }
    }

    val saveAndSyncSettings: (StreamSettings) -> Unit = { updated ->
        app.configRepository.replace(updated)
        XposedServiceBridge.syncKeepAlivePreference(updated.lsposedKeepAliveEnabled, isServiceRunning)
        XposedServiceBridge.syncNotificationDisguisePreference(
            enabled = updated.disguiseNotificationIdentity,
            targetPackage = updated.disguiseTargetPackage,
            customLabel = updated.disguiseAppLabel
        )
        if (isServiceRunning) {
            BlackBoxService.refreshNotification(context)
        }
    }

    val toggleRecording: () -> Unit = {
        if (isActivePhase) {
            BlackBoxService.stop(context)
        } else {
            val checks = readRuntimeChecks(context)
            if (!checks.hasCoreCapturePermissions || !checks.hasForegroundLocation) {
                onRequestCapturePermissions()
                Toast.makeText(context, "请先授予相机、麦克风与位置权限", Toast.LENGTH_SHORT).show()
            } else {
                when (val validation = SrtUriBuilder.validateAndBuild(settings)) {
                    is SrtConfigValidation.Invalid -> {
                        Toast.makeText(context, validation.reason, Toast.LENGTH_LONG).show()
                        showSrtSheet = true
                    }
                    is SrtConfigValidation.Valid -> {
                        BlackBoxService.start(context)
                    }
                }
            }
        }
    }

    val supportsWideAngle = app.deviceProfile.cameraPreferences().preferWideAngle
    val elapsedText = UiFormatters.formatElapsedTimer(streamState.connectedSinceMillis, nowMillis)
    val deviceBadge = UiFormatters.shortDeviceBadge(Build.MANUFACTURER, Build.MODEL)
    val guardSummary = UiFormatters.guardBannerSummary(
        xposedConnected = xposedState.connected && xposedState.scopeContainsSystemServer,
        rootAvailable = rootAvailable,
        notificationsAllowed = permissionState.hasNotificationPermission,
        batteryUnrestricted = permissionState.isBatteryUnrestricted
    )

    val cycleLens: () -> Unit = {
        val (nextCam, nextZoom) = UiFormatters.cycleLensOption(
            currentCameraId = settings.cameraId,
            currentZoom = settings.zoomRatio,
            supportsWideAngle = supportsWideAngle
        )
        saveAndSyncSettings(settings.copy(cameraId = nextCam, zoomRatio = nextZoom))
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val isWideLayout = maxWidth >= 600.dp

        if (isWideLayout) {
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = MaterialTheme.colorScheme.surface
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .windowInsetsPadding(WindowInsets.safeDrawing)
                ) {
                    NavigationRail(
                        containerColor = MaterialTheme.colorScheme.surface,
                        header = {
                            FloatingActionButton(
                                onClick = toggleRecording,
                                containerColor = if (isActivePhase) {
                                    MaterialTheme.colorScheme.errorContainer
                                } else {
                                    MaterialTheme.colorScheme.primaryContainer
                                },
                                contentColor = if (isActivePhase) {
                                    MaterialTheme.colorScheme.onErrorContainer
                                } else {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                },
                                modifier = Modifier.padding(top = 8.dp, bottom = 12.dp)
                            ) {
                                Icon(
                                    imageVector = if (isActivePhase) Icons.Rounded.Stop else Icons.Rounded.FiberManualRecord,
                                    contentDescription = if (isActivePhase) "停止录制" else "开始录制"
                                )
                            }
                        }
                    ) {
                        NavDestination.entries.forEachIndexed { index, dest ->
                            NavigationRailItem(
                                selected = selectedTab == index,
                                onClick = { selectedTab = index },
                                icon = { Icon(dest.icon, contentDescription = dest.label) },
                                label = { Text(dest.label) }
                            )
                        }
                        Spacer(modifier = Modifier.weight(1f))
                        DeviceBadgePill(
                            text = deviceBadge,
                            modifier = Modifier.padding(bottom = 12.dp)
                        )
                    }

                    Column(
                        modifier = Modifier
                            .weight(0.47f)
                            .fillMaxHeight()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 20.dp, vertical = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "BlackBox SRT",
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            DeviceBadgePill(text = app.deviceProfile.displayName)
                        }

                        HeroRecordingCard(
                            streamState = streamState,
                            locationState = locationState,
                            settings = settings,
                            isServiceRunning = isServiceRunning,
                            elapsedTimeText = elapsedText,
                            bitrateHistory = bitrateHistory,
                            onClick = { showTelemetrySheet = true }
                        )

                        PrimaryActionRow(
                            isRunning = isActivePhase,
                            onToggleStream = toggleRecording,
                            onOpenPreview = { showFullscreenPreview = true },
                            onHideFromRecents = onHideFromRecents
                        )

                        QuickControlTilesGrid(
                            settings = settings,
                            supportsWideAngle = supportsWideAngle,
                            onCycleLens = cycleLens,
                            onToggleAudio = {
                                saveAndSyncSettings(settings.copy(enableAudio = !settings.enableAudio))
                            },
                            onToggleWatermark = {
                                saveAndSyncSettings(settings.copy(enableWatermark = !settings.enableWatermark))
                            },
                            onToggleLocalBackup = {
                                saveAndSyncSettings(settings.copy(enableLocalBackup = !settings.enableLocalBackup))
                            }
                        )

                        QuietGuardBanner(
                            summary = guardSummary,
                            onClick = { selectedTab = NavDestination.STEALTH.ordinal }
                        )
                    }

                    Surface(
                        modifier = Modifier
                            .weight(0.53f)
                            .fillMaxHeight()
                            .padding(top = 12.dp, end = 16.dp, bottom = 16.dp),
                        shape = RoundedCornerShape(32.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .padding(24.dp)
                        ) {
                            when (NavDestination.entries[selectedTab]) {
                                NavDestination.MONITOR -> TabletOverviewSheet(
                                    settings = settings,
                                    streamState = streamState,
                                    hasCorePermissions = permissionState.hasCoreCapturePermissions &&
                                        permissionState.hasForegroundLocation,
                                    isBatteryUnrestricted = permissionState.isBatteryUnrestricted,
                                    xposedState = xposedState,
                                    onEditNotificationCopy = { showNotificationCopySheet = true },
                                    onEditRelay = { showSrtSheet = true },
                                    onGoToCaptureTab = { selectedTab = NavDestination.CAPTURE.ordinal },
                                    onGoToStealthTab = { selectedTab = NavDestination.STEALTH.ordinal }
                                )
                                NavDestination.CAPTURE -> CaptureContent(
                                    settings = settings,
                                    onEditRelay = { showSrtSheet = true },
                                    onUpdateSettings = saveAndSyncSettings
                                )
                                NavDestination.STEALTH -> StealthContent(
                                    settings = settings,
                                    streamState = streamState,
                                    hasCoreCapturePermissions = permissionState.hasCoreCapturePermissions,
                                    hasLocationPermissions = permissionState.hasForegroundLocation &&
                                        permissionState.hasBackgroundLocation,
                                    hasNotificationPermission = permissionState.hasNotificationPermission,
                                    isBatteryUnrestricted = permissionState.isBatteryUnrestricted,
                                    rootAvailable = rootAvailable,
                                    xposedState = xposedState,
                                    onEditNotificationCopy = { showNotificationCopySheet = true },
                                    onUpdateSettings = saveAndSyncSettings,
                                    onRequestCapturePermissions = onRequestCapturePermissions,
                                    onRequestLocationPermissions = onRequestLocationPermissions,
                                    onRequestNotificationPermission = onRequestNotificationPermission,
                                    onRequestBatteryExemption = onRequestBatteryExemption,
                                    onOpenAdvancedDiagnostics = { showDiagnosticsSheet = true }
                                )
                            }
                        }
                    }
                }
            }
        } else {
            Scaffold(
                containerColor = MaterialTheme.colorScheme.surface,
                topBar = {
                    CenterAlignedTopAppBar(
                        title = {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = "BlackBox SRT",
                                    style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.SemiBold
                                )
                                DeviceBadgePill(text = deviceBadge)
                            }
                        },
                        colors = TopAppBarDefaults.centerAlignedTopAppBarColors(
                            containerColor = MaterialTheme.colorScheme.surface
                        )
                    )
                },
                bottomBar = {
                    NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
                        NavDestination.entries.forEachIndexed { index, dest ->
                            NavigationBarItem(
                                selected = selectedTab == index,
                                onClick = { selectedTab = index },
                                icon = { Icon(dest.icon, contentDescription = dest.label) },
                                label = { Text(dest.label) }
                            )
                        }
                    }
                }
            ) { innerPadding ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 20.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        when (NavDestination.entries[selectedTab]) {
                            NavDestination.MONITOR -> {
                                HeroRecordingCard(
                                    streamState = streamState,
                                    locationState = locationState,
                                    settings = settings,
                                    isServiceRunning = isServiceRunning,
                                    elapsedTimeText = elapsedText,
                                    bitrateHistory = bitrateHistory,
                                    onClick = { showTelemetrySheet = true }
                                )
                                PrimaryActionRow(
                                    isRunning = isActivePhase,
                                    onToggleStream = toggleRecording,
                                    onOpenPreview = { showFullscreenPreview = true },
                                    onHideFromRecents = onHideFromRecents
                                )
                                QuickControlTilesGrid(
                                    settings = settings,
                                    supportsWideAngle = supportsWideAngle,
                                    onCycleLens = cycleLens,
                                    onToggleAudio = {
                                        saveAndSyncSettings(settings.copy(enableAudio = !settings.enableAudio))
                                    },
                                    onToggleWatermark = {
                                        saveAndSyncSettings(settings.copy(enableWatermark = !settings.enableWatermark))
                                    },
                                    onToggleLocalBackup = {
                                        saveAndSyncSettings(settings.copy(enableLocalBackup = !settings.enableLocalBackup))
                                    }
                                )
                                QuietGuardBanner(
                                    summary = guardSummary,
                                    onClick = { selectedTab = NavDestination.STEALTH.ordinal }
                                )
                            }
                            NavDestination.CAPTURE -> CaptureContent(
                                settings = settings,
                                onEditRelay = { showSrtSheet = true },
                                onUpdateSettings = saveAndSyncSettings
                            )
                            NavDestination.STEALTH -> StealthContent(
                                settings = settings,
                                streamState = streamState,
                                hasCoreCapturePermissions = permissionState.hasCoreCapturePermissions,
                                hasLocationPermissions = permissionState.hasForegroundLocation &&
                                    permissionState.hasBackgroundLocation,
                                hasNotificationPermission = permissionState.hasNotificationPermission,
                                isBatteryUnrestricted = permissionState.isBatteryUnrestricted,
                                rootAvailable = rootAvailable,
                                xposedState = xposedState,
                                onEditNotificationCopy = { showNotificationCopySheet = true },
                                onUpdateSettings = saveAndSyncSettings,
                                onRequestCapturePermissions = onRequestCapturePermissions,
                                onRequestLocationPermissions = onRequestLocationPermissions,
                                onRequestNotificationPermission = onRequestNotificationPermission,
                                onRequestBatteryExemption = onRequestBatteryExemption,
                                onOpenAdvancedDiagnostics = { showDiagnosticsSheet = true }
                            )
                        }
                    }
                }
            }
        }

        if (showFullscreenPreview && isActivePhase) {
            FullscreenStreamPreviewOverlay(
                streamState = streamState,
                settings = settings,
                supportsWideAngle = supportsWideAngle,
                elapsedTimeText = elapsedText,
                onAttachSurface = BlackBoxService::attachPreviewSurface,
                onSurfaceSizeChanged = BlackBoxService::updatePreviewSurfaceSize,
                onDetachSurface = BlackBoxService::detachPreviewSurface,
                onExitPreview = { showFullscreenPreview = false }
            )
        }
    }

    if (showSrtSheet) {
        SrtServerEditSheet(
            settings = settings,
            onDismiss = { showSrtSheet = false },
            onSave = { updated ->
                saveAndSyncSettings(updated)
                showSrtSheet = false
                Toast.makeText(context, "SRT 中转配置已保存", Toast.LENGTH_SHORT).show()
            }
        )
    }

    if (showNotificationCopySheet) {
        NotificationCopySheet(
            settings = settings,
            onDismiss = { showNotificationCopySheet = false },
            onSave = { updated ->
                saveAndSyncSettings(updated)
                showNotificationCopySheet = false
                Toast.makeText(context, "通知伪装文案已更新", Toast.LENGTH_SHORT).show()
            }
        )
    }

    if (showTelemetrySheet) {
        TelemetryDetailSheet(
            streamState = streamState,
            locationState = locationState,
            settings = settings,
            onDismiss = { showTelemetrySheet = false }
        )
    }

    if (showDiagnosticsSheet) {
        val adapter = remember(app.deviceProfile) { app.deviceProfile.rootKeepAliveAdapter() }
        AdvancedDiagnosticsSheet(
            deviceProfileName = app.deviceProfile.displayName,
            adapterId = adapter.id,
            rootAvailable = rootAvailable,
            settings = settings,
            keepAliveReport = keepAliveReport,
            xposedState = xposedState,
            encoders = encoders,
            onToggleRootKeepAlive = { enabled ->
                saveAndSyncSettings(settings.copy(applyRootKeepAlive = enabled))
            },
            onApplyRootKeepAlive = {
                scope.launch {
                    val report = adapter.apply(
                        context = context.applicationContext,
                        packageName = context.packageName,
                        pid = Process.myPid()
                    )
                    app.updateKeepAliveReport(report)
                }
            },
            onRevertRootKeepAlive = {
                scope.launch {
                    val report = adapter.revert(
                        context = context.applicationContext,
                        packageName = context.packageName
                    )
                    app.updateKeepAliveReport(report)
                }
            },
            onRefreshXposed = { XposedServiceBridge.refreshScope() },
            onDismiss = { showDiagnosticsSheet = false }
        )
    }
}

@Composable
private fun DeviceBadgePill(
    text: String,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = CircleShape,
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
        )
    }
}

private data class RuntimeChecks(
    val hasCoreCapturePermissions: Boolean,
    val hasForegroundLocation: Boolean,
    val hasBackgroundLocation: Boolean,
    val hasNotificationPermission: Boolean,
    val isBatteryUnrestricted: Boolean
)

private fun readRuntimeChecks(context: Context): RuntimeChecks {
    val hasCamera = ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.CAMERA
    ) == PackageManager.PERMISSION_GRANTED
    val hasAudio = ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.RECORD_AUDIO
    ) == PackageManager.PERMISSION_GRANTED
    val hasFineLocation = ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.ACCESS_FINE_LOCATION
    ) == PackageManager.PERMISSION_GRANTED
    val hasBackgroundLocation = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_BACKGROUND_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
    } else {
        true
    }
    val hasNotification = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
    } else {
        true
    }
    val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
    val isBatteryUnrestricted = powerManager?.isIgnoringBatteryOptimizations(context.packageName) == true

    return RuntimeChecks(
        hasCoreCapturePermissions = hasCamera && hasAudio,
        hasForegroundLocation = hasFineLocation,
        hasBackgroundLocation = hasBackgroundLocation,
        hasNotificationPermission = hasNotification,
        isBatteryUnrestricted = isBatteryUnrestricted
    )
}
