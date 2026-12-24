package io.github.blackwellcode.streamvault.player

import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import io.github.blackwellcode.streamvault.data.ClipJob
import io.github.blackwellcode.streamvault.data.ClipPolling
import io.github.blackwellcode.streamvault.data.ClipResult
import io.github.blackwellcode.streamvault.data.ClipStatus
import java.io.IOException
import java.io.OutputStream

/** Server calls that the clip flow needs (implemented by StreamVaultClient). */
interface ClipApi {
    /** [behindSec]: live only, seconds behind the live edge; the clip ends where the viewer is. */
    suspend fun startClip(channel: String, vodFilename: String?, positionSec: Double?, behindSec: Double? = null): ClipResult
    suspend fun trimClip(streamer: String, clipFilename: String, startSec: Double, endSec: Double): ClipResult
    suspend fun clipJob(jobId: String): ClipResult
    suspend fun downloadClip(mediaUrl: String, sink: OutputStream): Long
}

/** Stores the file in the gallery and returns the content URI as text. */
fun interface ClipSaver {
    suspend fun save(job: ClipJob, write: suspend (OutputStream) -> Unit): String
}

sealed interface ClipUiState {
    data object Idle : ClipUiState
    data class Working(val message: String) : ClipUiState
    /** Clip is on the server and (with [galleryUri]) in the gallery. */
    data class Saved(val job: ClipJob, val galleryUri: String, val trimmed: Boolean) : ClipUiState
    data class Failed(val message: String) : ClipUiState
}

/**
 * App-wide clip flow: start the job, poll its status, load the finished file into the gallery.
 * Runs in [scope] (Application), so that a closed player does not abort the download.
 */
class ClipController(
    private val api: ClipApi,
    private val saver: ClipSaver,
    private val scope: CoroutineScope,
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val logError: (String, Throwable) -> Unit = { msg, e -> Log.e(TAG, msg, e) },
) {
    private val _state = MutableStateFlow<ClipUiState>(ClipUiState.Idle)
    val state: StateFlow<ClipUiState> = _state.asStateFlow()

    private var running: Job? = null

    /** Channel of the last clip job, for the image in the notification. */
    var streamer: String? = null
        private set

    val busy: Boolean get() = running?.isActive == true

    fun clipLive(channel: String, behindSec: Double? = null) =
        launchFlow(channel, trimmed = false) { api.startClip(channel, null, null, behindSec) }

    fun clipVod(channel: String, filename: String, positionSec: Double) =
        launchFlow(channel, trimmed = false) { api.startClip(channel, filename, positionSec) }

    /** Loads a finished server clip (e.g. from the clip overview) into the gallery. */
    fun fetch(job: ClipJob): Boolean =
        launchFlow(job.streamer, trimmed = false, message = "Clip is being loaded into the gallery…") { ClipResult.Ok(job) }

    fun trim(job: ClipJob, startSec: Double, endSec: Double): Boolean {
        val name = job.clipFilename ?: return false
        return launchFlow(job.streamer, trimmed = true) { api.trimClip(job.streamer, name, startSec, endSec) }
    }

    /** Message read: back to Idle (running jobs remain untouched). */
    fun dismiss() {
        if (!busy) _state.value = ClipUiState.Idle
    }

    /** Signed out: the running clip belongs to the previous account, so stop it and forget its message. */
    fun reset() {
        running?.cancel()
        running = null
        streamer = null
        _state.value = ClipUiState.Idle
    }

    private fun launchFlow(
        channel: String,
        trimmed: Boolean,
        message: String = if (trimmed) "Clip is being trimmed…" else "Clip is being created…",
        start: suspend () -> ClipResult,
    ): Boolean {
        if (busy) return false
        streamer = channel
        _state.value = ClipUiState.Working(message)
        running = scope.launch {
            _state.value = try {
                runFlow(trimmed, start)
            } catch (e: CancellationException) {
                throw e
            } catch (e: RuntimeException) {
                logError("Clip flow cancelled", e)
                ClipUiState.Failed("Clip failed: ${e.message ?: e.javaClass.simpleName}")
            }
        }
        return true
    }

    private suspend fun runFlow(trimmed: Boolean, start: suspend () -> ClipResult): ClipUiState {
        val deadline = nowMs() + ClipPolling.TIMEOUT_MS
        val result = start()
        var job = when (result) {
            is ClipResult.Ok -> result.job
            ClipResult.LoggedOut -> return ClipUiState.Failed("Signed out, please sign in again")
            ClipResult.Forbidden -> return ClipUiState.Failed("Clips are for admins only")
            is ClipResult.Failed -> return ClipUiState.Failed(result.message)
        }
        var pollErrors = 0
        while (true) {
            when (job.status) {
                ClipStatus.DONE -> return save(job, trimmed)
                ClipStatus.ERROR -> return ClipUiState.Failed(job.message.ifBlank { "Clip failed" })
                else -> Unit
            }
            if (nowMs() >= deadline) return ClipUiState.Failed("Clip takes too long")
            delay(ClipPolling.INTERVAL_MS)
            // Brief network dropouts while polling do not abort: the server keeps trimming.
            when (val polled = api.clipJob(job.id)) {
                is ClipResult.Ok -> { job = polled.job; pollErrors = 0 }
                ClipResult.LoggedOut -> return ClipUiState.Failed("Signed out, please sign in again")
                ClipResult.Forbidden -> return ClipUiState.Failed("Clips are for admins only")
                is ClipResult.Failed -> {
                    pollErrors++
                    if (pollErrors >= MAX_POLL_ERRORS) return ClipUiState.Failed(polled.message)
                }
            }
        }
    }

    private suspend fun save(job: ClipJob, trimmed: Boolean): ClipUiState {
        val url = job.mediaUrl ?: return ClipUiState.Failed("Clip is on the server, but without a download address")
        _state.value = ClipUiState.Working("Clip is being loaded into the gallery…")
        return try {
            val uri = saver.save(job) { out ->
                if (api.downloadClip(url, out) <= 0L) throw IOException("Clip file is empty")
            }
            ClipUiState.Saved(job, uri, trimmed)
        } catch (e: IOException) {
            ClipUiState.Failed("Clip is on the server, gallery failed: ${e.message ?: "Error"}")
        }
    }

    private companion object {
        const val TAG = "ClipController"

        /** This many consecutive polling errors are tolerated. */
        const val MAX_POLL_ERRORS = 3
    }
}
