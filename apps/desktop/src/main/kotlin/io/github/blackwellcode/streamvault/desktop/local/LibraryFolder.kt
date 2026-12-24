package io.github.blackwellcode.streamvault.desktop.local

import io.github.blackwellcode.streamvault.platform.Prefs
import java.io.File

/** The folder with local recordings, chosen by the user: `<folder>/<channel>/…/<recording>.mp4`. */
class LibraryFolder(private val prefs: Prefs = Prefs.named("library")) {
    /** null until a folder was chosen; the folder itself may be gone (drive unplugged). */
    fun load(): File? = prefs.getString(KEY_FOLDER, null)?.takeIf { it.isNotBlank() }?.let(::File)

    fun save(folder: File) {
        prefs.edit().putString(KEY_FOLDER, folder.absolutePath).apply()
    }

    private companion object {
        const val KEY_FOLDER = "folder"
    }
}
