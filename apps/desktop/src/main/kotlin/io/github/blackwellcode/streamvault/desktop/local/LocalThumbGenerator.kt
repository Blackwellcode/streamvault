package io.github.blackwellcode.streamvault.desktop.local

import io.github.blackwellcode.streamvault.platform.AppDirs
import io.github.blackwellcode.streamvault.platform.Log
import java.io.File
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/** Local thumbnail cache and generator. It never writes beside the video. */
interface ThumbSource {
    fun image(vod: LocalVod): File?
    fun generate(vod: LocalVod): File?
}

class LocalThumbGenerator(
    private val directory: File = File(AppDirs.dataDir, "thumbs"),
    private val pathValue: String? = System.getenv("PATH"),
    private val localAppData: String? = System.getenv("LOCALAPPDATA"),
) : ThumbSource {
    private val failedFile = File(directory, "failed.txt")
    private val failed: MutableSet<String> by lazy { readFailed() }
    private var warnedMissing = false

    /** Timeouts in this session per file: no further attempts after [MAX_TIMEOUTS] until restart. */
    private val timeouts = java.util.concurrent.ConcurrentHashMap<String, Int>()

    override fun image(vod: LocalVod): File? = File(directory, "${key(vod)}.jpg").takeIf { it.isFile }

    override fun generate(vod: LocalVod): File? {
        image(vod)?.let { return it }
        val key = key(vod)
        // Only one ffmpeg process per file at a time (a canceled run may still be alive alongside the new one).
        val keyLock = keyLocks.computeIfAbsent(key) { Any() }
        return synchronized(keyLock) {
            try {
                image(vod) ?: generateLocked(vod, key)
            } finally {
                keyLocks.remove(key, keyLock)
            }
        }
    }

    private fun generateLocked(vod: LocalVod, key: String): File? {
        if (synchronized(this) { key in failed }) return null
        if ((timeouts[key] ?: 0) >= MAX_TIMEOUTS) return null
        val ffmpeg = findFfmpeg()
        if (ffmpeg == null) {
            if (synchronized(this) { !warnedMissing.also { warnedMissing = true } }) {
                Log.w(TAG, "ffmpeg.exe not found; local thumbnails will not be generated")
            }
            return null
        }
        val target = File(directory, "$key.jpg")
        val temp = File(directory, "$key.${System.nanoTime()}.tmp.jpg")
        try {
            // createDirectories instead of mkdirs: two concurrent runs must not interfere when creating the folder for the first time.
            Files.createDirectories(directory.toPath())
            // Duration unknown and file shorter than the seek point: ffmpeg exits without a frame, so retry from the start.
            val seeks = listOf(seekSecond(vod.durationSec), 0).distinct()
            for (seek in seeks) {
                when (runFfmpeg(ffmpeg, seek, vod.file, temp)) {
                    FfmpegResult.Frame -> break
                    FfmpegResult.NoFrame -> continue
                    FfmpegResult.Error -> { markFailed(vod, key); return null }
                    FfmpegResult.Timeout -> {
                        // A timeout (e.g. drive still spinning up) is not a file error: the next scan retries, at most [MAX_TIMEOUTS] times per session.
                        timeouts.merge(key, 1, Int::plus)
                        Log.w(TAG, "ffmpeg timed out: ${vod.file.path}")
                        return null
                    }
                }
            }
            if (!temp.isFile) {
                markFailed(vod, key)
                return null
            }
            try {
                Files.move(temp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
            return target
        } catch (e: IOException) {
            Log.e(TAG, "Could not generate thumbnail: ${vod.file.path}", e)
            markFailed(vod, key)
        } catch (e: SecurityException) {
            Log.e(TAG, "Access denied while generating thumbnail: ${vod.file.path}", e)
            markFailed(vod, key)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            // Cancellation (rescan, shutdown) is not a file defect: do not record it as a failed attempt.
            Log.w(TAG, "Thumbnail generation interrupted: ${vod.file.path}")
        } finally {
            try { Files.deleteIfExists(temp.toPath()) } catch (e: IOException) { Log.e(TAG, "Could not delete temporary thumbnail: ${temp.path}", e) }
            catch (e: SecurityException) { Log.e(TAG, "Access denied to temporary thumbnail: ${temp.path}", e) }
        }
        return null
    }

    private enum class FfmpegResult { Frame, NoFrame, Error, Timeout }

    /** Starts ffmpeg for a single frame; a still-running process is always terminated (including on cancellation). */
    private fun runFfmpeg(ffmpeg: File, seekSecond: Int, video: File, temp: File): FfmpegResult {
        val process = ProcessBuilder(
            ffmpeg.path, "-nostdin", "-hide_banner", "-loglevel", "error", "-ss", seekSecond.toString(),
            "-i", video.path, "-frames:v", "1", "-vf", "scale=384:-2", "-q:v", "5", "-y", temp.path,
        ).redirectInput(ProcessBuilder.Redirect.from(File("NUL")))
            .redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        try {
            if (!process.waitFor(FFMPEG_TIMEOUT_SEC, TimeUnit.SECONDS)) return FfmpegResult.Timeout
            return when {
                process.exitValue() != 0 -> FfmpegResult.Error
                temp.isFile && temp.length() > 0 -> FfmpegResult.Frame
                else -> FfmpegResult.NoFrame
            }
        } finally {
            if (process.isAlive) {
                process.destroyForcibly()
                // Wait briefly so Windows releases the lock on the temp file before deleting it.
                try { process.waitFor(5, TimeUnit.SECONDS) } catch (e: InterruptedException) { Thread.currentThread().interrupt() }
            }
        }
    }

    fun findFfmpeg(): File? {
        val executable = "ffmpeg.exe"
        val fromPath = pathValue.orEmpty().split(File.pathSeparator).asSequence()
            .map { File(it, executable) }.firstOrNull { it.isFile }
        return fromPath ?: localAppData?.let { File(it, "Microsoft/WinGet/Links/$executable") }?.takeIf { it.isFile }
    }

    private fun readFailed(): MutableSet<String> = try {
        if (failedFile.isFile) failedFile.readLines(Charsets.UTF_8).filter { it.isNotBlank() }.toMutableSet() else mutableSetOf()
    } catch (e: IOException) {
        Log.e(TAG, "Could not read failed attempts: ${failedFile.path}", e); mutableSetOf()
    } catch (e: SecurityException) {
        Log.e(TAG, "Access denied to failed attempts: ${failedFile.path}", e); mutableSetOf()
    }

    @Synchronized
    private fun markFailed(vod: LocalVod, key: String) {
        // A disconnected drive or moved file is not a defect: retry after it is plugged back in.
        if (!vod.file.isFile) {
            Log.w(TAG, "File unreachable, retrying thumbnail later: ${vod.file.path}")
            return
        }
        if (!failed.add(key)) return
        try {
            Files.createDirectories(directory.toPath())
            failedFile.appendText("$key\n", Charsets.UTF_8)
        } catch (e: IOException) { Log.e(TAG, "Could not save failed attempt", e) }
        catch (e: SecurityException) { Log.e(TAG, "Access denied while saving failed attempt", e) }
    }

    private fun key(vod: LocalVod): String = thumbKey(vod.relKey, vod.sizeBytes, vod.file.lastModified())

    companion object {
        /** `sha1("<relKey>|<size>|<mtime in whole seconds>")`: a changed file gets a new image. */
        internal fun thumbKey(relKey: String, sizeBytes: Long, mtimeMs: Long): String =
            MessageDigest.getInstance("SHA-1").digest("$relKey|$sizeBytes|${mtimeMs / 1000}".toByteArray())
                .joinToString("") { "%02x".format(it) }

        private const val TAG = "LocalThumbGenerator"
        private const val FFMPEG_TIMEOUT_SEC = 20L
        private const val MAX_TIMEOUTS = 2
        private val keyLocks = java.util.concurrent.ConcurrentHashMap<String, Any>()
        internal fun seekSecond(durationSec: Double?): Int = durationSec?.takeIf { it.isFinite() && it > 0 }
            ?.let { (it * 0.1).toInt().coerceAtLeast(5) } ?: 60
    }
}
