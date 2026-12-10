package io.blackbox.srt.ui.screens

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.SurfaceTexture
import android.view.Surface
import android.view.TextureView
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import io.blackbox.srt.config.StreamSettings
import io.blackbox.srt.stream.StreamPhase
import io.blackbox.srt.stream.StreamState
import io.blackbox.srt.ui.UiFormatters
import kotlinx.coroutines.delay

@Composable
fun FullscreenStreamPreviewOverlay(
    streamState: StreamState,
    settings: StreamSettings,
    supportsWideAngle: Boolean,
    elapsedTimeText: String,
    onAttachSurface: (Surface, Int, Int) -> Unit,
    onSurfaceSizeChanged: (Surface, Int, Int) -> Unit,
    onDetachSurface: (Surface) -> Unit,
    onExitPreview: () -> Unit,
    modifier: Modifier = Modifier
) {
    val view = LocalView.current
    val haptic = LocalHapticFeedback.current
    var showHud by remember { mutableStateOf(true) }

    val surfaceLock = remember { Any() }
    var activeSurface by remember { mutableStateOf<Surface?>(null) }

    val releasePreviewSurfaceOnce: () -> Unit = remember(surfaceLock) {
        {
            val toRelease = synchronized(surfaceLock) {
                val s = activeSurface
                activeSurface = null
                s
            }
            if (toRelease != null) {
                runCatching { onDetachSurface(toRelease) }
                runCatching { toRelease.release() }
            }
        }
    }

    BackHandler(onBack = onExitPreview)

    DisposableEffect(view) {
        val window = view.context.findActivity()?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        controller?.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller?.hide(WindowInsetsCompat.Type.systemBars())

        onDispose {
            releasePreviewSurfaceOnce()
            controller?.show(WindowInsetsCompat.Type.systemBars())
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    LaunchedEffect(showHud) {
        if (showHud) {
            delay(3_500L)
            showHud = false
        }
    }

    val lensText = UiFormatters.lensLabel(
        cameraId = settings.cameraId,
        zoomRatio = settings.zoomRatio,
        supportsWideAngle = supportsWideAngle
    )
    val bitrateText = UiFormatters.formatBitrate(streamState.currentBitrateBps)
    val resText = if (streamState.activeVideoWidth > 0 && streamState.activeVideoHeight > 0) {
        "${streamState.activeVideoWidth}×${streamState.activeVideoHeight} · "
    } else {
        ""
    }
    val isConnecting = streamState.phase == StreamPhase.CONNECTING ||
        streamState.phase == StreamPhase.RECONNECTING

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                TextureView(ctx).apply {
                    isOpaque = true
                    surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                        override fun onSurfaceTextureAvailable(
                            st: SurfaceTexture,
                            width: Int,
                            height: Int
                        ) {
                            val newSurface = Surface(st)
                            val previous = synchronized(surfaceLock) {
                                val old = activeSurface
                                activeSurface = newSurface
                                old
                            }
                            if (previous != null && previous !== newSurface) {
                                runCatching { onDetachSurface(previous) }
                                runCatching { previous.release() }
                            }
                            onAttachSurface(newSurface, width, height)
                        }

                        override fun onSurfaceTextureSizeChanged(
                            st: SurfaceTexture,
                            width: Int,
                            height: Int
                        ) {
                            val current = synchronized(surfaceLock) { activeSurface } ?: return
                            onSurfaceSizeChanged(current, width, height)
                        }

                        override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                            releasePreviewSurfaceOnce()
                            return true
                        }

                        override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit
                    }
                }
            }
        )

        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    detectTapGestures(
                        onTap = { showHud = !showHud },
                        onLongPress = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            onExitPreview()
                        }
                    )
                }
        )

        AnimatedVisibility(
            visible = showHud,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .windowInsetsPadding(WindowInsets.statusBars)
                .padding(top = 16.dp, start = 20.dp, end = 20.dp)
        ) {
            Surface(
                shape = CircleShape,
                color = Color(0xC7141812),
                contentColor = Color(0xFFF1F5EC)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(
                                if (streamState.phase == StreamPhase.STREAMING) {
                                    Color(0xFFA4D397)
                                } else {
                                    Color(0xFFFFB4AB)
                                }
                            )
                    )
                    Text(
                        text = "REC · $elapsedTimeText · $bitrateText · $resText$lensText",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }

        if (isConnecting) {
            Surface(
                shape = CircleShape,
                color = Color(0xC7141812),
                contentColor = Color(0xFFF1F5EC),
                modifier = Modifier.align(Alignment.Center)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = Color(0xFFA4D397)
                    )
                    Text(
                        text = "正在连接推流画面…",
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            }
        }

        AnimatedVisibility(
            visible = showHud,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(bottom = 24.dp, start = 20.dp, end = 20.dp)
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Surface(
                    shape = CircleShape,
                    color = Color(0xD6191D17),
                    contentColor = Color(0xFFE0E4DB)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(14.dp)
                                .clip(CircleShape)
                                .background(Color(0x4CBFF0B1)),
                            contentAlignment = Alignment.Center
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(Color(0xFFBFF0B1))
                            )
                        }
                        Text(
                            text = "长按画面任意位置退出预览",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
                Text(
                    text = "单击隐藏/显示提示 · 后台持续推流",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color(0xCC8D9388)
                )
            }
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
