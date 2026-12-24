package io.github.blackwellcode.streamvault.ui

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

class OpenClipFolderTest {
    /** Must not throw: the click would otherwise crash the app. */
    @Test fun deletedFolderIsOnlyLogged() {
        val asked = mutableListOf<File>()
        openClipFolder("gone/clip.mp4") {
            asked += it
            // This is how java.awt.Desktop reports a folder that no longer exists.
            throw IllegalArgumentException("The file: $it doesn't exist.")
        }
        assertEquals(listOf(File("gone")), asked)
    }
}
