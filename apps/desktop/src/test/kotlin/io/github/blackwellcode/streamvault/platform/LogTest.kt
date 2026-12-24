package io.github.blackwellcode.streamvault.platform

import java.io.File
import java.nio.file.Files
import java.util.logging.Logger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LogTest {
    @Test fun usesLocalAppDataWhenAvailable() {
        assertEquals(
            File("C:/Users/Test/AppData/Local", "StreamVault-Desktop/logs"),
            resolveLogDirectory("C:/Users/Test/AppData/Local", "C:/Users/Test"),
        )
    }

    @Test fun fallsBackToUserHomeWhenLocalAppDataIsUnavailable() {
        assertEquals(
            File("C:/Users/Test", ".streamvault-desktop/logs"),
            resolveLogDirectory(null, "C:/Users/Test"),
        )
        assertEquals(
            File("C:/Users/Test", ".streamvault-desktop/logs"),
            resolveLogDirectory("  ", "C:/Users/Test"),
        )
    }

    @Test fun configureFileLoggingCreatesLogFileInGivenDirectory() {
        val directory = Files.createTempDirectory("streamvault-log").toFile()
        Log.initialize()
        val root = Logger.getLogger("")
        val before = root.handlers.toSet()
        try {
            Log.configureFileLogging(directory)
            val logFiles = directory.listFiles { file -> file.name.startsWith("streamvault-") && file.name.endsWith(".log") }
            assertTrue("Expected a log file in $directory", !logFiles.isNullOrEmpty())
        } finally {
            root.handlers.filterNot { it in before }.forEach {
                root.removeHandler(it)
                it.close()
            }
            directory.deleteRecursively()
        }
    }

    @Test fun configureFileLoggingSurvivesUnwritableDirectory() {
        val base = Files.createTempDirectory("streamvault-log-blocked").toFile()
        // File instead of folder: FileHandler cannot create a log file there.
        val blocked = File(base, "logs").apply { writeText("not a folder") }
        Log.initialize()
        val root = Logger.getLogger("")
        val before = root.handlers.toSet()
        try {
            Log.configureFileLogging(blocked)
            assertEquals(before, root.handlers.toSet())
        } finally {
            root.handlers.filterNot { it in before }.forEach {
                root.removeHandler(it)
                it.close()
            }
            base.deleteRecursively()
        }
    }
}
