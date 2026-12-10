package io.blackbox.srt.stream

import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SrtDropWatcherTest {

    @Test
    fun `emits drop once when isOpenFlow becomes false while active`() = runBlocking {
        val isOpenFlow = MutableStateFlow(true)
        val dropNotified = AtomicBoolean(false)
        val calls = AtomicInteger(0)
        val triggered = CompletableDeferred<Throwable>()

        val job = launchSrtDropWatcher(
            scope = this,
            isOpenFlow = isOpenFlow,
            isStillActive = { true },
            dropNotified = dropNotified
        ) { err ->
            calls.incrementAndGet()
            triggered.complete(err)
        }

        isOpenFlow.value = false
        val err = withTimeout(2_000L) { triggered.await() }
        job.join()

        assertTrue(err is IllegalStateException)
        assertEquals("SRT 连接意外断开，正在重连", err.message)
        assertEquals(1, calls.get())
        assertTrue(dropNotified.get())
    }

    @Test
    fun `does not fire when dropNotified is already true`() = runBlocking {
        val isOpenFlow = MutableStateFlow(true)
        val dropNotified = AtomicBoolean(true)
        val calls = AtomicInteger(0)

        val job = launchSrtDropWatcher(
            scope = this,
            isOpenFlow = isOpenFlow,
            isStillActive = { true },
            dropNotified = dropNotified
        ) {
            calls.incrementAndGet()
        }

        isOpenFlow.value = false
        job.join()

        assertEquals(0, calls.get())
    }

    @Test
    fun `does not fire when session is no longer active`() = runBlocking {
        val isOpenFlow = MutableStateFlow(true)
        val dropNotified = AtomicBoolean(false)
        val calls = AtomicInteger(0)

        val job = launchSrtDropWatcher(
            scope = this,
            isOpenFlow = isOpenFlow,
            isStillActive = { false },
            dropNotified = dropNotified
        ) {
            calls.incrementAndGet()
        }

        isOpenFlow.value = false
        job.join()

        assertEquals(0, calls.get())
        assertTrue(!dropNotified.get())
    }
}
