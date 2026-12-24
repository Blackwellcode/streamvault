package io.github.blackwellcode.streamvault.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import io.github.blackwellcode.streamvault.data.WatchProgress

/** Reconciliation rule from `docs/APP_ENDPOINTS.md`, section 3 (pure logic only). */
class PositionStoreTest {

    private lateinit var prefs: FakeSharedPreferences
    private lateinit var store: PositionStore

    @Before
    fun setUp() {
        prefs = FakeSharedPreferences()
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
        prefs.values["k/a.mp4"] = "12345|1700000000000"

        assertEquals(1_700_000_000_000L, store.savedAt("k", "a.mp4"))
        assertEquals(0L, store.savedAt("k", "missing.mp4"))
    }

    @Test
    fun clearAllForgetsPositionsAndMarkers() {
        store.put("k", "a.mp4", 100_000, 1_000_000)
        store.markDone("x", "b.mp4")

        store.clearAll()

        assertEquals(0L, store.get("k", "a.mp4"))
        assertFalse(store.isDone("x", "b.mp4"))
    }

    @Test
    fun savedAtIgnoresBrokenValue() {
        prefs.values["k/a.mp4"] = "12345|broken"

        assertEquals(0L, store.savedAt("k", "a.mp4"))
    }

    @Test
    fun serverNewerOverwritesLocal() {
        prefs.values["k/a.mp4"] = "50000|1000"

        store.merge(listOf(item(positionSec = 3365.2, updatedTs = 2_000)))

        assertEquals(3_365_200L, store.get("k", "a.mp4"))
        assertEquals(2_000_000L, store.savedAt("k", "a.mp4"))
    }

    @Test
    fun localNewerWins() {
        prefs.values["k/a.mp4"] = "50000|9000000"

        store.merge(listOf(item(positionSec = 3365.2, updatedTs = 2_000)))

        assertEquals(50_000L, store.get("k", "a.mp4"))
        assertEquals(9_000_000L, store.savedAt("k", "a.mp4"))
    }

    @Test
    fun equalTimestampKeepsLocal() {
        prefs.values["k/a.mp4"] = "50000|2000000"

        store.merge(listOf(item(positionSec = 3365.2, updatedTs = 2_000)))

        assertEquals(50_000L, store.get("k", "a.mp4"))
    }

    @Test
    fun doneWritesMarker() {
        prefs.values["k/a.mp4"] = "50000|1000"

        store.merge(listOf(item(positionSec = 0.0, updatedTs = 2_000, done = true)))

        assertTrue(store.isDone("k", "a.mp4"))
        assertEquals(0L, store.get("k", "a.mp4"))
        assertEquals(2_000_000L, store.savedAt("k", "a.mp4"))
    }

    @Test
    fun putNearEndMarksDone() {
        store.put("k", "a.mp4", positionMs = 995_000, durationMs = 1_000_000)

        assertTrue(store.isDone("k", "a.mp4"))
        assertEquals(0L, store.get("k", "a.mp4"))
    }

    @Test
    fun putNearStartKeepsMarkerButDropsPosition() {
        store.markDone("k", "a.mp4", 5L)
        prefs.values["k/b.mp4"] = "50000|1000"

        store.put("k", "a.mp4", positionMs = 5_000, durationMs = 1_000_000)
        store.put("k", "b.mp4", positionMs = 5_000, durationMs = 1_000_000)

        assertTrue(store.isDone("k", "a.mp4"))
        assertFalse(prefs.contains("k/b.mp4"))
    }

    @Test
    fun putMiddleOverwritesMarker() {
        store.markDone("k", "a.mp4")

        store.put("k", "a.mp4", positionMs = 400_000, durationMs = 1_000_000)

        assertFalse(store.isDone("k", "a.mp4"))
        assertEquals(400_000L, store.get("k", "a.mp4"))
    }

    @Test
    fun shortVideoIsNotDoneAtStart() {
        store.put("k", "a.mp4", positionMs = 1_000, durationMs = 40_000)

        assertFalse(store.isDone("k", "a.mp4"))
    }

    @Test
    fun restampKeepsMarkerAndClearRemovesIt() {
        store.markDone("k", "a.mp4", 5L)

        store.restamp("k", "a.mp4", 2_000_000L)
        assertTrue(store.isDone("k", "a.mp4"))
        assertEquals(2_000_000L, store.savedAt("k", "a.mp4"))

        store.clear("k", "a.mp4")
        assertFalse(prefs.contains("k/a.mp4"))
    }

    @Test
    fun restampKeepsPositionAndTakesServerTime() {
        prefs.values["k/a.mp4"] = "50000|9999999999999"

        store.restamp("k", "a.mp4", 2_000_000L)
        store.restamp("k", "missing.mp4", 2_000_000L)

        assertEquals(50_000L, store.get("k", "a.mp4"))
        assertEquals(2_000_000L, store.savedAt("k", "a.mp4"))
        assertFalse(prefs.contains("k/missing.mp4"))
    }

    @Test
    fun olderDoneKeepsNewerLocalEntry() {
        // Here restarted after "seen": the local position is newer and remains.
        prefs.values["k/a.mp4"] = "50000|3000000"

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
    fun unwatchedOnOtherDeviceRemovesMarker() {
        prefs.values["k/a.mp4"] = "d|1000000"

        store.merge(listOf(item(positionSec = 0.0, updatedTs = 2_000)))

        assertFalse(store.isDone("k", "a.mp4"))
    }

    @Test
    fun olderUnwatchedKeepsMarker() {
        prefs.values["k/a.mp4"] = "d|3000000"

        store.merge(listOf(item(positionSec = 0.0, updatedTs = 2_000)))

        assertTrue(store.isDone("k", "a.mp4"))
    }

    @Test
    fun mergeKeepsOtherEntries() {
        prefs.values["x/b.mp4"] = "70000|1000"
        prefs.values["k/a.mp4"] = "50000|1000"

        store.merge(listOf(item(positionSec = 3365.2, updatedTs = 2_000)))

        assertEquals(70_000L, store.get("x", "b.mp4"))
        assertEquals(3_365_200L, store.get("k", "a.mp4"))
    }
}
