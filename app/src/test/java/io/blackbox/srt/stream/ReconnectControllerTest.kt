package io.blackbox.srt.stream

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ReconnectControllerTest {

    @Test
    fun `exponential backoff caps at max delay`() = runTest {
        val ctrl = ReconnectController(this)
        assertEquals(1_000L, ctrl.computeDelayMs(1))
        assertEquals(2_000L, ctrl.computeDelayMs(2))
        assertEquals(4_000L, ctrl.computeDelayMs(3))
        assertEquals(8_000L, ctrl.computeDelayMs(4))
        assertEquals(10_000L, ctrl.computeDelayMs(5))
        assertEquals(10_000L, ctrl.computeDelayMs(10))
    }

    @Test
    fun `scheduleReconnect retries until action returns true`() = runTest(StandardTestDispatcher()) {
        val sleeps = mutableListOf<Long>()
        val ctrl = ReconnectController(
            scope = this,
            sleepFn = { ms -> sleeps.add(ms) }
        )

        var calls = 0
        ctrl.scheduleReconnect {
            calls++
            calls >= 3
        }
        advanceUntilIdle()

        assertEquals(3, calls)
        assertEquals(listOf(1_000L, 2_000L, 4_000L), sleeps)
    }
}
