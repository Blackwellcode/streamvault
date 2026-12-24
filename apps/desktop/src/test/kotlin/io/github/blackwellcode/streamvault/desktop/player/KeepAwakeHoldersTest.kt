package io.github.blackwellcode.streamvault.desktop.player

import org.junit.Assert.assertEquals
import org.junit.Test

class KeepAwakeHoldersTest {
    @Test
    fun appliesOnlyOnFirstHoldAndLastRelease() {
        val calls = mutableListOf<Boolean>()
        val h = KeepAwakeHolders { calls += it }
        val a = Any()
        val b = Any()
        h.hold(a)
        h.hold(a)
        h.hold(b)
        h.release(a)
        h.release(b)
        assertEquals(listOf(true, false), calls)
    }

    @Test
    fun releaseWithoutHoldDoesNothing() {
        val calls = mutableListOf<Boolean>()
        val h = KeepAwakeHolders { calls += it }
        h.release(Any())
        assertEquals(emptyList<Boolean>(), calls)
    }
}
