package io.github.blackwellcode.streamvault.live

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import io.github.blackwellcode.streamvault.data.LiveResult
import java.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class StreamInfoTrackerTest {

    private val startedAt = Instant.parse("2026-12-08T09:00:00Z")
    private val info = StreamInfo(title = "T", startedAt = startedAt, live = true)

    /** Advances virtual time and also runs the tasks due exactly then. */
    private fun TestScope.step(ms: Long) {
        if (ms > 0) advanceTimeBy(ms)
        runCurrent()
    }

    @Test
    fun firstFetchHappensImmediately() = runTest {
        var calls = 0
        val tracker = StreamInfoTracker(backgroundScope, { _ -> calls += 1; LiveResult.Ok(info) })
        tracker.start("demo")
        step(0)
        assertEquals(1, calls)
        assertEquals(info, tracker.info.value)
    }

    @Test
    fun repeatsAfterIntervalMs() = runTest {
        var calls = 0
        val tracker = StreamInfoTracker(backgroundScope, { _ -> calls += 1; LiveResult.Ok(info) }, intervalMs = 60_000)
        tracker.start("demo")
        step(0)
        assertEquals(1, calls)
        assertEquals(info, tracker.info.value)
        step(60_000)
        assertEquals(2, calls)
        assertEquals(info, tracker.info.value)
    }

    @Test
    fun failedKeepsLastValueAndRetriesAfterRetryMs() = runTest {
        var calls = 0
        val tracker = StreamInfoTracker(
            backgroundScope,
            { _ -> calls += 1; if (calls == 1) LiveResult.Ok(info) else LiveResult.Failed("down") },
            intervalMs = 60_000,
            retryMs = 20_000,
            logWarn = {},
        )
        tracker.start("demo")
        step(0)
        assertEquals(info, tracker.info.value)
        assertEquals(1, calls)
        step(60_000)
        assertEquals(info, tracker.info.value) // 1st failure keeps the value
        assertEquals(2, calls)
        step(20_000)
        assertEquals(info, tracker.info.value) // 2nd failure keeps the value
        assertEquals(3, calls)
    }

    @Test
    fun failedAfterThreeConsecutiveFailuresSetsNullAndResetsOnOk() = runTest {
        var calls = 0
        val tracker = StreamInfoTracker(
            backgroundScope,
            { _ ->
                calls += 1
                when (calls) {
                    1, 5 -> LiveResult.Ok(info)
                    2, 3, 4, 6 -> LiveResult.Failed("down")
                    else -> LiveResult.Ok(info)
                }
            },
            intervalMs = 60_000,
            retryMs = 20_000,
            logWarn = {},
        )
        tracker.start("demo")
        step(0)
        assertEquals(info, tracker.info.value)
        assertEquals(1, calls)
        step(60_000) // 1st failure
        assertEquals(info, tracker.info.value)
        assertEquals(2, calls)
        step(20_000) // 2nd failure
        assertEquals(info, tracker.info.value)
        assertEquals(3, calls)
        step(20_000) // 3rd failure → info null
        assertNull(tracker.info.value)
        assertEquals(4, calls)
        step(20_000) // Ok resets the counter
        assertEquals(info, tracker.info.value)
        assertEquals(5, calls)
        step(60_000) // another failure after Ok keeps the value
        assertEquals(info, tracker.info.value)
        assertEquals(6, calls)
    }

    @Test
    fun notFoundSetsNull() = runTest {
        val tracker = StreamInfoTracker(backgroundScope, { _ -> LiveResult.NotFound })
        tracker.start("demo")
        step(0)
        assertNull(tracker.info.value)
    }

    @Test
    fun loggedOutStopsPolling() = runTest {
        var calls = 0
        var first = true
        val tracker = StreamInfoTracker(backgroundScope, { _ ->
            calls += 1
            if (first) { first = false; LiveResult.Ok(info) } else LiveResult.LoggedOut
        })
        tracker.start("demo")
        step(0)
        assertEquals(info, tracker.info.value)
        assertEquals(1, calls)
        step(60_000)
        assertEquals(2, calls)
        assertNull(tracker.info.value) // LoggedOut sets info to null
        step(60_000)
        assertEquals(2, calls) // no further fetch after sign-out
    }

    @Test
    fun stopClearsInfoAndStops() = runTest {
        val tracker = StreamInfoTracker(backgroundScope, { _ -> LiveResult.Ok(info) })
        tracker.start("demo")
        step(0)
        assertEquals(info, tracker.info.value)
        tracker.stop()
        assertNull(tracker.info.value)
        step(60_000)
        assertNull(tracker.info.value)
    }

    @Test
    fun startWithNewLoginCancelsPreviousJob() = runTest {
        var callsA = 0
        var callsB = 0
        val tracker = StreamInfoTracker(backgroundScope, { login ->
            if (login == "a") callsA += 1 else callsB += 1
            LiveResult.Ok(info)
        })
        tracker.start("a")
        step(0)
        assertEquals(1, callsA)
        step(30_000) // time passes, but job "a" is still waiting for its interval
        tracker.start("b") // cancels job "a"
        step(0)
        assertEquals(1, callsB)
        assertEquals(1, callsA)
        step(30_000) // at 60 s job "a" would be due but must no longer run
        assertEquals(1, callsA)
        assertEquals(1, callsB)
        step(30_000) // at 90 s job "b" runs again
        assertEquals(1, callsA)
        assertEquals(2, callsB)
    }

    @Test
    fun backgroundPausesPollingAndForegroundCatchesUp() = runTest {
        var calls = 0
        val tracker = StreamInfoTracker(backgroundScope, { _ -> calls += 1; LiveResult.Ok(info) }, intervalMs = 60_000)
        tracker.start("demo")
        step(0)
        tracker.setForeground(false)
        step(300_000)
        assertEquals(1, calls)
        assertEquals(info, tracker.info.value)
        tracker.setForeground(true)
        step(0)
        assertEquals(2, calls)
    }
}
