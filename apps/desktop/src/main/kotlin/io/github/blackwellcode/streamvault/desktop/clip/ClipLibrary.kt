package io.github.blackwellcode.streamvault.desktop.clip

import io.github.blackwellcode.streamvault.platform.AppDirs
import io.github.blackwellcode.streamvault.platform.Log
import java.io.File
import java.io.IOException
import java.nio.file.Files

data class LocalClip(
    val channel: String,
    val file: File,
    val sizeBytes: Long,
    val modifiedMs: Long,
)

class ClipLibrary(val root: File = AppDirs.DEFAULT_CLIP_DIR) {
    fun list(): List<LocalClip> {
        if (!root.exists()) return emptyList()
        val channels = try {
            root.listFiles()
        } catch (error: IOException) {
            Log.e(TAG, "Could not read clip library root", error)
            return emptyList()
        } catch (error: SecurityException) {
            Log.e(TAG, "Could not read clip library root", error)
            return emptyList()
        } ?: return emptyList()

        val clips = mutableListOf<LocalClip>()
        for (directory in channels) {
            try {
                if (!directory.isDirectory || directory.name.startsWith(".") || Files.isSymbolicLink(directory.toPath())) {
                    continue
                }
                val files = directory.listFiles() ?: continue
                for (file in files) {
                    if (file.name.startsWith(".") || file.name.endsWith(".part", ignoreCase = true)) continue
                    if (!file.name.endsWith(".mp4", ignoreCase = true)) continue
                    if (!file.isFile || Files.isSymbolicLink(file.toPath())) continue
                    // 0-byte files are reserved target files of a running download.
                    val length = file.length()
                    if (length == 0L) continue
                    clips += LocalClip(directory.name, file, length, file.lastModified())
                }
            } catch (error: IOException) {
                Log.e(TAG, "Could not read clip folder ${directory.name}", error)
            } catch (error: SecurityException) {
                Log.e(TAG, "Could not read clip folder ${directory.name}", error)
            }
        }
        return clips.sortedWith(compareByDescending<LocalClip> { it.modifiedMs }.thenBy { it.file.name })
    }

    fun channels(clips: List<LocalClip>): List<String> =
        clips.map { it.channel }.distinct().sortedWith(String.CASE_INSENSITIVE_ORDER)

    fun contains(file: File): Boolean = try {
        val canonicalRoot = root.canonicalFile.toPath()
        file.canonicalFile.toPath().startsWith(canonicalRoot) && file.canonicalFile.toPath() != canonicalRoot
    } catch (error: IOException) {
        Log.e(TAG, "Path cannot be checked: ${file.path}", error)
        false
    } catch (error: SecurityException) {
        Log.e(TAG, "Path cannot be checked: ${file.path}", error)
        false
    }

    private companion object {
        const val TAG = "ClipLibrary"
    }
}
