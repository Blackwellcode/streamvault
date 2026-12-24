package io.github.blackwellcode.streamvault.desktop.local

import io.github.blackwellcode.streamvault.platform.Prefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class LibraryFolderTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun nothingIsChosenAtFirst() {
        assertNull(LibraryFolder(Prefs(null)).load())
    }

    @Test fun choiceSurvivesARestartEvenWhenTheDriveIsGone() {
        val file = File(temp.root, "library.properties")
        val folder = File(temp.root, "unplugged")
        LibraryFolder(Prefs(file)).save(folder)
        assertEquals(folder.absoluteFile, LibraryFolder(Prefs(file)).load())
    }
}
