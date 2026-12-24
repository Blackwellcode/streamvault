package io.github.blackwellcode.streamvault.player

import org.junit.Assert.assertEquals
import org.junit.Test
import io.github.blackwellcode.streamvault.data.WatchProgress
import io.github.blackwellcode.streamvault.platform.Prefs

class PositionStoreMergeWriteTest {
    @Test fun mergeAppliesChangesOnce() {
        var applyCount = 0
        val prefs = Prefs(null, { applyCount++ })
        val store = PositionStore(prefs)
        val items = listOf("a.mp4", "b.mp4", "c.mp4").map { filename ->
            WatchProgress("channel", filename, 120.0, 600.0, false, 1_000)
        }

        store.merge(items)

        assertEquals(1, applyCount)
    }
}
