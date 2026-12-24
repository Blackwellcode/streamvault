package io.github.blackwellcode.streamvault.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.blackwellcode.streamvault.data.TwitchChannel

/** JVM tests for [sortedFavorites]: live first, then by display name ignoring case. */
class FavoriteSortTest {

    private fun pin(name: String, live: Boolean) = TwitchChannel(
        login = name.lowercase(),
        displayName = name,
        live = live,
        title = "",
        gameName = "",
        viewers = null,
    )

    @Test
    fun liveComesFirstThenNameIgnoringCase() {
        val sorted = sortedFavorites(
            listOf(pin("Zeta", false), pin("bravo", true), pin("alpha", false), pin("Charlie", true)),
        )
        assertEquals(listOf("bravo", "Charlie", "alpha", "Zeta"), sorted.map { it.displayName })
    }

    @Test
    fun allOfflineSortsByNameOnly() {
        val sorted = sortedFavorites(listOf(pin("beta", false), pin("Alpha", false), pin("gamma", false)))
        assertEquals(listOf("Alpha", "beta", "gamma"), sorted.map { it.displayName })
    }

    @Test
    fun emptyListStaysEmpty() {
        assertTrue(sortedFavorites(emptyList()).isEmpty())
    }
}
