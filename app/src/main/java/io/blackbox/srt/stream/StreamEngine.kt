package io.blackbox.srt.stream

import android.view.Surface
import io.blackbox.srt.config.StreamSettings
import kotlinx.coroutines.flow.StateFlow

enum class StreamPhase {
    IDLE,
    CONNECTING,
    STREAMING,
    RECONNECTING,
    ERROR
}

data class StreamState(
    val phase: StreamPhase = StreamPhase.IDLE,
    val activeMimeType: String = "",
    val activeCameraId: String = "",
    val activeVideoWidth: Int = 0,
    val activeVideoHeight: Int = 0,
    val currentBitrateBps: Int = 0,
    val packetsWritten: Long = 0L,
    val packetsLost: Long = 0L,
    val packetsRetransmitted: Long = 0L,
    val bytesWritten: Long = 0L,
    val localBackupFile: String? = null,
    val connectedSinceMillis: Long = 0L,
    val reconnectAttempt: Int = 0,
    val lastError: String? = null
)

/**
 * Engine abstraction so StreamPack can be swapped or mocked cleanly in tests.
 */
interface StreamEngine {
    val state: StateFlow<StreamState>
    suspend fun start(settings: StreamSettings)
    suspend fun stop()
    suspend fun updateZoom(zoomRatio: Float)
    fun attachPreviewSurface(surface: Surface, width: Int, height: Int) {}
    fun updatePreviewSurfaceSize(surface: Surface, width: Int, height: Int) {}
    fun detachPreviewSurface(surface: Surface) {}
    fun release()
}
