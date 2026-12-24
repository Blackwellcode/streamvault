package io.github.blackwellcode.streamvault.player

import androidx.media3.common.C
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.OutputStream
import io.github.blackwellcode.streamvault.data.ClipResult

class ClipTriggerTest {
    @Test fun behindSecReturnsNullWhenNotLive() {
        assertNull(ClipTrigger.behindSec(false, 20_000L, 5_000L, 3_000L))
    }

    @Test fun behindSecUsesKnownDuration() {
        assertEquals(15.0, ClipTrigger.behindSec(true, 20_000L, 5_000L, 3_000L)!!, 0.0)
    }

    @Test fun behindSecUsesLiveOffsetWhenDurationIsUnset() {
        assertEquals(4.25, ClipTrigger.behindSec(true, C.TIME_UNSET, 5_000L, 4_250L)!!, 0.0)
    }

    @Test fun behindSecUsesLiveOffsetWhenDurationIsZero() {
        assertEquals(4.25, ClipTrigger.behindSec(true, 0L, 5_000L, 4_250L)!!, 0.0)
    }

    @Test fun behindSecReturnsNullForNonPositiveOrUnsetOffset() {
        assertNull(ClipTrigger.behindSec(true, C.TIME_UNSET, 0L, 0L))
        assertNull(ClipTrigger.behindSec(true, C.TIME_UNSET, 0L, -1L))
        assertNull(ClipTrigger.behindSec(true, C.TIME_UNSET, 0L, C.TIME_UNSET))
    }

    @Test fun messagesMatchEachResult() {
        assertEquals("Clip is being created…", ClipTrigger.message(ClipTriggerResult.Started))
        assertEquals("A clip is already running", ClipTrigger.message(ClipTriggerResult.Busy))
        assertEquals("Nothing is currently running in StreamVault", ClipTrigger.message(ClipTriggerResult.NothingPlaying))
    }

    @Test fun fireReturnsNothingPlayingWithoutTarget() {
        assertEquals(
            ClipTriggerResult.NothingPlaying,
            ClipTrigger.fire(controller(), null, null),
        )
    }

    @Test fun fireReturnsNothingPlayingWithoutPlayer() {
        assertEquals(
            ClipTriggerResult.NothingPlaying,
            ClipTrigger.fire(controller(), ClipTarget.Live("somechannel"), null),
        )
    }

    private fun controller() = ClipController(
        api = object : ClipApi {
            override suspend fun startClip(channel: String, vodFilename: String?, positionSec: Double?, behindSec: Double?) =
                ClipResult.Failed("unused")
            override suspend fun trimClip(streamer: String, clipFilename: String, startSec: Double, endSec: Double) =
                ClipResult.Failed("unused")
            override suspend fun clipJob(jobId: String) = ClipResult.Failed("unused")
            override suspend fun downloadClip(mediaUrl: String, sink: OutputStream): Long = 0L
        },
        saver = ClipSaver { _, _ -> "unused" },
        scope = CoroutineScope(Dispatchers.Unconfined),
    )
}
