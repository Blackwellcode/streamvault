package io.github.blackwellcode.streamvault.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VodNameTest {
    @Test fun acceptsNormalNames() {
        assertTrue(isValidVodBaseName("pixelharbortw_2026-12-07 Evening stream"))
        assertTrue(isValidVodBaseName("  with spaces  "))
    }

    @Test fun rejectsPathAndReservedCharacters() {
        for (bad in listOf("", "   ", ".", "..", "a/b", "a\b", "c:x", "a*b", "a?b", "a\"b", "a<b", "a>b", "a|b", "a\nb")) {
            assertFalse("'$bad' should be rejected", isValidVodBaseName(bad))
        }
    }
}
