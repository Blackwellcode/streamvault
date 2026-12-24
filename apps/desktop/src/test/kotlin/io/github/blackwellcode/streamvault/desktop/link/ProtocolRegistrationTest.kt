package io.github.blackwellcode.streamvault.desktop.link

import com.sun.jna.platform.win32.Win32Exception
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtocolRegistrationTest {

    private class FakeRegistry(
        private val failOnWrite: Boolean = false,
    ) : UserRegistry {
        val values = mutableMapOf<Pair<String, String>, String>()
        var writes = 0

        override fun read(path: String, name: String): String? = values[path to name]

        override fun write(path: String, name: String, value: String) {
            if (failOnWrite) throw Win32Exception(5)
            writes++
            values[path to name] = value
        }
    }

    private val exe = "C:\\Apps\\StreamVault.exe"

    @Test
    fun missingLauncherRegistersNothing() {
        val registry = FakeRegistry()
        val registration = ProtocolRegistration(registry) { null }

        assertFalse(registration.ensureRegistered())
        assertEquals(0, registry.writes)
        assertTrue(registry.values.isEmpty())
    }

    @Test
    fun registersAllValues() {
        val registry = FakeRegistry()
        val registration = ProtocolRegistration(registry) { exe }

        assertTrue(registration.ensureRegistered())
        assertEquals(
            "URL:StreamVault",
            registry.read(ProtocolRegistration.ROOT_PATH, ""),
        )
        assertEquals(
            "",
            registry.read(ProtocolRegistration.ROOT_PATH, ProtocolRegistration.URL_PROTOCOL),
        )
        assertEquals(
            "\"$exe\",0",
            registry.read("${ProtocolRegistration.ROOT_PATH}\\DefaultIcon", ""),
        )
        assertEquals(
            "\"$exe\" \"%1\"",
            registry.read(ProtocolRegistration.COMMAND_PATH, ""),
        )
    }

    @Test
    fun secondRunWritesNothing() {
        val registry = FakeRegistry()
        val registration = ProtocolRegistration(registry) { exe }
        assertTrue(registration.ensureRegistered())
        val writesAfterFirst = registry.writes

        assertTrue(registration.ensureRegistered())
        assertEquals(writesAfterFirst, registry.writes)
    }

    @Test
    fun changedExePathWritesAgain() {
        val registry = FakeRegistry()
        assertTrue(ProtocolRegistration(registry) { exe }.ensureRegistered())
        val writesAfterFirst = registry.writes

        val moved = "D:\\Other\\StreamVault.exe"
        assertTrue(ProtocolRegistration(registry) { moved }.ensureRegistered())
        assertTrue(registry.writes > writesAfterFirst)
        assertEquals(
            "\"$moved\" \"%1\"",
            registry.read(ProtocolRegistration.COMMAND_PATH, ""),
        )
    }

    @Test
    fun registryErrorReturnsFalse() {
        val registry = FakeRegistry(failOnWrite = true)
        val registration = ProtocolRegistration(registry) { exe }

        assertFalse(registration.ensureRegistered())
        assertNull(registry.read(ProtocolRegistration.COMMAND_PATH, ""))
    }
}
