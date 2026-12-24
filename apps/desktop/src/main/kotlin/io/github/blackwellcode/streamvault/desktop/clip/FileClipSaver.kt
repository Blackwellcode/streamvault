package io.github.blackwellcode.streamvault.desktop.clip

import io.github.blackwellcode.streamvault.data.ClipFiles
import io.github.blackwellcode.streamvault.data.ClipJob
import io.github.blackwellcode.streamvault.platform.AppDirs
import io.github.blackwellcode.streamvault.platform.Log
import io.github.blackwellcode.streamvault.player.ClipSaver
import kotlinx.coroutines.CancellationException
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

class FileClipSaver(
    private val root: File = AppDirs.DEFAULT_CLIP_DIR,
    private val now: () -> Long = System::currentTimeMillis,
) : ClipSaver {
    override suspend fun save(job: ClipJob, write: suspend (java.io.OutputStream) -> Unit): String {
        val channel = safeSegment(job.streamer, "unknown")
        val directory = File(root, channel)
        val timestamp = now()
        val safeName = safeSegment(ClipFiles.safeDisplayName(job.clipFilename, timestamp), "StreamVault_Clip_$timestamp.mp4")
        val stem = safeName.removeSuffix(".mp4")
        if (!directory.exists() && !directory.mkdirs()) {
            val error = IOException("Clip folder could not be created: $directory")
            Log.e(TAG, "Clip folder could not be created", error)
            throw error
        }

        var index = 1
        var destination: File
        while (true) {
            val suffix = if (index == 1) "" else " (${index})"
            destination = File(directory, "$stem$suffix.mp4")
            try {
                if (destination.createNewFile()) break
            } catch (e: IOException) {
                Log.e(TAG, "Target file could not be reserved", e)
                throw e
            } catch (e: SecurityException) {
                Log.e(TAG, "Target file could not be reserved", e)
                throw e
            }
            index++
        }

        val part = File(destination.path + ".part")
        var complete = false
        try {
            FileOutputStream(part).use { output -> write(output) }
            try {
                Files.move(part.toPath(), destination.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(part.toPath(), destination.toPath(), REPLACE_EXISTING)
            }
            complete = true
            return destination.absolutePath
        } catch (e: IOException) {
            Log.e(TAG, "Clip file could not be saved", e)
            throw e
        } catch (e: SecurityException) {
            Log.e(TAG, "Clip file could not be saved", e)
            throw e
        } catch (e: CancellationException) {
            // Cancellation by the user is not an error; cleanup happens in finally.
            throw e
        } catch (e: RuntimeException) {
            Log.e(TAG, "Clip download failed", e)
            throw e
        } finally {
            if (!complete) {
                deleteAfterFailure(part)
                deleteAfterFailure(destination)
            }
        }
    }

    private fun deleteAfterFailure(file: File) {
        try {
            Files.deleteIfExists(file.toPath())
        } catch (e: IOException) {
            Log.e(TAG, "Faulty clip file could not be removed: $file", e)
        } catch (e: SecurityException) {
            Log.e(TAG, "Faulty clip file could not be removed: $file", e)
        }
    }

    private fun safeSegment(value: String, fallback: String): String {
        val cleaned = value
            .replace(Regex("[<>:\"/\\\\|?*]"), "_")
            .replace(Regex("\\.\\.+"), "_")
            .replace(Regex("^[A-Za-z]:"), "_")
            .replace(Regex("[\\x00-\\x1F]"), "_")
            .trim().trim('.')
            .take(MAX_SEGMENT)
            .trimEnd(' ', '.')
        if (cleaned.isBlank()) return fallback
        // Windows device names (CON, NUL, COM1 …) are not valid file names even with an extension.
        val base = cleaned.substringBefore('.').trimEnd()
        return if (RESERVED.matches(base)) "_$cleaned" else cleaned
    }

    private companion object {
        const val TAG = "FileClipSaver"
        const val MAX_SEGMENT = 120
        val RESERVED = Regex("(?i)(CON|PRN|AUX|NUL|COM[0-9]|LPT[0-9])")
    }
}
