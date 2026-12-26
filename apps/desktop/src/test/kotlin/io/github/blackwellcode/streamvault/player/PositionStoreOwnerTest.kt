package io.github.blackwellcode.streamvault.player

import io.github.blackwellcode.streamvault.data.WatchProgress
import io.github.blackwellcode.streamvault.platform.Prefs
import org.junit.Assert.assertEquals
import org.junit.Test

/** Positions belong to one account: nobody else may see or upload them. */
class PositionStoreOwnerTest {
    private val prefs = Prefs(null)
    private val store = PositionStore(prefs)
    private val home = "https://vault.example.com/"

    private fun watch() = store.put("lunarlab", "a.mp4", 90_000L, 3_600_000L)
    private fun position() = store.get("lunarlab", "a.mp4")

    @Test fun sameAccountKeepsItsPositions() {
        store.switchOwner(home, "Anna")
        watch()
        store.switchOwner(home, " anna ")
        assertEquals(90_000L, position())
    }

    @Test fun anotherAccountOrServerStartsEmpty() {
        store.switchOwner(home, "anna")
        watch()
        store.switchOwner(home, "bert")
        assertEquals(0L, position())
        watch()
        store.switchOwner("https://other.example.com/", "bert")
        assertEquals(0L, position())
    }

    @Test fun positionsOfAnUnknownAccountAreDropped() {
        watch()
        store.switchOwner(home, "anna")
        assertEquals(0L, position())
    }

    @Test fun signOutForgetsEverything() {
        store.switchOwner(home, "anna")
        watch()
        store.clear()
        assertEquals(emptyMap<String, String>(), prefs.all)
    }

    @Test fun ownerIsNoPosition() {
        store.switchOwner(home, "anna")
        val items = List(PositionStore.MAX_ENTRIES) { WatchProgress("lunarlab", "$it.mp4", 60.0, 3_600.0, false, 1_000L + it) }
        store.merge(items)
        assertEquals(60_000L, store.get("lunarlab", "0.mp4"))
        store.switchOwner(home, "anna")
        assertEquals("still the same owner", 60_000L, store.get("lunarlab", "0.mp4"))
    }
}
