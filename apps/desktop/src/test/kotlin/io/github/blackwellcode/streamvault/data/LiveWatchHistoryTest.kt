package io.github.blackwellcode.streamvault.data

import org.json.JSONException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

/** Response from `/api/app/live-watch`. */
class LiveWatchHistoryTest {

    @Test
    fun readsChannelsAndRanges() {
        val history = LiveWatchHistory.parse(
            """{"ok":true,"channels":[{"channel":"_Demo_","watched_sec":90.7}],
               "items":[{"channel":"Demo","filename":"a.mp4","duration_sec":100,"watched_sec":60,"ranges":[[-5,25],[50,150],[80,80]]}]}""",
        )
        assertEquals(90L, history.channelSec("demo"))
        assertEquals("first known name counts", 90L, history.channelSec(null, "other", "DEMO_"))
        assertEquals(0L, history.channelSec("other"))
        assertEquals(WatchedLive(60L, listOf(0f..0.25f, 0.5f..1f)), history.recording("demo", "a.mp4"))
        assertNull(history.recording("demo", "b.mp4"))
    }

    @Test
    fun unusableEntriesAreDropped() {
        val history = LiveWatchHistory.parse(
            """{"ok":true,"channels":[{"channel":"","watched_sec":5},{"channel":"other","watched_sec":0},7],
               "items":[{"channel":"other","filename":"b.mp4","duration_sec":0,"ranges":[[0,1]]}]}""",
        )
        assertEquals(LiveWatchHistory(), history)
        assertEquals(LiveWatchHistory(), LiveWatchHistory.parse("""{"ok":true}"""))
    }

    @Test
    fun missingOkIsAnError() {
        assertThrows(JSONException::class.java) { LiveWatchHistory.parse("""{"channels":[]}""") }
    }
}
