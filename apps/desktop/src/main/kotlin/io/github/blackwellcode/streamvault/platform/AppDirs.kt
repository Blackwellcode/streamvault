package io.github.blackwellcode.streamvault.platform

import java.io.File

/**
 * Where the app keeps its files. User data lives under `%LOCALAPPDATA%\StreamVault-Desktop`. The name differs
 * from the program name `StreamVault`, so that an installation for one user never shares a folder with the data.
 */
object AppDirs {
    const val DATA_DIR_NAME = "StreamVault-Desktop"

    /** Default folder for downloaded clips. */
    val DEFAULT_CLIP_DIR = File(System.getProperty("user.home"), "Videos\\StreamVault")

    val dataDir: File by lazy {
        val base = System.getenv("LOCALAPPDATA")?.takeIf { it.isNotBlank() }
            ?: File(System.getProperty("user.home"), "AppData\\Local").path
        File(base, DATA_DIR_NAME).apply { mkdirs() }
    }
}
