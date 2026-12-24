package io.github.blackwellcode.streamvault.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test
import io.github.blackwellcode.streamvault.data.WatchProgress
import io.github.blackwellcode.streamvault.platform.Prefs

/** Reconciliation rule from `docs/APP_ENDPOINTS.md`, section 3 (pure logic only). */
class PositionStoreTest {

    private lateinit var prefs: Prefs
    private lateinit var store: PositionStore

    @Before
    fun setUp() {
        prefs = Prefs(null)
        store = PositionStore(prefs)
    }

    private fun item(
        positionSec: Double,
        updatedTs: Long,
        done: Boolean = false,
    ) = WatchProgress(
        channel = "k",
        filename = "a.mp4",
        positionSec = positionSec,
        durationSec = 5_310.0,
        done = done,
        updatedTs = updatedTs,
    )

    @Test
    fun savedAtReadsTimestampBehindBar() {
        prefs.edit().putString("k/a.mp4", "12345|1700000000000").apply()

        assertEquals(1_700_000_000_000L, store.savedAt("k", "a.mp4"))
        assertEquals(0L, store.savedAt("k", "missing.mp4"))
    }

    @Test
    fun savedAtIgnoresBrokenValue() {
        prefs.edit().putString("k/a.mp4", "12345|broken").apply()

        assertEquals(0L, store.savedAt("k", "a.mp4"))
    }

    @Test
    fun serverNewerOverwritesLocal() {
        prefs.edit().putString("k/a.mp4", "50000|1000").apply()

        store.merge(listOf(item(positionSec = 3365.2, updatedTs = 2_000)))

        assertEquals(3_365_200L, store.get("k", "a.mp4"))
        assertEquals(2_000_000L, store.savedAt("k", "a.mp4"))
    }

    @Test
    fun localNewerWins() {
        prefs.edit().putString("k/a.mp4", "50000|9000000").apply()

        store.merge(listOf(item(positionSec = 3365.2, updatedTs = 2_000)))

        assertEquals(50_000L, store.get("k", "a.mp4"))
        assertEquals(9_000_000L, store.savedAt("k", "a.mp4"))
    }

    @Test
    fun equalTimestampKeepsLocal() {
        prefs.edit().putString("k/a.mp4", "50000|2000000").apply()

        store.merge(listOf(item(positionSec = 3365.2, updatedTs = 2_000)))

        assertEquals(50_000L, store.get("k", "a.mp4"))
    }

    @Test
    fun doneDeletesLocalEntry() {
        prefs.edit().putString("k/a.mp4", "50000|1000").apply()

        store.merge(listOf(item(positionSec = 0.0, updatedTs = 2_000, done = true)))

        assertFalse(prefs.contains("k/a.mp4"))
        assertEquals(0L, store.get("k", "a.mp4"))
    }

    @Test
    fun restampKeepsPositionAndTakesServerTime() {
        prefs.edit().putString("k/a.mp4", "50000|9999999999999").apply()

        store.restamp("k", "a.mp4", 2_000_000L)
        store.restamp("k", "missing.mp4", 2_000_000L)

        assertEquals(50_000L, store.get("k", "a.mp4"))
        assertEquals(2_000_000L, store.savedAt("k", "a.mp4"))
        assertFalse(prefs.contains("k/missing.mp4"))
    }

    @Test
    fun olderDoneKeepsNewerLocalEntry() {
        // Here restarted after "seen": the local position is newer and remains.
        prefs.edit().putString("k/a.mp4", "50000|3000000").apply()

        store.merge(listOf(item(positionSec = 0.0, updatedTs = 2_000, done = true)))

        assertEquals(50_000L, store.get("k", "a.mp4"))
    }

    @Test
    fun serverNearStartDoesNotCreateEntry() {
        store.merge(listOf(item(positionSec = 10.0, updatedTs = 2_000)))

        assertFalse(prefs.contains("k/a.mp4"))
        assertEquals(0L, store.get("k", "a.mp4"))
    }

    @Test
    fun mergeKeepsOtherEntries() {
        prefs.edit().putString("x/b.mp4", "70000|1000").apply()
        prefs.edit().putString("k/a.mp4", "50000|1000").apply()

        store.merge(listOf(item(positionSec = 3365.2, updatedTs = 2_000)))

        assertEquals(70_000L, store.get("x", "b.mp4"))
        assertEquals(3_365_200L, store.get("k", "a.mp4"))
    }
}
