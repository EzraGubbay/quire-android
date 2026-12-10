package com.ezragubbay.quire.core.network

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ReachabilityTest {
    private val device = MutableStateFlow(true)
    private val failures = Channel<Unit>(Channel.CONFLATED)
    private val pingTimes = mutableListOf<Long>()
    private val emitted = mutableListOf<Boolean>()
    private var results = ArrayDeque<Boolean>()
    private var lastResult = true

    private fun TestScope.start() =
        backgroundScope.launch {
            reachability(
                device,
                failures.receiveAsFlow(),
                ping = {
                    pingTimes += currentTime
                    lastResult = results.removeFirstOrNull() ?: lastResult
                    lastResult
                },
            ).collect { emitted += it }
        }

    @Test
    fun deviceOffline_emitsFalse_withoutPinging() =
        runTest {
            device.value = false
            start()
            advanceTimeBy(120_000)
            assertEquals(listOf(false), emitted)
            assertEquals(emptyList<Long>(), pingTimes)
        }

    @Test
    fun reachable_probesOnce_thenStaysIdle() =
        runTest {
            start()
            advanceTimeBy(10 * 60_000L)
            assertEquals(listOf(0L), pingTimes)
            assertEquals(listOf(true), emitted)
        }

    @Test
    fun unreachable_retriesWithBackoff() =
        runTest {
            lastResult = false
            start()
            advanceTimeBy(90_001)
            assertEquals(listOf(0L, 2_000L, 6_000L, 14_000L, 30_000L, 60_000L, 90_000L), pingTimes)
            assertEquals(listOf(false), emitted)
        }

    @Test
    fun recovery_emitsTrue_andResetsBackoff() =
        runTest {
            results = ArrayDeque(listOf(false, false, true))
            start()
            advanceTimeBy(6_001)
            assertEquals(listOf(false, true), emitted)
            assertEquals(listOf(0L, 2_000L, 6_000L), pingTimes)

            lastResult = false
            failures.send(Unit)
            runCurrent()
            advanceTimeBy(2_001)
            // Backoff restarted from the initial delay after the success.
            assertEquals(listOf(0L, 2_000L, 6_000L, 6_001L, 8_001L), pingTimes)
        }

    @Test
    fun failureSignal_reprobesImmediately() =
        runTest {
            start()
            advanceTimeBy(5_000)
            lastResult = false
            failures.send(Unit)
            runCurrent()
            assertEquals(listOf(0L, 5_000L), pingTimes)
            assertEquals(listOf(true, false), emitted)
        }

    @Test
    fun deviceReconnect_reprobesImmediately() =
        runTest {
            start()
            advanceTimeBy(1_000)
            device.value = false
            runCurrent()
            advanceTimeBy(4_000)
            device.value = true
            runCurrent()
            assertEquals(listOf(0L, 5_000L), pingTimes)
            assertEquals(listOf(true, false, true), emitted)
        }

    @Test
    fun deviceLost_emitsFalse_andStopsBackoff() =
        runTest {
            lastResult = false
            start()
            advanceTimeBy(3_000)
            device.value = false
            runCurrent()
            advanceTimeBy(120_000)
            assertEquals(listOf(0L, 2_000L), pingTimes)
            assertEquals(listOf(false), emitted)
        }

    @Test
    fun cancellingTheCollector_stopsProbing() =
        runTest {
            lastResult = false
            val job = start()
            advanceTimeBy(3_000)
            job.cancel()
            advanceUntilIdle()
            assertEquals(listOf(0L, 2_000L), pingTimes)
        }
}
