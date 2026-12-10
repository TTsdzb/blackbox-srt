package io.blackbox.srt.stream

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Manages exponential-backoff retries (1s -> 2s -> 4s -> 8s -> 10s cap) and supports
 * instant wakeup when the OS notifies that network connectivity returned or switched.
 */
class ReconnectController(
    private val scope: CoroutineScope,
    private val initialDelayMs: Long = 1_000L,
    private val maxDelayMs: Long = 10_000L,
    private val stableConnectionResetMs: Long = 10_000L,
    private val nowMs: () -> Long = { System.currentTimeMillis() },
    private val sleepFn: suspend (Long) -> Unit = { delay(it) }
) {
    private val _attempt = MutableStateFlow(0)
    val attempt: StateFlow<Int> = _attempt.asStateFlow()

    private var activeJob: Job? = null
    private var lastConnectedAtMs: Long = 0L

    fun markConnected() {
        lastConnectedAtMs = nowMs()
    }

    fun resetIfStable() {
        if (lastConnectedAtMs > 0L && (nowMs() - lastConnectedAtMs) >= stableConnectionResetMs) {
            _attempt.value = 0
        }
    }

    fun computeDelayMs(attemptNumber: Int): Long {
        if (attemptNumber <= 1) return initialDelayMs
        val shift = (attemptNumber - 1).coerceAtMost(10)
        val raw = initialDelayMs * (1L shl shift)
        return raw.coerceAtMost(maxDelayMs)
    }

    fun scheduleReconnect(
        onWaiting: (attempt: Int, delayMs: Long) -> Unit = { _, _ -> },
        action: suspend () -> Boolean
    ) {
        activeJob?.cancel()
        activeJob = scope.launch {
            resetIfStable()
            while (true) {
                val nextAttempt = _attempt.value + 1
                _attempt.value = nextAttempt
                val waitMs = computeDelayMs(nextAttempt)
                onWaiting(nextAttempt, waitMs)
                try {
                    sleepFn(waitMs)
                } catch (c: CancellationException) {
                    throw c
                }
                val ok = try {
                    action()
                } catch (c: CancellationException) {
                    throw c
                } catch (_: Throwable) {
                    false
                }
                if (ok) {
                    markConnected()
                    break
                }
            }
        }
    }

    /**
     * Cancels pending backoff sleep and triggers [action] immediately (e.g., on NetworkCallback).
     */
    fun triggerImmediate(
        onWaiting: (attempt: Int, delayMs: Long) -> Unit = { _, _ -> },
        action: suspend () -> Boolean
    ) {
        activeJob?.cancel()
        activeJob = scope.launch {
            val nextAttempt = _attempt.value + 1
            _attempt.value = nextAttempt
            val ok = try {
                action()
            } catch (c: CancellationException) {
                throw c
            } catch (_: Throwable) {
                false
            }
            if (ok) {
                markConnected()
            } else {
                scheduleReconnect(onWaiting, action)
            }
        }
    }

    fun cancel() {
        activeJob?.cancel()
        activeJob = null
        _attempt.value = 0
        lastConnectedAtMs = 0L
    }
}
