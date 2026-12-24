package io.github.blackwellcode.streamvault.desktop.system

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class AutostartTest {
    @Test
    fun togglesAutostartOnAndOff() {
        val key = MemoryRunKey()
        val autostart = Autostart(key) { "C:\\Apps\\StreamVault.exe" }

        autostart.setEnabled(true)
        assertTrue(autostart.isEnabled())

        autostart.setEnabled(false)
        assertFalse(autostart.isEnabled())
    }

    @Test
    fun writesQuotedLauncherAndTrayArgument() {
        val key = MemoryRunKey()
        val autostart = Autostart(key) { "C:\\Apps\\StreamVault.exe" }

        autostart.setEnabled(true)

        assertEquals("\"C:\\Apps\\StreamVault.exe\" --tray", key.read(Autostart.VALUE_NAME))
    }

    @Test
    fun anotherLauncherPathIsNotEnabled() {
        val key = MemoryRunKey()
        key.write(Autostart.VALUE_NAME, "\"C:\\Other\\StreamVault.exe\" --tray")
        val autostart = Autostart(key) { "C:\\Apps\\StreamVault.exe" }

        assertFalse(autostart.isEnabled())
    }

    @Test
    fun missingLauncherMakesAutostartUnavailableAndCannotEnable() {
        val autostart = Autostart(MemoryRunKey()) { null }

        assertFalse(autostart.isAvailable())
        assertFalse(autostart.isEnabled())
        try {
            autostart.setEnabled(true)
            fail("Expected IllegalStateException")
        } catch (_: IllegalStateException) {
        }
    }

    private class MemoryRunKey : RunKey {
        private val values = HashMap<String, String>()

        override fun read(name: String): String? = values[name]

        override fun write(name: String, value: String) {
            values[name] = value
        }

        override fun delete(name: String) {
            values.remove(name)
        }
    }
}
