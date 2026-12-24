package io.github.blackwellcode.streamvault.platform

import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PrefsTest {
    @Rule @JvmField val temporaryFolder = TemporaryFolder()

    @Test fun memoryOperations() {
        val prefs = Prefs(null)
        prefs.edit().putString("alpha", "one").putString("beta", "two").apply()
        assertEquals("one", prefs.getString("alpha", null))
        assertEquals("fallback", prefs.getString("missing", "fallback"))
        assertTrue(prefs.contains("beta"))
        assertEquals(mapOf("alpha" to "one", "beta" to "two"), prefs.all)
        prefs.edit().remove("alpha").apply()
        assertFalse(prefs.contains("alpha"))
        assertEquals(mapOf("beta" to "two"), prefs.all)
    }

    @Test fun persistsUnicodeAndPropertyDelimiters() {
        val file = File(temporaryFolder.root, "prefs.properties")
        val key = "Kéy=ä:|/"
        val value = "Sïze=ö:|/\nsecond line"
        Prefs(file).edit().putString(key, value).apply()
        val reopened = Prefs(file)
        assertEquals(value, reopened.getString(key, null))
        assertEquals(value, reopened.all[key])
    }

    @Test fun corruptedFileDoesNotThrow() {
        val file = File(temporaryFolder.root, "broken.properties")
        file.writeText("\\uZZZZ=bad\n", Charsets.UTF_8)
        val prefs = Prefs(file)
        assertTrue(prefs.all.isEmpty())
    }
}
