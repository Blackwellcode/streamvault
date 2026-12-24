package io.github.blackwellcode.streamvault.ui

import org.junit.Assert.assertEquals
import org.junit.Test

/** Display of live watch time and position of the yellow markers. */
class LiveWatchedTest {

    @Test
    fun timeWithoutSeconds() {
        assertEquals("under 1 min", formatWatched(59))
        assertEquals("1 min", formatWatched(60))
        assertEquals("59 min", formatWatched(3599))
        assertEquals("1 h", formatWatched(3600))
        assertEquals("1 h 5 min", formatWatched(3900))
        assertEquals("Watched live: 1 h 5 min", watchedLiveLabel(3900))
    }

    @Test
    fun marksStayVisibleAndInside() {
        assertEquals(25f to 50f, markSpan(0.25f..0.75f, 100f, 2f))
        assertEquals("short segment gets the minimum width", 50f to 2f, markSpan(0.5f..0.501f, 100f, 2f))
        assertEquals("shifted inward at the edge", 98f to 2f, markSpan(1f..1f, 100f, 2f))
        assertEquals("track narrower than the minimum width", 0f to 1f, markSpan(0.5f..0.6f, 1f, 2f))
    }
}
