package io.blackbox.srt.stream

import android.content.Context
import android.content.res.Configuration
import android.hardware.display.DisplayManager
import android.media.AudioFormat
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.net.Uri
import android.util.Log
import android.util.Range
import android.util.Size
import android.view.Display
import android.view.Surface
import androidx.core.content.ContextCompat
import androidx.core.view.DisplayCompat
import io.blackbox.srt.config.StreamSettings
import io.blackbox.srt.device.DeviceProfile
import io.blackbox.srt.device.HardwareCodecScanner
import io.blackbox.srt.overlay.WatermarkBitmapRenderer
import io.blackbox.srt.overlay.WatermarkSurfaceProcessor
import io.blackbox.srt.overlay.WatermarkSurfaceProcessorFactory
import io.github.thibaultbee.streampack.core.configuration.BitrateRegulatorConfig
import io.github.thibaultbee.streampack.core.configuration.mediadescriptor.UriMediaDescriptor
import io.github.thibaultbee.streampack.core.elements.encoders.AudioCodecConfig
import io.github.thibaultbee.streampack.core.elements.encoders.VideoCodecConfig
import io.github.thibaultbee.streampack.core.elements.endpoints.DynamicEndpointFactory
import io.github.thibaultbee.streampack.core.elements.endpoints.IEndpoint
import io.github.thibaultbee.streampack.core.elements.metrics.WithEndpointMetrics
import io.github.thibaultbee.streampack.core.elements.sources.audio.audiorecord.MicrophoneSourceFactory
import io.github.thibaultbee.streampack.core.elements.sources.video.camera.ICameraSource
import io.github.thibaultbee.streampack.core.interfaces.ICloseableStreamer
import io.github.thibaultbee.streampack.core.interfaces.IStreamer
import io.github.thibaultbee.streampack.core.pipelines.inputs.IVideoInput
import io.github.thibaultbee.streampack.core.pipelines.outputs.encoding.IConfigurableVideoEncodingPipelineOutput
import io.github.thibaultbee.streampack.core.streamers.dual.DualStreamer
import io.github.thibaultbee.streampack.core.streamers.dual.VideoOnlyDualStreamer
import io.github.thibaultbee.streampack.core.streamers.dual.cameraDualStreamer
import io.github.thibaultbee.streampack.core.streamers.dual.cameraVideoOnlyDualStreamer
import io.github.thibaultbee.streampack.core.streamers.dual.setAudioConfig
import io.github.thibaultbee.streampack.core.streamers.dual.setVideoConfig
import io.github.thibaultbee.streampack.core.streamers.single.SingleStreamer
import io.github.thibaultbee.streampack.core.streamers.single.VideoOnlySingleStreamer
import io.github.thibaultbee.streampack.core.streamers.single.cameraSingleStreamer
import io.github.thibaultbee.streampack.core.streamers.single.cameraVideoOnlySingleStreamer
import io.github.thibaultbee.streampack.ext.srt.configuration.mediadescriptor.SrtMediaDescriptor
import io.github.thibaultbee.streampack.ext.srt.elements.endpoints.SrtEndpointFactory
import io.github.thibaultbee.streampack.ext.srt.elements.endpoints.SrtEndpointMetrics
import io.github.thibaultbee.streampack.ext.srt.regulator.DummySrtBitrateRegulator
import io.github.thibaultbee.streampack.ext.srt.regulator.controllers.intervalSrtBitrateRegulatorControllerFactory
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal fun normalizeSurfaceRotation(rotation: Int): Int = when (rotation) {
    Surface.ROTATION_0,
    Surface.ROTATION_90,
    Surface.ROTATION_180,
    Surface.ROTATION_270 -> rotation
    else -> Surface.ROTATION_0
}

internal fun computeOrientedSize(width: Int, height: Int, isPortrait: Boolean): Pair<Int, Int> {
    return if (isPortrait) {
        minOf(width, height) to maxOf(width, height)
    } else {
        maxOf(width, height) to minOf(width, height)
    }
}

internal fun launchSrtDropWatcher(
    scope: CoroutineScope,
    isOpenFlow: StateFlow<Boolean>,
    isStillActive: () -> Boolean,
    dropNotified: AtomicBoolean,
    onDrop: (Throwable) -> Unit
): Job = scope.launch {
    isOpenFlow.first { !it }
    if (isStillActive() && dropNotified.compareAndSet(false, true)) {
        onDrop(IllegalStateException("SRT 连接意外断开，正在重连"))
    }
}

/**
 * StreamPack 3.2.1 implementation of [StreamEngine].
 *
 * Uses official `libsrt` (via `streampack-srt` + `srtdroid`), hardware `MediaCodec` surface
 * encoding, zero-copy GL watermark injection, SRT bitrate regulation, and optional simultaneous
 * crash-safe local MPEG-TS backup via [DualStreamer].
 */
class StreamPackEngine(
    private val context: Context,
    private val deviceProfile: DeviceProfile,
    private val bitmapRenderer: WatermarkBitmapRenderer,
    private val onUnexpectedError: (Throwable) -> Unit
) : StreamEngine {

    private val engineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val mutex = Mutex()
    private val previewLock = Any()

    private val _state = MutableStateFlow(StreamState())
    override val state: StateFlow<StreamState> = _state.asStateFlow()

    @Volatile
    private var watermarkEnabledFlag = true

    private var activeStreamer: IStreamer? = null
    private var activeProcessor: WatermarkSurfaceProcessor? = null
    private var previewSurface: Surface? = null
    private var previewWidth: Int = 0
    private var previewHeight: Int = 0
    private var throwableObserverJob: Job? = null
    private var srtOpenObserverJob: Job? = null
    private var telemetryJob: Job? = null

    override suspend fun start(settings: StreamSettings) {
        mutex.withLock {
            stopInternal()
            watermarkEnabledFlag = settings.enableWatermark

            val validated = when (val v = SrtUriBuilder.validateAndBuild(settings)) {
                is SrtConfigValidation.Valid -> v
                is SrtConfigValidation.Invalid -> {
                    _state.value = StreamState(
                        phase = StreamPhase.ERROR,
                        lastError = v.reason
                    )
                    throw IllegalArgumentException(v.reason)
                }
            }

            val encPrefs = deviceProfile.encoderPreferences()
            val resolvedMime = HardwareCodecScanner.selectHardwareMime(settings.codecMime, encPrefs)
            val displayRotation = resolveCurrentDisplayRotation(context)
            val isPortrait = resolveIsRotationPortrait(context, displayRotation)
            val (orientedW, orientedH) = computeOrientedSize(settings.width, settings.height, isPortrait)
            Log.i(TAG, "Starting stream with displayRotation=$displayRotation oriented=${orientedW}x${orientedH}")

            _state.value = _state.value.copy(
                phase = StreamPhase.CONNECTING,
                activeMimeType = resolvedMime,
                activeCameraId = settings.cameraId,
                activeVideoWidth = orientedW,
                activeVideoHeight = orientedH,
                currentBitrateBps = settings.startBitrateKbps * 1000,
                lastError = null
            )

            try {
                val processorFactory = WatermarkSurfaceProcessorFactory(
                    bitmapRenderer = bitmapRenderer,
                    isWatermarkEnabled = { watermarkEnabledFlag },
                    onProcessorCreated = ::registerActiveProcessor
                )

                val videoConfig = buildVideoConfig(settings, resolvedMime, encPrefs.keyFrameIntervalSec, encPrefs.enableIntraRefresh)
                val audioConfig = buildAudioConfig(settings)
                val srtDescriptor = SrtMediaDescriptor(SrtUriBuilder.toSrtUrl(validated))
                val regulatorFactory = intervalSrtBitrateRegulatorControllerFactory(
                    bitrateRegulatorFactory = DummySrtBitrateRegulator.Factory(),
                    bitrateRegulatorConfig = BitrateRegulatorConfig(
                        videoBitrateRange = Range(
                            settings.minBitrateKbps.coerceAtLeast(200) * 1000,
                            settings.maxBitrateKbps.coerceAtLeast(settings.minBitrateKbps) * 1000
                        ),
                        audioBitrateRange = Range(
                            settings.audioBitrateKbps * 1000,
                            settings.audioBitrateKbps * 1000
                        )
                    )
                )

                val backupFile = if (settings.enableLocalBackup) {
                    prepareLocalBackupFile(settings.maxLocalBackupFiles)
                } else {
                    null
                }

                val srtEndpointFactory = SrtEndpointFactory(coroutineDispatcher = Dispatchers.IO)
                val streamer: IStreamer = when {
                    backupFile != null && settings.enableAudio -> {
                        cameraDualStreamer(
                            context = context,
                            cameraId = settings.cameraId,
                            audioSourceFactory = MicrophoneSourceFactory(),
                            firstEndpointFactory = srtEndpointFactory,
                            secondEndpointFactory = DynamicEndpointFactory(),
                            defaultRotation = displayRotation,
                            surfaceProcessorFactory = processorFactory
                        ).also { dual ->
                            dual.setAudioConfig(audioConfig)
                            dual.setVideoConfig(videoConfig)
                            dual.first.bitrateRegulatorControllerFactory = regulatorFactory
                            dual.first.open(srtDescriptor)
                            dual.second.open(UriMediaDescriptor(Uri.fromFile(backupFile)))
                        }
                    }

                    backupFile != null && !settings.enableAudio -> {
                        cameraVideoOnlyDualStreamer(
                            context = context,
                            cameraId = settings.cameraId,
                            firstEndpointFactory = srtEndpointFactory,
                            secondEndpointFactory = DynamicEndpointFactory(),
                            defaultRotation = displayRotation,
                            surfaceProcessorFactory = processorFactory
                        ).also { dual ->
                            dual.setVideoConfig(videoConfig)
                            dual.first.bitrateRegulatorControllerFactory = regulatorFactory
                            dual.first.open(srtDescriptor)
                            dual.second.open(UriMediaDescriptor(Uri.fromFile(backupFile)))
                        }
                    }

                    settings.enableAudio -> {
                        cameraSingleStreamer(
                            context = context,
                            cameraId = settings.cameraId,
                            audioSourceFactory = MicrophoneSourceFactory(),
                            endpointFactory = srtEndpointFactory,
                            defaultRotation = displayRotation,
                            surfaceProcessorFactory = processorFactory
                        ).also { single ->
                            single.setAudioConfig(audioConfig)
                            single.setVideoConfig(videoConfig)
                            single.bitrateRegulatorControllerFactory = regulatorFactory
                            single.open(srtDescriptor)
                        }
                    }

                    else -> {
                        cameraVideoOnlySingleStreamer(
                            context = context,
                            cameraId = settings.cameraId,
                            endpointFactory = srtEndpointFactory,
                            defaultRotation = displayRotation,
                            surfaceProcessorFactory = processorFactory
                        ).also { single ->
                            single.setVideoConfig(videoConfig)
                            single.bitrateRegulatorControllerFactory = regulatorFactory
                            single.open(srtDescriptor)
                        }
                    }
                }

                activeStreamer = streamer
                val dropNotified = AtomicBoolean(false)
                applyCameraSettings(streamer, settings)

                throwableObserverJob = engineScope.launch {
                    streamer.throwableFlow.filterNotNull().collect { err ->
                        Log.e(TAG, "Streamer async error", err)
                        if (activeStreamer === streamer && dropNotified.compareAndSet(false, true)) {
                            _state.value = _state.value.copy(
                                phase = StreamPhase.ERROR,
                                lastError = err.message ?: err.javaClass.simpleName
                            )
                            onUnexpectedError(err)
                        }
                    }
                }

                streamer.startStream()
                applyCameraSettings(streamer, settings)

                _state.value = _state.value.copy(
                    phase = StreamPhase.STREAMING,
                    activeMimeType = resolvedMime,
                    activeCameraId = settings.cameraId,
                    activeVideoWidth = orientedW,
                    activeVideoHeight = orientedH,
                    localBackupFile = backupFile?.name,
                    connectedSinceMillis = System.currentTimeMillis(),
                    reconnectAttempt = 0,
                    lastError = null
                )

                val srtEndpoint = srtEndpointOf(streamer)
                if (srtEndpoint != null) {
                    srtOpenObserverJob = launchSrtDropWatcher(
                        scope = engineScope,
                        isOpenFlow = srtEndpoint.isOpenFlow,
                        isStillActive = { activeStreamer === streamer },
                        dropNotified = dropNotified
                    ) { err ->
                        Log.w(TAG, "SRT endpoint closed unexpectedly (isOpenFlow=false)")
                        _state.value = _state.value.copy(
                            phase = StreamPhase.ERROR,
                            lastError = err.message
                        )
                        onUnexpectedError(err)
                    }
                }

                startTelemetryLoop(streamer)
            } catch (c: CancellationException) {
                stopInternal()
                throw c
            } catch (t: Throwable) {
                Log.e(TAG, "Failed to start StreamPackEngine", t)
                stopInternal()
                _state.value = _state.value.copy(
                    phase = StreamPhase.ERROR,
                    lastError = t.message ?: t.javaClass.simpleName
                )
                throw t
            }
        }
    }

    override suspend fun stop() {
        mutex.withLock {
            stopInternal()
            _state.value = StreamState(phase = StreamPhase.IDLE)
        }
    }

    override suspend fun updateZoom(zoomRatio: Float) {
        val streamer = activeStreamer ?: return
        val cameraSettings = (videoInputOf(streamer)?.sourceFlow?.value as? ICameraSource)?.settings
            ?: return
        runCatching {
            val range = cameraSettings.zoom.availableRatioRange
            val clamped = zoomRatio.coerceIn(range.lower, range.upper)
            cameraSettings.zoom.setZoomRatio(clamped)
        }.onFailure { t ->
            Log.w(TAG, "Zoom update failed", t)
        }
    }

    fun updatePhaseForReconnect(attempt: Int, errorMessage: String?) {
        _state.value = _state.value.copy(
            phase = StreamPhase.RECONNECTING,
            reconnectAttempt = attempt,
            lastError = errorMessage?.takeIf { it.isNotBlank() } ?: _state.value.lastError
        )
    }

    override fun attachPreviewSurface(surface: Surface, width: Int, height: Int) {
        val processor = synchronized(previewLock) {
            previewSurface = surface
            previewWidth = width
            previewHeight = height
            activeProcessor
        }
        if (surface.isValid) {
            processor?.attachPreviewSurface(surface, width, height)
        }
    }

    override fun updatePreviewSurfaceSize(surface: Surface, width: Int, height: Int) {
        val processor = synchronized(previewLock) {
            if (previewSurface === surface) {
                previewWidth = width
                previewHeight = height
            }
            activeProcessor
        }
        processor?.updatePreviewSurfaceSize(surface, width, height)
    }

    override fun detachPreviewSurface(surface: Surface) {
        val processor = synchronized(previewLock) {
            if (previewSurface === surface) {
                previewSurface = null
                previewWidth = 0
                previewHeight = 0
            }
            activeProcessor
        }
        processor?.detachPreviewSurfaceSync(surface)
    }

    private fun registerActiveProcessor(processor: WatermarkSurfaceProcessor) {
        val (surface, w, h) = synchronized(previewLock) {
            activeProcessor = processor
            Triple(previewSurface, previewWidth, previewHeight)
        }
        if (surface != null && surface.isValid) {
            processor.attachPreviewSurface(surface, w, h)
        }
    }

    override fun release() {
        engineScope.launch {
            mutex.withLock {
                stopInternal()
            }
        }
    }

    private suspend fun stopInternal() {
        telemetryJob?.cancel()
        telemetryJob = null
        srtOpenObserverJob?.cancel()
        srtOpenObserverJob = null
        throwableObserverJob?.cancel()
        throwableObserverJob = null

        synchronized(previewLock) {
            activeProcessor = null
        }

        val streamer = activeStreamer
        activeStreamer = null
        if (streamer != null) {
            runCatching { streamer.stopStream() }
            runCatching { (streamer as? ICloseableStreamer)?.close() }
            runCatching { streamer.release() }
        }
    }

    private suspend fun applyCameraSettings(streamer: IStreamer, settings: StreamSettings) {
        val cameraSettings = (videoInputOf(streamer)?.sourceFlow?.value as? ICameraSource)?.settings
            ?: return
        runCatching {
            val range = cameraSettings.zoom.availableRatioRange
            val clamped = settings.zoomRatio.coerceIn(range.lower, range.upper)
            cameraSettings.zoom.setZoomRatio(clamped)
        }.onFailure { t ->
            Log.w(TAG, "Failed to set zoomRatio=${settings.zoomRatio}", t)
        }
        runCatching {
            cameraSettings.stabilization.setIsEnableVideo(settings.enableStabilization)
        }.onFailure { t ->
            Log.w(TAG, "Failed to set EIS stabilization=${settings.enableStabilization}", t)
        }
    }

    private fun startTelemetryLoop(streamer: IStreamer) {
        telemetryJob?.cancel()
        telemetryJob = engineScope.launch {
            while (isActive) {
                val bitrate = videoEncoderOf(streamer)?.bitrate ?: _state.value.currentBitrateBps
                val srtMetrics = srtMetricsOf(streamer)
                _state.value = _state.value.copy(
                    currentBitrateBps = bitrate,
                    packetsWritten = srtMetrics?.packetsWritten ?: _state.value.packetsWritten,
                    packetsLost = srtMetrics?.packetsWriteLost ?: _state.value.packetsLost,
                    packetsRetransmitted = srtMetrics?.packetsRetransmitted?.toLong()
                        ?: _state.value.packetsRetransmitted,
                    bytesWritten = srtMetrics?.bytesWritten ?: _state.value.bytesWritten
                )
                delay(1_000L)
            }
        }
    }

    private fun buildVideoConfig(
        settings: StreamSettings,
        mimeType: String,
        keyFrameIntervalSec: Int,
        enableIntraRefresh: Boolean
    ): VideoCodecConfig {
        return VideoCodecConfig(
            mimeType = mimeType,
            startBitrate = settings.startBitrateKbps * 1000,
            resolution = Size(settings.width, settings.height),
            fps = settings.fps,
            gopDurationInS = keyFrameIntervalSec.toFloat(),
            customize = { _: Boolean ->
                setInteger(
                    MediaFormat.KEY_BITRATE_MODE,
                    MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR
                )
                if (enableIntraRefresh) {
                    setInteger(
                        MediaFormat.KEY_INTRA_REFRESH_PERIOD,
                        (settings.fps * keyFrameIntervalSec).coerceAtLeast(15)
                    )
                }
            }
        )
    }

    private fun buildAudioConfig(settings: StreamSettings): AudioCodecConfig {
        return AudioCodecConfig(
            mimeType = MediaFormat.MIMETYPE_AUDIO_AAC,
            startBitrate = settings.audioBitrateKbps * 1000,
            sampleRate = settings.audioSampleRate,
            channelConfig = AudioFormat.CHANNEL_IN_MONO
        )
    }

    private fun resolveCurrentDisplayRotation(context: Context): Int {
        val dmRotation = (context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager)
            ?.getDisplay(Display.DEFAULT_DISPLAY)
            ?.rotation
        val rawRotation = dmRotation
            ?: runCatching { ContextCompat.getDisplayOrDefault(context).rotation }.getOrNull()
            ?: Surface.ROTATION_0
        return normalizeSurfaceRotation(rawRotation)
    }

    private fun resolveIsRotationPortrait(context: Context, rotation: Int): Boolean {
        val display = (context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager)
            ?.getDisplay(Display.DEFAULT_DISPLAY)
            ?: runCatching { ContextCompat.getDisplayOrDefault(context) }.getOrNull()
        val naturalPortrait = if (display != null) {
            val mode = DisplayCompat.getMode(context, display)
            mode.physicalWidth < mode.physicalHeight
        } else {
            context.resources.configuration.orientation != Configuration.ORIENTATION_LANDSCAPE
        }
        return if (naturalPortrait) {
            rotation == Surface.ROTATION_0 || rotation == Surface.ROTATION_180
        } else {
            rotation == Surface.ROTATION_90 || rotation == Surface.ROTATION_270
        }
    }

    private fun prepareLocalBackupFile(maxFiles: Int): File {
        val dir = context.getExternalFilesDir("recordings")
            ?: File(context.filesDir, "recordings")
        if (!dir.exists()) {
            dir.mkdirs()
        }
        val existing = dir.listFiles { f -> f.isFile && f.extension.equals("ts", ignoreCase = true) }
            ?.sortedBy { it.lastModified() }
            .orEmpty()
        val keepLimit = (maxFiles - 1).coerceAtLeast(1)
        if (existing.size > keepLimit) {
            existing.take(existing.size - keepLimit).forEach { old ->
                runCatching { old.delete() }
            }
        }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        return File(dir, "rec_$stamp.ts")
    }

    private fun videoInputOf(streamer: IStreamer): IVideoInput? = when (streamer) {
        is SingleStreamer -> streamer.videoInput
        is VideoOnlySingleStreamer -> streamer.videoInput
        is DualStreamer -> streamer.videoInput
        is VideoOnlyDualStreamer -> streamer.videoInput
        else -> null
    }

    private fun videoEncoderOf(streamer: IStreamer) = when (streamer) {
        is SingleStreamer -> streamer.videoEncoder
        is VideoOnlySingleStreamer -> streamer.videoEncoder
        is DualStreamer -> (streamer.first as? IConfigurableVideoEncodingPipelineOutput)?.videoEncoder
        is VideoOnlyDualStreamer -> streamer.first.videoEncoder
        else -> null
    }

    private fun srtEndpointOf(streamer: IStreamer): IEndpoint? = when (streamer) {
        is SingleStreamer -> streamer.endpoint
        is VideoOnlySingleStreamer -> streamer.endpoint
        is DualStreamer -> streamer.first.endpoint
        is VideoOnlyDualStreamer -> streamer.first.endpoint
        else -> null
    }

    private fun srtMetricsOf(streamer: IStreamer): SrtEndpointMetrics? {
        val endpoint = srtEndpointOf(streamer) as? WithEndpointMetrics<*> ?: return null
        return runCatching { endpoint.metrics as? SrtEndpointMetrics }.getOrNull()
    }

    companion object {
        private const val TAG = "StreamPackEngine"
    }
}
