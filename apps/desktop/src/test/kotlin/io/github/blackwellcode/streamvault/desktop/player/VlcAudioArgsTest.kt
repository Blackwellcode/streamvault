package io.github.blackwellcode.streamvault.desktop.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VlcAudioArgsTest {
    @Test fun offKeepsVlcjDefaults() {
        assertEquals(0, vlcAudioArgs(false).size)
    }

    @Test fun onAddsNormvolAndKeepsDefaultArgs() {
        val args = vlcAudioArgs(true).toList()
        assertTrue("--audio-filter=normvol" in args)
        assertTrue(args.containsAll(VLCJ_EMBEDDED_DEFAULT_ARGS.toList()))
    }
}
