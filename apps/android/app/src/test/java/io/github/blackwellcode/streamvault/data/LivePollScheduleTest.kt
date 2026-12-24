package io.github.blackwellcode.streamvault.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LivePollScheduleTest {

    private fun status(ready: Boolean = false, twitchLive: Boolean? = null) =
        LiveStatus(
            ready = ready,
            twitchLive = twitchLive,
            title = "",
            game = "",
            viewers = null,
            playlistUrl = null,
        )

    @Test
    fun readyPollIsFastBelowFifteenSeconds() {
        assertEquals(400L, LivePollSchedule.readyPollDelayMs(0L))
        assertEquals(400L, LivePollSchedule.readyPollDelayMs(14_999L))
    }

    @Test
    fun readyPollSwitchesToMediumAtFifteenSeconds() {
        assertEquals(1_500L, LivePollSchedule.readyPollDelayMs(15_000L))
        assertEquals(1_500L, LivePollSchedule.readyPollDelayMs(59_999L))
    }

    @Test
    fun readyPollSwitchesToSlowAtSixtySeconds() {
        assertEquals(4_000L, LivePollSchedule.readyPollDelayMs(60_000L))
        assertEquals(4_000L, LivePollSchedule.readyPollDelayMs(120_000L))
    }

    @Test
    fun offlineOnlyAfterTwentySecondsAndOnlyWithTwitchLiveFalse() {
        assertFalse(LivePollSchedule.shouldReportOffline(19_999L, false))
        assertTrue(LivePollSchedule.shouldReportOffline(20_000L, false))
        assertFalse(LivePollSchedule.shouldReportOffline(20_000L, true))
        assertFalse(LivePollSchedule.shouldReportOffline(20_000L, null))
        assertFalse(LivePollSchedule.shouldReportOffline(120_000L, true))
        assertFalse(LivePollSchedule.shouldReportOffline(120_000L, null))
        assertTrue(LivePollSchedule.shouldReportOffline(120_000L, false))
    }

    @Test
    fun givesUpAtNinetySeconds() {
        assertFalse(LivePollSchedule.shouldGiveUp(89_999L))
        assertTrue(LivePollSchedule.shouldGiveUp(90_000L))
        assertTrue(LivePollSchedule.shouldGiveUp(200_000L))
    }

    @Test
    fun reconnectBackoffStartsAtTwelveHundredMilliseconds() {
        assertEquals(1_200L, LivePollSchedule.reconnectDelayMs(0))
        assertEquals(2_040L, LivePollSchedule.reconnectDelayMs(1))
        assertEquals(3_468L, LivePollSchedule.reconnectDelayMs(2))
        assertEquals(5_896L, LivePollSchedule.reconnectDelayMs(3))
        assertEquals(10_023L, LivePollSchedule.reconnectDelayMs(4))
    }

    @Test
    fun reconnectBackoffIsCappedAtFifteenSeconds() {
        assertEquals(15_000L, LivePollSchedule.reconnectDelayMs(5))
        assertEquals(15_000L, LivePollSchedule.reconnectDelayMs(10))
        assertEquals(15_000L, LivePollSchedule.reconnectDelayMs(100))
    }

    @Test
    fun negativeAttemptBehavesLikeZero() {
        assertEquals(1_200L, LivePollSchedule.reconnectDelayMs(-3))
    }

    @Test
    fun nextStepReturnsReadyWhenReady() {
        val ready = status(ready = true, twitchLive = null)
        assertEquals(LivePollSchedule.PollStep.Ready(ready), LivePollSchedule.nextStep(200_000L, ready))
    }

    @Test
    fun nextStepWaitsBeforeOfflineWindow() {
        assertEquals(
            LivePollSchedule.PollStep.Wait(400L),
            LivePollSchedule.nextStep(0L, status(ready = false, twitchLive = false)),
        )
        assertEquals(
            LivePollSchedule.PollStep.Wait(1_500L),
            LivePollSchedule.nextStep(19_999L, status(ready = false, twitchLive = false)),
        )
    }

    @Test
    fun nextStepReportsOfflineAfterTwentySeconds() {
        assertEquals(
            LivePollSchedule.PollStep.Offline,
            LivePollSchedule.nextStep(20_000L, status(ready = false, twitchLive = false)),
        )
    }

    @Test
    fun nextStepWaitsWhileTwitchStateIsUnknown() {
        assertEquals(
            LivePollSchedule.PollStep.Wait(1_500L),
            LivePollSchedule.nextStep(20_000L, status(ready = false, twitchLive = null)),
        )
        assertEquals(
            LivePollSchedule.PollStep.Wait(4_000L),
            LivePollSchedule.nextStep(60_000L, status(ready = false, twitchLive = true)),
        )
    }

    @Test
    fun nextStepGivesUpAtNinetySeconds() {
        assertEquals(
            LivePollSchedule.PollStep.GiveUp,
            LivePollSchedule.nextStep(90_000L, status(ready = false, twitchLive = null)),
        )
        assertEquals(
            LivePollSchedule.PollStep.GiveUp,
            LivePollSchedule.nextStep(90_000L, status(ready = false, twitchLive = true)),
        )
    }

    @Test
    fun offlineWinsOverGiveUpWhenTwitchIsKnownOffline() {
        assertEquals(
            LivePollSchedule.PollStep.Offline,
            LivePollSchedule.nextStep(90_000L, status(ready = false, twitchLive = false)),
        )
    }
}
