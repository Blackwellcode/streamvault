package io.github.blackwellcode.streamvault.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The clip filter only counts as long as its channel is still in the list. */
class ClipFilterTest {

    @Test fun keepsFilterForExistingChannel() {
        assertEquals("k", effectiveClipFilter("k", listOf("k", "x")))
    }

    @Test fun dropsFilterForMissingChannel() {
        assertNull(effectiveClipFilter("gone", listOf("k", "x")))
        assertNull(effectiveClipFilter("k", emptyList()))
    }

    @Test fun noFilterStaysNull() {
        assertNull(effectiveClipFilter(null, listOf("k")))
    }
}
