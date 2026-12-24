package io.github.blackwellcode.streamvault.player

import io.github.blackwellcode.streamvault.platform.Log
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
    suspend fun startClip(channel: String, vodFilename: String?, positionSec: Double?): ClipResult
    suspend fun trimClip(streamer: String, clipFilename: String, startSec: Double, endSec: Double): ClipResult
    suspend fun clipJob(jobId: String): ClipResult
    suspend fun downloadClip(mediaUrl: String, sink: OutputStream): Long
}

/** Saves the file in the clip folder and returns the file path as text. */
fun interface ClipSaver {
    suspend fun save(job: ClipJob, write: suspend (OutputStream) -> Unit): String
}

sealed interface ClipUiState {
    data object Idle : ClipUiState
    data class Working(val message: String) : ClipUiState
    /** Clip is on the server and (with [galleryUri]) in the clip folder. */
    data class Saved(val job: ClipJob, val galleryUri: String, val trimmed: Boolean) : ClipUiState
    data class Failed(val message: String) : ClipUiState
}

/**
 * App-wide clip workflow: start job, poll status, download the finished file into the clip folder.
 * Runs in [scope] (Application) so closing the player does not cancel the download.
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

    private val lock = Any()
    private var running: Job? = null

    /** Counts started flows and resets: a flow that ends late must not change the state any more. */
    private var flow = 0

    val busy: Boolean get() = running?.isActive == true

    fun clipLive(channel: String) = launchFlow(trimmed = false) { api.startClip(channel, null, null) }

    fun clipVod(channel: String, filename: String, positionSec: Double) =
        launchFlow(trimmed = false) { api.startClip(channel, filename, positionSec) }

    fun trim(job: ClipJob, startSec: Double, endSec: Double): Boolean {
        val name = job.clipFilename ?: return false
        return launchFlow(trimmed = true) { api.trimClip(job.streamer, name, startSec, endSec) }
    }

    /** Message read: back to Idle (running jobs remain untouched). */
    fun dismiss() {
        if (!busy) _state.value = ClipUiState.Idle
    }

    /** Signed out: cancel the flow, its message belongs to the old account. */
    fun reset() = synchronized(lock) {
        flow++
        running?.cancel()
        running = null
        _state.value = ClipUiState.Idle
    }

    private fun launchFlow(trimmed: Boolean, start: suspend () -> ClipResult): Boolean = synchronized(lock) {
        if (busy) return false
        val id = ++flow
        val show: (ClipUiState) -> Unit = { next -> synchronized(lock) { if (id == flow) _state.value = next } }
        _state.value = ClipUiState.Working(if (trimmed) "Clip is being trimmed…" else "Clip is being created…")
        running = scope.launch {
            val result = try {
                runFlow(trimmed, show, start)
            } catch (e: CancellationException) {
                throw e
            } catch (e: RuntimeException) {
                logError("Clip flow cancelled", e)
                ClipUiState.Failed("Clip failed: ${e.message ?: e.javaClass.simpleName}")
            }
            show(result)
        }
        true
    }

    private suspend fun runFlow(trimmed: Boolean, show: (ClipUiState) -> Unit, start: suspend () -> ClipResult): ClipUiState {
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
                ClipStatus.DONE -> return save(job, trimmed, show)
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

    private suspend fun save(job: ClipJob, trimmed: Boolean, show: (ClipUiState) -> Unit): ClipUiState {
        val url = job.mediaUrl ?: return ClipUiState.Failed("Clip is on the server, but without a download address")
        show(ClipUiState.Working("Saving clip…"))
        return try {
            val uri = saver.save(job) { out ->
                if (api.downloadClip(url, out) <= 0L) throw IOException("Clip file is empty")
            }
            ClipUiState.Saved(job, uri, trimmed)
        } catch (e: IOException) {
            ClipUiState.Failed("Clip is on the server, saving to clip folder failed: ${e.message ?: "Error"}")
        }
    }

    private companion object {
        const val TAG = "ClipController"

        /** This many consecutive polling errors are tolerated. */
        const val MAX_POLL_ERRORS = 3
    }
}
