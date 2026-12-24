package io.github.blackwellcode.streamvault.desktop.store

import java.io.File
import org.junit.Assert.*
import org.junit.Assume
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DpapiCookieStorageTest {
    @Rule @JvmField val temporaryFolder = TemporaryFolder()

    @Test fun saveLoadAndDelete() {
        Assume.assumeTrue(System.getProperty("os.name").startsWith("Windows"))
        val file = File(temporaryFolder.root, "cookie.bin")
        val storage = DpapiCookieStorage(file)
        val cookie = "session=one;\nsecond=line"
        storage.save(cookie)
        assertEquals(cookie, storage.load())
        assertFalse(file.readBytes().toString(Charsets.UTF_8).contains(cookie))
        storage.save(null)
        assertFalse(file.exists())
    }

    @Test fun missingOrCorruptFileLoadsAsNull() {
        Assume.assumeTrue(System.getProperty("os.name").startsWith("Windows"))
        val file = File(temporaryFolder.root, "cookie.bin")
        val storage = DpapiCookieStorage(file)
        assertNull(storage.load())
        file.writeBytes(byteArrayOf(1, 2, 3, 4, 5, 6))
        assertNull(storage.load())
    }
}
