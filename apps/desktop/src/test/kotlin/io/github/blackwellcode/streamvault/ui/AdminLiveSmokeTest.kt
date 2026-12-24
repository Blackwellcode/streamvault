package io.github.blackwellcode.streamvault.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.jetbrains.skia.EncodedImageFormat
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import io.github.blackwellcode.streamvault.ServerStore
import io.github.blackwellcode.streamvault.admin.AdminClient
import io.github.blackwellcode.streamvault.admin.AdminResult
import io.github.blackwellcode.streamvault.admin.AdminViewModel
import io.github.blackwellcode.streamvault.data.StreamVaultClient
import io.github.blackwellcode.streamvault.data.SessionCookieJar
import io.github.blackwellcode.streamvault.desktop.store.DpapiCookieStorage
import io.github.blackwellcode.streamvault.platform.AppDirs
import java.io.File

/**
 * Check against the real server using the app's stored session; read-only.
 * Only runs with environment variable STREAMVAULT_LIVE=1; screenshots go to STREAMVAULT_SHOTS (folder).
 */
class AdminLiveSmokeTest {

    private fun client(): StreamVaultClient = StreamVaultClient(
        baseUrl = ServerStore().load() ?: ServerStore.UNSET,
        cookieJar = SessionCookieJar(
            server = ServerStore().load() ?: ServerStore.UNSET,
            storage = DpapiCookieStorage(File(AppDirs.dataDir, "cookies.bin")),
        ),
    )

    @Test fun readsAdminDataAndRendersEverySection() {
        assumeTrue(System.getenv("STREAMVAULT_LIVE") == "1")
        val base = client()
        val admin = AdminClient(base.baseUrl, base.media)
        runBlocking {
            val overview = admin.overview()
            assertTrue("Overview: $overview", overview is AdminResult.Ok)
            val o = (overview as AdminResult.Ok).value
            println("LIVE failed=${o.failed} archives=${o.archives.size} sources=${o.archives.sumOf { it.sources.size }} " +
                "tasks=${o.taskQueue.totalActive} bans=${o.bans.size} logs=${o.loginLogs.size} " +
                "backups=${o.backups.size} health=${o.recordingHealth.size}")
            val users = admin.users(); val groups = admin.groups()
            assertTrue("Users: $users", users is AdminResult.Ok)
            assertTrue("Groups: $groups", groups is AdminResult.Ok)
            println("LIVE users=${(users as AdminResult.Ok).value.size} groups=${(groups as AdminResult.Ok).value.size}")
        }

        val shots = System.getenv("STREAMVAULT_SHOTS")?.let(::File) ?: return
        shots.mkdirs()
        for (section in AdminSection.entries) {
            val vm = AdminViewModel(AdminClient(base.baseUrl, base.media), onLoggedOut = {})
            vm.refresh()
            runBlocking { withTimeout(30_000) { while (vm.state.value.overview == null || vm.state.value.loading) kotlinx.coroutines.delay(100) } }
            assertNotNull(vm.state.value.overview)
            val scene = ImageComposeScene(width = 1400, height = 1000, density = Density(1f)) {
                StreamVaultTheme {
                    AdminScreen(vm, section, Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background))
                }
            }
            var t = 0L
            repeat(5) { scene.render(t); t += 100_000_000L; Thread.sleep(200) }
            val png = scene.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes
            File(shots, "admin_${section.ordinal}_${section.name}.png").writeBytes(png)
            scene.close()
            vm.clear()
        }
    }

    private fun shoot(dir: File, name: String, content: @androidx.compose.runtime.Composable () -> Unit) {
        val scene = ImageComposeScene(width = 1400, height = 1000, density = Density(1f)) {
            StreamVaultTheme {
                androidx.compose.foundation.layout.Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) { content() }
            }
        }
        var t = 0L
        repeat(5) { scene.render(t); t += 100_000_000L; Thread.sleep(200) }
        File(dir, "$name.png").writeBytes(scene.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
        scene.close()
    }

    /** New pages with real data: VOD management, search, clips, Settings (read-only). */
    @Test fun rendersNewPages() {
        assumeTrue(System.getenv("STREAMVAULT_LIVE") == "1")
        val shots = System.getenv("STREAMVAULT_SHOTS")?.let(::File) ?: return
        shots.mkdirs()
        val base = client()

        val admin = AdminViewModel(AdminClient(base.baseUrl, base.media), onLoggedOut = {},
            vodLoader = { a, p -> base.channelVods(a, p) })
        admin.refresh()
        runBlocking { withTimeout(30_000) { while (admin.state.value.overview == null || admin.state.value.loading) kotlinx.coroutines.delay(100) } }
        val archive = admin.state.value.overview!!.archives.first().archive
        admin.openVods(archive)
        runBlocking { withTimeout(30_000) { while (admin.state.value.vodBrowser?.loading != false) kotlinx.coroutines.delay(100) } }
        val b = admin.state.value.vodBrowser!!
        println("LIVE vods archive=$archive page=${b.page}/${b.totalPages} count=${b.vods.size} error=${b.error}")
        assertTrue(b.error == null && b.vods.isNotEmpty())
        shoot(shots, "new_vod_admin") { AdminScreen(admin, AdminSection.Channels, Modifier.fillMaxSize()) }
        admin.clear()

        val search = io.github.blackwellcode.streamvault.desktop.search.SearchViewModel(
            loadChannels = base::channels,
            loadVods = { c, p -> base.channelVods(c, p) },
            onLoggedOut = {},
            pauseMs = 300,
            maxPagesPerChannel = 2,
        )
        search.rebuild()
        runBlocking { withTimeout(120_000) { while (search.state.value.indexing) kotlinx.coroutines.delay(200) } }
        val firstWord = b.vods.first().title.split(' ').firstOrNull { it.length >= 4 } ?: archive
        search.setQuery(firstWord)
        val st = search.state.value
        println("LIVE search indexed=${st.indexedVods} partial=${st.partial} query='$firstWord' channels=${st.results.channels.size} vods=${st.results.vods.size}")
        assertTrue(st.results.vods.isNotEmpty())
        shoot(shots, "new_search") {
            AllVodsScreen(
                server = st.vods, channels = emptyList(),
                disk = io.github.blackwellcode.streamvault.desktop.local.LocalCatalogState.NoLibrary, diskRefreshing = false,
                indexing = st.indexing, indexedVods = st.indexedVods, partial = st.partial, error = st.error,
                query = st.query, onQuery = {}, channelHits = st.results.channels, onOpenChannel = {},
                progressOf = { null }, localProgressOf = { null }, onPlay = { _, _ -> }, onOpenLocal = {},
                onChooseFolder = {}, onRefresh = {},
            )
        }

        val clips = io.github.blackwellcode.streamvault.desktop.clip.ClipLibrary()
        println("LIVE clips=${clips.list().size}")
        shoot(shots, "new_clips") { ClipsScreen(clips) }

        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob())
        val player = io.github.blackwellcode.streamvault.player.PlayerViewModel(
            base,
            io.github.blackwellcode.streamvault.player.PositionStore(io.github.blackwellcode.streamvault.platform.Prefs(null)),
            io.github.blackwellcode.streamvault.player.PlayerPrefs(io.github.blackwellcode.streamvault.platform.Prefs(null)),
            { error("no player in the screenshot test") },
            scope,
        )
        shoot(shots, "new_settings") {
            SettingsScreen(
                playerVm = player,
                theme = Vault.theme,
                onPickTheme = {},
                autostart = AutostartControl(true) {},
                liveAlerts = io.github.blackwellcode.streamvault.desktop.live.LiveAlertPrefs(io.github.blackwellcode.streamvault.platform.Prefs(null)),
                chatFilter = io.github.blackwellcode.streamvault.desktop.chat.ChatFilterPrefs(io.github.blackwellcode.streamvault.platform.Prefs(null)),
                channels = emptyList(),
                appVersion = "0.1.0",
                onLogout = {},
            )
        }
    }
}
