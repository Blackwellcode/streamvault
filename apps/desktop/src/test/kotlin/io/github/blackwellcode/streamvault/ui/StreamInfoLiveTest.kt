package io.github.blackwellcode.streamvault.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Test
import io.github.blackwellcode.streamvault.ServerStore
import io.github.blackwellcode.streamvault.data.ApiResult
import io.github.blackwellcode.streamvault.data.LiveResult
import io.github.blackwellcode.streamvault.data.StreamVaultClient
import io.github.blackwellcode.streamvault.data.SessionCookieJar
import io.github.blackwellcode.streamvault.desktop.live.StreamInfoSource
import io.github.blackwellcode.streamvault.desktop.store.DpapiCookieStorage
import io.github.blackwellcode.streamvault.platform.AppDirs
import io.github.blackwellcode.streamvault.player.LivePhase
import io.github.blackwellcode.streamvault.player.LiveUiState
import java.io.File
import java.time.Instant

/**
 * Stream info from the real server using the app's stored session; read-only.
 * Only runs with STREAMVAULT_LIVE=1; with STREAMVAULT_SHOTS (folder) a screenshot of the header bar is taken.
 */
class StreamInfoLiveTest {

    @Test fun readsStreamInfoOfLiveChannel() {
        assumeTrue(System.getenv("STREAMVAULT_LIVE") == "1")
        val base = StreamVaultClient(
            baseUrl = ServerStore().load() ?: ServerStore.UNSET,
        cookieJar = SessionCookieJar(
                server = ServerStore().load() ?: ServerStore.UNSET,
                storage = DpapiCookieStorage(File(AppDirs.dataDir, "cookies.bin")),
            ),
        )
        val channels = when (val r = runBlocking { base.channels() }) {
            is ApiResult.Ok -> r.value.channels
            else -> { fail("Channel list could not be loaded: $r"); return }
        }
        val live = channels.filter { it.live || it.twitchLive }
        println("LIVE channels=${channels.size} live=${live.size}")
        assumeTrue("No channel live", live.isNotEmpty())
        val channel = live.first()
        val source = StreamInfoSource(base.baseUrl, base.media)
        val info = when (val r = runBlocking { source.fetch(channel.liveKey) }) {
            is LiveResult.Ok -> r.value
            else -> { fail("Stream info could not be loaded: $r"); return }
        }
        println("LIVE info channel=${channel.liveKey} live=${info?.live} recording=${info?.recording} startedAt=${info?.startedAt} viewers=${info?.viewers} game=${info?.game}")
        assertTrue(info != null && info.startedAt != null)
        val state = LiveUiState(key = channel.liveKey, displayName = channel.displayName, phase = LivePhase.Idle)
        println("LIVE meta=" + liveMetaParts(state, info, Instant.now()).joinToString(" · ") { it.text })

        val shots = System.getenv("STREAMVAULT_SHOTS")?.let(::File) ?: return
        shots.mkdirs()
        val scene = ImageComposeScene(width = 1400, height = 200, density = Density(1f)) {
            StreamVaultTheme {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                    LiveInfoBar(
                        name = channel.displayName, state = state, info = info,
                        onBack = {}, fullscreen = false, onToggleFullscreen = {},
                        onClip = {}, clipBusy = false,
                    )
                }
            }
        }
        var t = 0L
        repeat(3) { scene.render(t); t += 100_000_000L; Thread.sleep(200) }
        File(shots, "live_info_bar.png").writeBytes(scene.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
        scene.close()
    }
}
