package io.github.blackwellcode.streamvault.data

import org.json.JSONException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

/** Response from `/api/app/live-watch`. */
class LiveWatchTest {

    @Test
    fun readsChannelsAndRanges() {
        val history = LiveWatchHistory.parse(
            """{"ok":true,"channels":[{"channel":"_Anna_","watched_sec":90.7}],
               "items":[{"channel":"Anna","filename":"a.mp4","duration_sec":100,"watched_sec":60,"ranges":[[-5,25],[50,150],[80,80]]}]}""",
        )
        assertEquals(90L, history.channelSec("anna"))
        assertEquals("first known name counts", 90L, history.channelSec(null, "bert", "ANNA_"))
        assertEquals(0L, history.channelSec("bert"))
        assertEquals(WatchedLive(60L, listOf(0f..0.25f, 0.5f..1f)), history.recording("anna", "a.mp4"))
        assertNull(history.recording("anna", "b.mp4"))
    }

    @Test
    fun unusableEntriesAreDropped() {
        val history = LiveWatchHistory.parse(
            """{"ok":true,"channels":[{"channel":"","watched_sec":5},{"channel":"bert","watched_sec":0},7],
               "items":[{"channel":"bert","filename":"b.mp4","duration_sec":0,"ranges":[[0,1]]}]}""",
        )
        assertEquals(LiveWatchHistory(), history)
        assertEquals(LiveWatchHistory(), LiveWatchHistory.parse("""{"ok":true}"""))
    }

    @Test
    fun missingOkIsAnError() {
        assertThrows(JSONException::class.java) { LiveWatchHistory.parse("""{"channels":[]}""") }
    }
}
