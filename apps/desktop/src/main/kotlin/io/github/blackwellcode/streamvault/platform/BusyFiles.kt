package io.github.blackwellcode.streamvault.platform

import java.io.File
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.StandardCopyOption

/**
 * File access that waits out short Windows locks (virus scanner, backup, second instance).
 * Without a lock there is no delay; after the last attempt the error is thrown as usual.
 */
object BusyFiles {
    private val WAITS_MS = longArrayOf(20, 40, 80, 160, 300)

    fun <T> retry(action: () -> T): T {
        for (wait in WAITS_MS) {
            try {
                return action()
            } catch (e: NoSuchFileException) {
                throw e // Waiting does not help.
            } catch (e: AtomicMoveNotSupportedException) {
                throw e
            } catch (e: IOException) {
                Log.w(TAG, "File is busy, next attempt in $wait ms: ${e.javaClass.simpleName}")
                Thread.sleep(wait)
            }
        }
        return action()
    }

    /** Replaces [target] in one step with the content written by [write]; the temp file never stays behind. */
    fun replace(target: File, write: (File) -> Unit) {
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, target.name + ".tmp")
        try {
            retry { write(tmp) }
            try {
                retry { Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE) }
            } catch (e: AtomicMoveNotSupportedException) {
                Log.w(TAG, "Atomic replacement not supported, replacing directly: ${target.path}")
                retry { Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING) }
            }
        } finally {
            try {
                Files.deleteIfExists(tmp.toPath())
            } catch (e: IOException) {
                Log.e(TAG, "Temp file could not be deleted: ${tmp.path}", e)
            }
        }
    }

    private const val TAG = "BusyFiles"
}
