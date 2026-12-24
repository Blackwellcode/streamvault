package io.github.blackwellcode.streamvault.platform

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PrefsCorruptFileTest {
    @Rule @JvmField val temporaryFolder = TemporaryFolder()

    @Test fun preservesCorruptFileAsBadBackup() {
        val file = File(temporaryFolder.root, "broken.properties")
        val contents = "\\u12=bad\n"
        file.writeText(contents, Charsets.UTF_8)

        val prefs = Prefs(file)

        assertTrue(prefs.all.isEmpty())
        assertTrue(!file.exists())
        assertEquals(contents, File(temporaryFolder.root, "broken.properties.bad").readText(Charsets.UTF_8))
    }

    @Test fun secondCorruptFileReplacesOldBackup() {
        val file = File(temporaryFolder.root, "broken.properties")
        val backup = File(temporaryFolder.root, "broken.properties.bad").apply { writeText("old", Charsets.UTF_8) }
        val contents = "\\u12=new\n"
        file.writeText(contents, Charsets.UTF_8)

        Prefs(file)

        assertTrue(!file.exists())
        assertEquals(contents, backup.readText(Charsets.UTF_8))
    }
}
