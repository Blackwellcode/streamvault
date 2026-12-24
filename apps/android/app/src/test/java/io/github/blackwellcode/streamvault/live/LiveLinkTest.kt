package io.github.blackwellcode.streamvault.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LiveLinkTest {
    @Test
    fun validAddress() {
        assertEquals("anna_1", liveLinkLogin("streamvault://live/Anna_1"))
        assertEquals("anna_1", liveLinkLogin("STREAMVAULT://LIVE/anna_1/"))
    }

    @Test
    fun everythingElseIsDiscarded() {
        listOf(
            null, "", "streamvault://live/", "streamvault://vod/anna", "streamvault://live/anna/extra", "streamvault://live/anna?x=1",
            "streamvault://live/an%20na", "https://live/anna", "streamvault://live/../anna", "streamvault://user@live/anna",
            " streamvault://live/anna", "streamvault://live/anna#x", "streamvault://live:80/anna", "streamvault://live/änna", "streamvault://live/" + "a".repeat(26), "streamvault://live/anna\nx",
        ).forEach { assertNull(it, liveLinkLogin(it)) }
    }
}
