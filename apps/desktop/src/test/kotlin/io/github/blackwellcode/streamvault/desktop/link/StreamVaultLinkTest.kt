package io.github.blackwellcode.streamvault.desktop.link

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StreamVaultLinkTest {

    @Test
    fun parseLiveAcceptsPlainLink() {
        assertEquals("kilnmoth", StreamVaultLink.parseLive("streamvault://live/kilnmoth"))
    }

    @Test
    fun parseLiveAcceptsUpperCaseAndTrailingSlash() {
        assertEquals("kilnmoth", StreamVaultLink.parseLive("STREAMVAULT://live/KILNMOTH/"))
    }

    @Test
    fun parseLiveTrimsOuterSpaces() {
        assertEquals("kilnmoth", StreamVaultLink.parseLive("  streamvault://live/kilnmoth  "))
    }

    @Test
    fun parseLiveRejectsInvalidInput() {
        val invalid = listOf(
            "streamvault://live/",
            "streamvault://live/a-b",
            "streamvault://live/kilnmoth?x=1",
            "streamvault://vod/kilnmoth",
            "http://live/kilnmoth",
            "streamvault://live/" + "a".repeat(26),
            "streamvault://live/kilnmoth/../a",
        )
        for (raw in invalid) {
            assertNull("Must be rejected: $raw", StreamVaultLink.parseLive(raw))
        }
    }

    @Test
    fun liveLoginFromArgsTakesFirstValid() {
        assertEquals(
            "kilnmoth",
            StreamVaultLink.liveLoginFromArgs(arrayOf("--tray", "streamvault://live/kilnmoth")),
        )
        assertEquals(
            "first",
            StreamVaultLink.liveLoginFromArgs(
                arrayOf("streamvault://live/first", "streamvault://live/second"),
            ),
        )
    }

    @Test
    fun liveLoginFromArgsIgnoresPlainTrayStart() {
        assertNull(StreamVaultLink.liveLoginFromArgs(arrayOf("--tray")))
    }

    @Test
    fun liveUrlBuildsLinkForValidLogin() {
        assertEquals("streamvault://live/kilnmoth", StreamVaultLink.liveUrl("kilnmoth"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun liveUrlRejectsInvalidLogin() {
        StreamVaultLink.liveUrl("a-b")
    }
}
