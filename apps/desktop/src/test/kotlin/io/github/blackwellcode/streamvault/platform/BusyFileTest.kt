package io.github.blackwellcode.streamvault.platform

import java.io.File
import java.io.RandomAccessFile
import kotlin.concurrent.thread
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import io.github.blackwellcode.streamvault.desktop.store.DpapiCookieStorage

/** Windows locks files briefly (virus scanner, backup, second instance); nothing may get lost meanwhile. */
class BusyFileTest {
    @Rule @JvmField val folder = TemporaryFolder()

    @Before fun onlyWindows() = Assume.assumeTrue(System.getProperty("os.name").startsWith("Windows"))

    /** Open handle without delete sharing: replacing the file fails until it is closed. */
    private fun holdOpenFor(file: File, ms: Long): Thread {
        val handle = RandomAccessFile(file, "r")
        return thread { Thread.sleep(ms); handle.close() }
    }

    @Test fun cookieIsSavedOnceFileIsFree() {
        val file = File(folder.root, "cookie.bin")
        val storage = DpapiCookieStorage(file)
        storage.save("old")
        val holder = holdOpenFor(file, 150)
        storage.save("new")
        holder.join()
        assertEquals("new", storage.load())
        assertFalse(File(folder.root, "cookie.bin.tmp").exists())
    }

    @Test fun signOutDeletesCookieOnceFileIsFree() {
        val file = File(folder.root, "cookie.bin")
        val storage = DpapiCookieStorage(file)
        storage.save("old")
        val holder = holdOpenFor(file, 150)
        storage.save(null)
        holder.join()
        assertNull(storage.load())
    }

    @Test fun cookieIsReadOnceLockEnds() {
        val file = File(folder.root, "cookie.bin")
        val storage = DpapiCookieStorage(file)
        storage.save("value")
        val handle = RandomAccessFile(file, "rw")
        handle.channel.lock()
        val holder = thread { Thread.sleep(150); handle.close() }
        assertEquals("value", storage.load())
        holder.join()
    }

    @Test fun settingsAreSavedOnceFileIsFree() {
        val file = File(folder.root, "a.properties")
        val prefs = Prefs(file)
        prefs.edit().putString("k", "old").apply()
        val holder = holdOpenFor(file, 150)
        prefs.edit().putString("k", "new").apply()
        holder.join()
        assertEquals("new", Prefs(file).getString("k", null))
        assertFalse(File(folder.root, "a.properties.tmp").exists())
    }

    @Test fun unreadableSettingsAreNotOverwrittenByNextSave() {
        val file = File(folder.root, "a.properties")
        Prefs(file).edit().putString("old", "1").putString("gone", "1").putString("k", "1").apply()
        val before = file.readText()

        val lock = RandomAccessFile(file, "rw").also { it.channel.lock() }
        val prefs = Prefs(file)
        assertTrue(prefs.all.isEmpty())
        prefs.edit().putString("k", "2").remove("gone").apply()
        assertEquals("2", prefs.getString("k", null))
        lock.close()
        assertEquals(before, file.readText())

        prefs.edit().putString("new", "1").apply()
        val expected = mapOf("old" to "1", "k" to "2", "new" to "1")
        assertEquals(expected, prefs.all)
        assertEquals(expected, Prefs(file).all)
    }
}
