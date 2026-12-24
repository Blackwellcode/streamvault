package io.github.blackwellcode.streamvault.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import io.github.blackwellcode.streamvault.AppViewModel
import io.github.blackwellcode.streamvault.ServerStore
import io.github.blackwellcode.streamvault.admin.AdminClient
import io.github.blackwellcode.streamvault.admin.AdminViewModel
import io.github.blackwellcode.streamvault.data.InMemoryCookieStorage
import io.github.blackwellcode.streamvault.data.SessionCookieJar
import io.github.blackwellcode.streamvault.data.StreamVaultClient
import io.github.blackwellcode.streamvault.platform.Prefs
import io.github.blackwellcode.streamvault.player.PositionStore
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.jetbrains.skia.EncodedImageFormat
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * Renders the desktop pictures in docs/screenshots from a demo server (scripts/demo_seed.py) without opening a window.
 * Only runs with STREAMVAULT_DEMO_URL, STREAMVAULT_DEMO_USER, STREAMVAULT_DEMO_PASSWORD and STREAMVAULT_SHOTS (folder).
 */
class ScreenshotTest {

    @Test fun rendersDocumentationScreenshots() {
        val server = System.getenv("STREAMVAULT_DEMO_URL").orEmpty()
        val shots = System.getenv("STREAMVAULT_SHOTS").orEmpty()
        assumeTrue(server.isNotEmpty() && shots.isNotEmpty())
        val dir = File(shots).apply { mkdirs() }

        val client = StreamVaultClient(ServerStore.UNSET, SessionCookieJar(ServerStore.UNSET, InMemoryCookieStorage()))
        SingletonImageLoader.setUnsafe { context ->
            ImageLoader.Builder(context)
                .components { add(OkHttpNetworkFetcherFactory(callFactory = { client.http })) }
                .build()
        }
        val app = AppViewModel(client, PositionStore(Prefs(null)), ServerStore(Prefs(null)), channelPollMs = 0)
        waitFor { !app.state.value.starting }
        app.login(server, System.getenv("STREAMVAULT_DEMO_USER").orEmpty(), System.getenv("STREAMVAULT_DEMO_PASSWORD").orEmpty())
        waitFor { app.state.value.loggedIn && !app.state.value.library.channels.isNullOrEmpty() && app.state.value.library.recent.vods.isNotEmpty() }
        val admin = AdminViewModel(AdminClient(client::baseUrl, client.media), onLoggedOut = {})
        admin.refresh()
        waitFor { admin.state.value.overview != null && !admin.state.value.loading }

        shoot(dir, "desktop_home") { Library(app, admin, null) }
        shoot(dir, "desktop_admin") { Library(app, admin, LibraryTab.Admin) }
        app.openChannel(app.state.value.library.channels!!.first())
        waitFor { app.state.value.library.channelVods.vods.isNotEmpty() }
        shoot(dir, "desktop_channel") { Library(app, admin, null) }
        admin.clear()
    }

    @Composable
    private fun Library(app: AppViewModel, admin: AdminViewModel, tab: LibraryTab?) {
        val state by app.state.collectAsState()
        LibraryScreen(
            library = state.library,
            onLogout = {}, onRefresh = {}, onLoadMoreRecent = {}, onOpenChannel = {}, onCloseChannel = {},
            onLoadMoreChannelVods = {}, onReloadChannel = {}, onOpenLive = {}, onPlayVod = {}, onThemeChange = {},
            adminContent = { AdminScreen(admin) },
            vodsContent = {}, clipsContent = {}, settingsContent = { _ -> },
            requestedTab = tab,
        )
    }

    private fun waitFor(condition: () -> Boolean) = runBlocking {
        withTimeout(30_000) { while (!condition()) delay(50) }
    }

    private fun shoot(dir: File, name: String, content: @Composable () -> Unit) {
        val scene = ImageComposeScene(width = 1920, height = 1200, density = Density(1.5f)) {
            StreamVaultTheme {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) { content() }
            }
        }
        // Enough frames for thumbnails to load and entrance animations to finish.
        var time = 0L
        repeat(30) { scene.render(time); time += 100_000_000L; Thread.sleep(100) }
        val png = checkNotNull(scene.render(time).encodeToData(EncodedImageFormat.PNG))
        File(dir, "$name.png").writeBytes(png.bytes)
        scene.close()
    }
}
