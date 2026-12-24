package io.github.blackwellcode.streamvault.desktop.local

import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.withLock
import io.github.blackwellcode.streamvault.data.Vod
import io.github.blackwellcode.streamvault.platform.Log
import io.github.blackwellcode.streamvault.platform.AppDirs
import java.io.File
import java.io.IOException
import java.nio.file.InvalidPathException

private const val TAG = "LocalCatalog"

/** A local VOD in the form that the app's lists and player understand. */
data class LocalEntry(
    val local: LocalVod,
    val vod: Vod,
)

/** Builds the [Vod] for cards and player from a [LocalVod]: name = relKey, media URL = `file:` URI. */
internal fun localToVod(local: LocalVod, thumb: File?, durationSec: Double?): Vod = Vod(
    channel = local.channel,
    name = local.relKey,
    title = local.title,
    category = local.game.ifBlank { local.category },
    durationSec = (local.durationSec ?: durationSec ?: 0.0).toLong(),
    recordedTs = local.recordedAtMs / 1000,
    sizeBytes = local.sizeBytes,
    thumbUrl = thumb?.toPath()?.toUri()?.toString().orEmpty(),
    mediaUrl = local.file.toPath().toUri().toString(),
    chatUrl = "",
)

sealed interface LocalCatalogState {
    data object Loading : LocalCatalogState

    /** No folder chosen yet, or the chosen folder is not there. */
    data object NoLibrary : LocalCatalogState
    data class Ready(val root: File, val entries: List<LocalEntry>, val channels: List<String>) : LocalCatalogState

    /** Reading aborted (drive removed, access denied …); details are in the log. */
    data class Failed(val reason: String) : LocalCatalogState
}

/** Reads the local recordings in the background and never changes them. */
class LocalCatalog(
    private val scope: CoroutineScope,
    private val findRoot: () -> File?,
    private val thumbSource: ThumbSource = LocalThumbGenerator(File(AppDirs.dataDir, "thumbs")),
) {
    private val _state = MutableStateFlow<LocalCatalogState>(LocalCatalogState.Loading)
    val state: StateFlow<LocalCatalogState> = _state.asStateFlow()
    private val _refreshing = MutableStateFlow(false)
    val refreshing: StateFlow<Boolean> = _refreshing.asStateFlow()
    private var job: Job? = null

    /** First reading; later only via [reload]. */
    fun ensureLoaded() {
        if (job == null || _state.value is LocalCatalogState.NoLibrary || _state.value is LocalCatalogState.Failed) reload()
    }

    fun reload() {
        job?.cancel()
        _refreshing.value = true
        if (_state.value !is LocalCatalogState.Ready) _state.value = LocalCatalogState.Loading
        job = scope.launch(Dispatchers.IO) {
            val result = withContext(Dispatchers.IO) {
                try {
                    scan()
                } catch (e: IOException) {
                    Log.e(TAG, "Local library not readable", e)
                    LocalCatalogState.Failed(e.message ?: "Read error")
                } catch (e: SecurityException) {
                    Log.e(TAG, "No access to the local library", e)
                    LocalCatalogState.Failed("No access")
                } catch (e: InvalidPathException) {
                    Log.e(TAG, "Invalid path in the local library", e)
                    LocalCatalogState.Failed("Invalid path: ${e.input}")
                }
            }
            _state.value = result
            _refreshing.value = false
            if (result is LocalCatalogState.Ready) generateMissingThumbs(result)
        }
    }

    private fun scan(): LocalCatalogState {
        val root = findRoot() ?: return LocalCatalogState.NoLibrary
        val library = LocalLibrary(root)
        if (!library.available()) return LocalCatalogState.NoLibrary
        val vods = library.scan()
        val entries = vods.map { v -> LocalEntry(v, localToVod(v, thumbSource.image(v), null)) }
        return LocalCatalogState.Ready(root, entries, library.channels(vods))
    }

    private suspend fun generateMissingThumbs(initial: LocalCatalogState.Ready) = coroutineScope {
        val pending = initial.entries.filter { it.vod.thumbUrl.isBlank() }
        if (pending.isEmpty()) return@coroutineScope
        val entries = initial.entries.toMutableList()
        val semaphore = Semaphore(2)
        val lock = kotlinx.coroutines.sync.Mutex()
        var completed = 0
        var lastPublish = System.nanoTime()
        pending.map { entry ->
            async {
                currentCoroutineContext().ensureActive()
                // runInterruptible: cancelling (re-read) interrupts waiting for ffmpeg, the process is then terminated.
                val image = semaphore.withPermit { runInterruptible(Dispatchers.IO) { thumbSource.generate(entry.local) } }
                if (image != null) {
                    lock.withLock {
                        val index = entries.indexOfFirst { it.local.relKey == entry.local.relKey }
                        if (index >= 0) entries[index] = entry.copy(vod = localToVod(entry.local, image, entry.vod.durationSec.toDouble()))
                        completed++
                        val now = System.nanoTime()
                        if (completed % 10 == 0 || now - lastPublish >= 2_000_000_000L) {
                            _state.value = initial.copy(entries = entries.toList())
                            lastPublish = now
                        }
                    }
                }
            }
        }.awaitAll()
        _state.value = initial.copy(entries = entries.toList())
    }
}
