package io.github.blackwellcode.streamvault.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.blackwellcode.streamvault.data.Vod

class LiveWatchLogTest {

    private val startSec = 1_800_000_000L
    private val startMs = startSec * 1_000L
    private val min = 60_000L
    private var nowMs = startMs + 600 * min
    private val prefs = FakeSharedPreferences()
    private val log = LiveWatchLog(prefs) { nowMs }

    private fun vod(
        name: String = "k_tw_2026-12-10_10-06-14.mp4",
        channel: String = "k",
        recordedTs: Long = startSec,
        durationSec: Long = 7_200,
    ) = Vod(channel, name, "t", "", durationSec, recordedTs, null, "", "", "")

    /** Watches live from minute [from] to [to] after the recording has started. */
    private fun watch(from: Long, to: Long, channel: String = "k") {
        var t = startMs + from * min
        while (t <= startMs + to * min) {
            log.record(channel, t)
            t += LiveWatchLog.TICK_MS
        }
    }

    @Test
    fun watchedMiddleGivesLastPosition() {
        watch(10, 40)
        val w = log.watchedIn(vod())!!
        assertEquals(40 * min, w.positionMs)
        assertFalse(w.done)
    }

    @Test
    fun watchedToEndIsDone() {
        watch(0, 125)
        assertTrue(log.watchedIn(vod())!!.done)
    }

    @Test
    fun joiningShortlyBeforeEndChangesNothing() {
        watch(110, 125)
        assertNull(log.watchedIn(vod()))
    }

    @Test
    fun splitRecordingFillsBothVods() {
        watch(30, 150)
        val second = vod(name = "k_tw_2026-12-10_12-06-14.mp4", recordedTs = startSec + 7_200)
        assertTrue(log.watchedIn(vod())!!.done)
        assertEquals(30 * min, log.watchedIn(second)!!.positionMs)
    }

    @Test
    fun longBreakIsNotCountedAsWatched() {
        watch(0, 5)
        watch(115, 120)
        assertNull(log.watchedIn(vod()))
    }

    @Test
    fun rewoundPartsCountOnlyOnce() {
        // 35 of 120 minutes, but five times: less than half, so not "seen".
        watch(85, 121)
        repeat(4) {
            log.record("k", startMs)
            watch(85, 121)
        }
        assertNull(log.watchedIn(vod()))
    }

    @Test
    fun recordingThatJustEndedIsLeftAlone() {
        watch(0, 120)
        nowMs = startMs + 121 * min
        assertNull(log.watchedIn(vod()))
        nowMs = startMs + 123 * min
        assertTrue(log.watchedIn(vod())!!.done)
    }

    @Test
    fun otherChannelOtherTimeAndTooShortGiveNothing() {
        watch(10, 40, channel = "x")
        assertNull(log.watchedIn(vod()))
        log.record("k", startMs + min)
        log.record("k", startMs + min + 10_000)
        assertNull(log.watchedIn(vod()))
        watch(10, 40)
        assertNull(log.watchedIn(vod(recordedTs = startSec + 90_000)))
    }

    @Test
    fun channelCaseDoesNotMatter() {
        watch(10, 40, channel = "K")
        assertNotNull(log.watchedIn(vod()))
    }

    @Test
    fun vodWithoutTimeInNameIsSkipped() {
        watch(10, 40)
        assertNull(log.watchedIn(vod(name = "Pixelharbor_18.08.2025.mp4")))
        assertNull(log.watchedIn(vod(durationSec = 0)))
    }

    @Test
    fun appliedOnlyOnceUntilMoreIsWatched() {
        watch(10, 40)
        log.markApplied(vod(), log.watchedIn(vod())!!)
        assertNull(log.watchedIn(vod()))
        watch(40, 60)
        assertEquals(60 * min, log.watchedIn(vod())!!.positionMs)
    }

    @Test
    fun oldAndBrokenEntriesFallOut() {
        watch(10, 40)
        nowMs = startMs + 40L * 24 * 60 * min
        log.record("k", nowMs)
        assertNull(log.watchedIn(vod()))
        prefs.values["s|k"] = "broken;1-x"
        assertNull(log.watchedIn(vod()))
    }
}
