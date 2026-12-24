package io.github.blackwellcode.streamvault.player

import org.junit.Assert.assertFalse
import org.junit.Test
import io.github.blackwellcode.streamvault.data.WatchProgress
import io.github.blackwellcode.streamvault.platform.Prefs

/** A newer server entry near the start deletes the outdated local resume position. */
class PositionStoreNearStartTest {

    private fun item(positionSec: Double, updatedTs: Long) = WatchProgress(
        channel = "k",
        filename = "a.mp4",
        positionSec = positionSec,
        durationSec = 5_310.0,
        done = false,
        updatedTs = updatedTs,
    )

    @Test fun newerServerNearStartDeletesLocalEntry() {
        val prefs = Prefs(null)
        val store = PositionStore(prefs)
        prefs.edit().putString("k/a.mp4", "50000|1000").apply()

        store.merge(listOf(item(positionSec = 10.0, updatedTs = 2_000)))

        assertFalse(prefs.contains("k/a.mp4"))
    }
}
