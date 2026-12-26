package io.github.blackwellcode.streamvault.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import java.awt.Dimension
import java.awt.Frame
import java.awt.GraphicsEnvironment
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import coil3.ImageLoader
import coil3.compose.setSingletonImageLoaderFactory
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import io.github.blackwellcode.streamvault.ui.pickFolder
import io.github.blackwellcode.streamvault.ui.AppAlertDialog
import io.github.blackwellcode.streamvault.ui.LocalAppWindow
import io.github.blackwellcode.streamvault.ui.LocalWindowActions
import io.github.blackwellcode.streamvault.ui.LocalWindowControlsInset
import io.github.blackwellcode.streamvault.ui.WindowActions
import io.github.blackwellcode.streamvault.ui.WindowControls
import io.github.blackwellcode.streamvault.ui.WindowControlsWidth
import io.github.blackwellcode.streamvault.ui.WindowDragHeight
import io.github.blackwellcode.streamvault.ui.WindowResizeEdge
import io.github.blackwellcode.streamvault.ui.windowDragArea
import io.github.blackwellcode.streamvault.AppViewModel
import io.github.blackwellcode.streamvault.admin.AdminClient
import io.github.blackwellcode.streamvault.admin.AdminViewModel
import io.github.blackwellcode.streamvault.ThemeStore
import io.github.blackwellcode.streamvault.AdminTwitchRecorder
import io.github.blackwellcode.streamvault.AvatarFillingApi
import io.github.blackwellcode.streamvault.AvatarLookup
import io.github.blackwellcode.streamvault.TWITCH_LANGUAGES
import io.github.blackwellcode.streamvault.TwitchBrowserModel
import io.github.blackwellcode.streamvault.TwitchFavorites
import io.github.blackwellcode.streamvault.data.twitchPlayerChannel
import io.github.blackwellcode.streamvault.platform.Prefs
import io.github.blackwellcode.streamvault.ui.AdminChannelList
import io.github.blackwellcode.streamvault.ui.AdminSection
import io.github.blackwellcode.streamvault.ui.ChannelListPrefs
import io.github.blackwellcode.streamvault.ui.FavoriteControls
import io.github.blackwellcode.streamvault.ui.StreamFavorite
import io.github.blackwellcode.streamvault.ui.TwitchBrowseScreen
import io.github.blackwellcode.streamvault.ui.streamChannel
import io.github.blackwellcode.streamvault.desktop.live.favoriteAlerts
import io.github.blackwellcode.streamvault.ServerStore
import io.github.blackwellcode.streamvault.data.Channel
import io.github.blackwellcode.streamvault.data.StreamVaultClient
import io.github.blackwellcode.streamvault.data.SessionCookieJar
import io.github.blackwellcode.streamvault.data.Vod
import io.github.blackwellcode.streamvault.desktop.clip.ClipLibrary
import io.github.blackwellcode.streamvault.desktop.local.LibraryFolder
import io.github.blackwellcode.streamvault.desktop.local.LocalCatalog
import io.github.blackwellcode.streamvault.desktop.local.LocalCatalogState
import io.github.blackwellcode.streamvault.desktop.local.LocalChat
import io.github.blackwellcode.streamvault.desktop.local.LocalEntry
import io.github.blackwellcode.streamvault.desktop.clip.FileClipSaver
import io.github.blackwellcode.streamvault.desktop.search.SearchViewModel
import io.github.blackwellcode.streamvault.desktop.media.MediaProxy
import io.github.blackwellcode.streamvault.desktop.player.VlcSupport
import io.github.blackwellcode.streamvault.desktop.player.VlcVideoPlayer
import io.github.blackwellcode.streamvault.desktop.player.vlcAudioArgs
import io.github.blackwellcode.streamvault.desktop.store.DpapiCookieStorage
import io.github.blackwellcode.streamvault.platform.AppDirs
import io.github.blackwellcode.streamvault.player.ClipController
import io.github.blackwellcode.streamvault.player.ClipUiState
import io.github.blackwellcode.streamvault.player.LivePhase
import io.github.blackwellcode.streamvault.player.LiveViewModel
import io.github.blackwellcode.streamvault.player.PlayerPhase
import io.github.blackwellcode.streamvault.player.PlayerPrefs
import io.github.blackwellcode.streamvault.player.PlayerViewModel
import io.github.blackwellcode.streamvault.player.PositionStore
import io.github.blackwellcode.streamvault.player.isShowing
import io.github.blackwellcode.streamvault.ui.AdminScreen
import io.github.blackwellcode.streamvault.ui.AutostartControl
import io.github.blackwellcode.streamvault.ui.ClipsScreen
import io.github.blackwellcode.streamvault.ui.HeldKeys
import io.github.blackwellcode.streamvault.ui.LocalHideChatUser
import io.github.blackwellcode.streamvault.ui.AllVodsScreen
import io.github.blackwellcode.streamvault.ui.LocalLiveWatch
import io.github.blackwellcode.streamvault.ui.SettingsScreen
import io.github.blackwellcode.streamvault.ui.ClipFeedback
import io.github.blackwellcode.streamvault.ui.LibraryScreen
import io.github.blackwellcode.streamvault.ui.LibraryTab
import io.github.blackwellcode.streamvault.ui.Shortcut
import io.github.blackwellcode.streamvault.ui.shortcutFor
import io.github.blackwellcode.streamvault.ui.LivePlayerScreen
import io.github.blackwellcode.streamvault.ui.LoginScreen
import io.github.blackwellcode.streamvault.ui.StreamVaultTheme
import io.github.blackwellcode.streamvault.ui.Vault
import io.github.blackwellcode.streamvault.ui.LocalWindowFocused
import io.github.blackwellcode.streamvault.ui.PlayerScreen
import io.github.blackwellcode.streamvault.ui.keepClicksInPopups
import io.github.blackwellcode.streamvault.ui.nextPartOf
import io.github.blackwellcode.streamvault.ui.vodNeighborsOf
import io.github.blackwellcode.streamvault.platform.Log
import androidx.compose.ui.window.Tray
import io.github.blackwellcode.streamvault.desktop.system.Autostart
import io.github.blackwellcode.streamvault.ui.rememberLogoPainter
import com.sun.jna.platform.win32.Win32Exception
import io.github.blackwellcode.streamvault.desktop.system.SingleInstance
import io.github.blackwellcode.streamvault.desktop.link.LiveLinkMessageDialog
import io.github.blackwellcode.streamvault.desktop.link.LiveLinkOpener
import io.github.blackwellcode.streamvault.desktop.link.LiveLinkOutcome
import io.github.blackwellcode.streamvault.desktop.link.StreamVaultLink
import io.github.blackwellcode.streamvault.desktop.link.ProtocolRegistration
import io.github.blackwellcode.streamvault.desktop.link.liveLinkMessage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNot
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import androidx.compose.ui.window.Notification
import androidx.compose.ui.window.rememberTrayState
import io.github.blackwellcode.streamvault.desktop.chat.ChatFilterPrefs
import io.github.blackwellcode.streamvault.desktop.chat.LocalChatFilter
import io.github.blackwellcode.streamvault.data.AccountAlerts
import io.github.blackwellcode.streamvault.data.TwitchResult
import io.github.blackwellcode.streamvault.desktop.live.AlertAccount
import io.github.blackwellcode.streamvault.desktop.live.AlertSync
import io.github.blackwellcode.streamvault.desktop.live.LiveWatchModel
import io.github.blackwellcode.streamvault.desktop.live.LiveWatchSource
import io.github.blackwellcode.streamvault.desktop.live.LiveAlertPrefs
import io.github.blackwellcode.streamvault.desktop.live.LiveAlertTracker
import io.github.blackwellcode.streamvault.desktop.live.PendingLiveAlert
import io.github.blackwellcode.streamvault.desktop.live.liveAlertSummary
import io.github.blackwellcode.streamvault.desktop.live.liveAlertText
import kotlinx.coroutines.flow.update
import java.awt.Toolkit
import javax.swing.SwingUtilities
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

private const val TAG = "StreamVaultApp"

/** Maximum time to wait on exit for progress reporting and slot release. */
private const val SHUTDOWN_WAIT_MS = 2_000L

/** While a live stream is open, the watched time is refreshed this often. */
private const val LIVE_WATCH_MS = 60_000L

/**
 * Remembers the size and position of the normal window. Fullscreen, mini-player, and minimized
 * windows are skipped; maximized state is read from AWT (the Compose state lags behind
 * the resize event) and keeps the last remembered normal size,
 * moved to the screen of the maximized window.
 */
private fun persistWindowPrefs(window: java.awt.Window, file: File, fullscreen: Boolean, miniPlayer: Boolean) {
    if (fullscreen || miniPlayer) return
    val extended = (window as? Frame)?.extendedState ?: Frame.NORMAL
    if (extended and Frame.ICONIFIED != 0) return
    val maximized = extended and Frame.MAXIMIZED_BOTH == Frame.MAXIMIZED_BOTH
    if (maximized) {
        val previous = WindowPrefs.load(file)
        previous.movedTo(window.graphicsConfiguration.bounds).copy(maximized = true).save(file)
        return
    }
    val bounds = window.bounds
    if (bounds.width < 900 || bounds.height < 600) return
    WindowPrefs(bounds.x, bounds.y, bounds.width, bounds.height, false).save(file)
}

/** Version from the jpackage bundle; missing when launched from Gradle. */
private val APP_VERSION: String = System.getProperty("jpackage.app-version") ?: "development build"

/** Everything that lives for the full runtime: network, proxy, storage, ViewModels. */
private class AppServices {
    /** Sending progress and releasing slots outlive closing a player. */
    val appJob = SupervisorJob()
    val appScope = CoroutineScope(appJob + Dispatchers.IO)

    private val serverStore = ServerStore()
    private val savedServer = serverStore.load() ?: ServerStore.UNSET

    val client = StreamVaultClient(
        baseUrl = savedServer,
        cookieJar = SessionCookieJar(
            server = savedServer,
            storage = DpapiCookieStorage(File(AppDirs.dataDir, "cookies.bin")),
        ),
    )
    val proxy = MediaProxy(client.media, client::baseUrl).start()
    val positions = PositionStore()
    val themeStore = ThemeStore()

    val playerPrefs = PlayerPrefs()
    val chatFilter = ChatFilterPrefs()

    /** New libVLC player; “Normalize volume” applies starting with the next created player. */
    private fun newPlayer() = VlcVideoPlayer(proxy, vlcAudioArgs(playerPrefs.normalizeVolume()))

    val appVm = AppViewModel(client, positions, serverStore)

    /** Admin calls: dedicated client (app-mode header, CSRF) on the same session. */
    private val adminClient = AdminClient(client::baseUrl, client.media)
    val adminVm = AdminViewModel(
        adminClient,
        onLoggedOut = appVm::sessionExpired,
        vodLoader = { archive, page -> client.channelVods(archive, page) },
        onVodsChanged = { searchVm.invalidate() },
    )
    val playerVm = PlayerViewModel(client, positions, playerPrefs, ::newPlayer, appScope)

    /** Search: index built from channels and VOD pages, see SearchViewModel. */
    val searchVm = SearchViewModel(
        loadChannels = client::channels,
        loadVods = { channel, page -> client.channelVods(channel, page) },
        onLoggedOut = appVm::sessionExpired,
    )
    val clipLibrary = ClipLibrary()

    val libraryFolder = LibraryFolder()

    /** Recordings in a local folder (read only). */
    val localCatalog = LocalCatalog(appScope, findRoot = libraryFolder::load)
    val liveVm = LiveViewModel(client, ::newPlayer, playerPrefs)

    private val twitchPrefs = Prefs.named("twitch_browser")

    /** On the main thread: the UI also changes the state and the running calls. */
    private val twitchScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    /** The watchlist comes without profile pictures; they are looked up once and remembered. */
    val avatars = AvatarLookup(
        client::twitchSearch, twitchScope, Prefs.named("twitch_avatars"),
        server = { client.baseUrl.toString() },
        onFound = { reloadPins() },
    )
    private val twitchApi = AvatarFillingApi(client, avatars)
    val twitchModel = TwitchBrowserModel(
        api = twitchApi,
        scope = twitchScope,
        language = twitchPrefs.getString("language", "").takeIf { code -> TWITCH_LANGUAGES.any { it.first == code } }.orEmpty(),
        onLanguage = { code -> twitchPrefs.edit().putString("language", code).apply() },
    )
    val favorites = TwitchFavorites(twitchModel, twitchApi, AdminTwitchRecorder(adminClient), twitchScope, twitchPrefs)
    val favoriteControls = FavoriteControls(twitchModel, favorites)

    /** What the account has watched live, for cards, channel page and players. */
    val liveWatch = LiveWatchModel(twitchScope, LiveWatchSource(client::baseUrl, client.media)::fetch)

    /** Shares the alert switches with the account; runs from main(), also while only the tray is there. */
    fun alertSync(alerts: LiveAlertPrefs) = AlertSync(
        alerts, favorites,
        own = { appVm.state.value.library.channels },
        account = object : AlertAccount {
            override suspend fun load(): TwitchResult<AccountAlerts> = client.twitchAlerts()
            override suspend fun save(login: String, on: Boolean): TwitchResult<Unit> = client.setTwitchAlert(login, on)
        },
        server = { client.baseUrl.toString() },
    )

    private fun reloadPins() {
        // While signed out the server would answer 401 and end the next session right away.
        val app = appVm.state.value
        if (app.loggedIn && app.library.twitchBrowser) twitchModel.reloadPins()
    }

    /** On sign-out or an expired session: nothing of the previous account may remain or keep running. */
    fun resetTwitch() {
        avatars.stop()
        twitchModel.reset()
        favorites.reset()
    }

    /** The server cuts clips; the finished MP4 is saved in AppDirs.DEFAULT_CLIP_DIR, one subfolder per channel. */
    val clips = ClipController(client, FileClipSaver(), appScope)

    /** Preview in the trim dialog: server path routed through the proxy so libVLC includes the sign-in credentials. */
    fun clipPreviewUrl(mediaPath: String): String? = try {
        proxy.proxyUrl(mediaPath)
    } catch (e: IllegalStateException) {
        Log.e(TAG, "Invalid clip preview URL", e)
        null
    }

    /** Call on the main thread: sends progress and releases the slot. */
    fun closePlayers() {
        playerVm.close()
        liveVm.close()
    }

    /** Waits briefly for the last network calls and cleans up; blocking, so do not call on the main thread. */
    fun shutdown() {
        runBlocking {
            withTimeoutOrNull(SHUTDOWN_WAIT_MS) { appJob.children.toList().joinAll() }
        }
        appJob.cancel()
        twitchScope.cancel()
        proxy.close()
        client.http.dispatcher.executorService.shutdown()
        client.http.connectionPool.evictAll()
    }
}

fun main(args: Array<String>) {
    Log.initialize()
    // Menus and dialogs as separate windows: otherwise the native video surface covers them.
    System.setProperty("compose.layers.type", "WINDOW")
    // Launched via streamvault://live/<login> (browser extension): open this channel live.
    val linkLogin = StreamVaultLink.liveLoginFromArgs(args)
    // If the app is already running (e.g. in the tray via autostart), it shows its window or opens
    // the live link, and this launch exits.
    val startMessage = linkLogin?.let(SingleInstance::openLiveMessage) ?: SingleInstance.showMessage()
    val instance = SingleInstance.acquire(AppDirs.dataDir, startMessage) ?: return
    val externalShow = MutableStateFlow(0)
    val liveLinkRequest = MutableStateFlow(linkLogin)
    instance.listen(
        onShow = { externalShow.update { it + 1 } },
        onOpenLive = { login ->
            liveLinkRequest.value = login
            externalShow.update { it + 1 }
        },
    )
    ProtocolRegistration().ensureRegistered()
    val vlcOk = VlcSupport.discover()
    if (vlcOk) VlcSupport.warmUp()
    val services = AppServices()
    Vault.theme = services.themeStore.load()
    val autostart = Autostart()
    // If the program has since been moved, the autostart entry still points to the old location.
    try {
        autostart.refresh()
    } catch (e: Win32Exception) {
        Log.e(TAG, "Could not update autostart entry", e)
    }
    // Autostart launches with --tray: tray icon only, no window.
    val startInTray = Autostart.TRAY_ARG in args
    val liveAlertPrefs = LiveAlertPrefs()
    val channelListPrefs = ChannelListPrefs(Prefs.named("channel_list"))
    // Click on a live alert: show the window and open this channel in the live player.
    val liveOpenRequest = MutableStateFlow<Channel?>(null)

    keepClicksInPopups()
    application {
        setSingletonImageLoaderFactory { context ->
            ImageLoader.Builder(context)
                .components { add(OkHttpNetworkFetcherFactory(callFactory = { services.client.http })) }
                .build()
        }
        val screenRects = remember { GraphicsEnvironment.getLocalGraphicsEnvironment().screenDevices.map { it.defaultConfiguration.bounds } }
        val prefsFile = remember { File(AppDirs.dataDir, "window.json") }
        val savedWindow = remember { WindowPrefs.load(prefsFile, screenRects) }
        // AWT coordinates on Windows are already DPI-scaled: 1 AWT unit = 1 dp in the window state.
        val windowState = rememberWindowState(
            placement = if (savedWindow.maximized) WindowPlacement.Maximized else WindowPlacement.Floating,
            size = DpSize(savedWindow.width.dp, savedWindow.height.dp),
            position = if (savedWindow == WindowPrefs.DEFAULT) {
                WindowPosition.Aligned(Alignment.Center)
            } else {
                WindowPosition.Absolute(savedWindow.x.dp, savedWindow.y.dp)
            },
        )
        var windowFocused by remember { mutableStateOf(!startInTray) }
        // Mini-player: small window at the bottom right, always on top; remembers the previous position.
        var miniPlayer by remember { mutableStateOf(false) }
        var beforeMini by remember { mutableStateOf<Triple<WindowPlacement, DpSize, WindowPosition>?>(null) }
        // Borderless fullscreen instead of WindowPlacement.Fullscreen: that minimizes when clicking another monitor.
        var fullscreenWindow by remember { mutableStateOf<BorderlessFullscreen?>(null) }
        var beforeFullscreen by remember { mutableStateOf<Triple<WindowPlacement, DpSize, WindowPosition>?>(null) }
        // Fullscreen straight from the mini-player: restore the position from before the mini-player on exit.
        var restoreAfterFullscreen by remember { mutableStateOf<Triple<WindowPlacement, DpSize, WindowPosition>?>(null) }
        fun applyPlacement(saved: Triple<WindowPlacement, DpSize, WindowPosition>) {
            windowState.placement = WindowPlacement.Floating
            windowState.size = saved.second
            windowState.position = saved.third
            windowState.placement = saved.first
        }
        fun leaveFullscreen() {
            val active = fullscreenWindow ?: return
            active.exit()
            fullscreenWindow = null
            val restore = restoreAfterFullscreen ?: return
            restoreAfterFullscreen = null
            // Only after the resize events from native restore, otherwise they overwrite the state.
            SwingUtilities.invokeLater { applyPlacement(restore) }
        }
        /** Only entering needs [window] (the window's screen); null when exiting. */
        fun toggleMini(window: java.awt.Window?) {
            if (miniPlayer) {
                miniPlayer = false
                val saved = beforeMini ?: return
                applyPlacement(saved)
                beforeMini = null
            } else {
                window ?: return
                val wasFullscreen = fullscreenWindow != null
                // Exit fullscreen back to the previous position, not back into fullscreen.
                beforeMini = beforeFullscreen.takeIf { wasFullscreen }
                    ?: Triple(windowState.placement, windowState.size, windowState.position)
                restoreAfterFullscreen = null
                leaveFullscreen()
                miniPlayer = true
                val shrink = {
                    // Before the size: otherwise the window stays at its normal minimum and hangs off the screen.
                    window.minimumSize = Dimension(1, 1)
                    val gc = window.graphicsConfiguration
                    val insets = Toolkit.getDefaultToolkit().getScreenInsets(gc)
                    val area = ScreenArea(
                        gc.bounds.x + insets.left,
                        gc.bounds.y + insets.top,
                        gc.bounds.width - insets.left - insets.right,
                        gc.bounds.height - insets.top - insets.bottom,
                    )
                    val (x, y) = miniWindowOrigin(area)
                    windowState.placement = WindowPlacement.Floating
                    windowState.size = DpSize(MINI_WIDTH.dp, MINI_HEIGHT.dp)
                    windowState.position = WindowPosition(x.dp, y.dp)
                }
                // After exiting fullscreen, wait for the resize events from native restore first.
                if (wasFullscreen) SwingUtilities.invokeLater { shrink() } else shrink()
            }
        }
        var windowVisible by remember { mutableStateOf(!startInTray) }
        // Counter instead of boolean: every “Open” brings the window to the front again.
        var showRequests by remember { mutableIntStateOf(0) }
        var autostartOn by remember { mutableStateOf(autostart.isEnabled()) }
        val logo = rememberLogoPainter(Vault.theme)
        val setAutostart: (Boolean) -> Unit = { wanted ->
            try {
                autostart.setEnabled(wanted)
            } catch (e: Win32Exception) {
                Log.e(TAG, "Could not toggle autostart", e)
            }
            autostartOn = autostart.isEnabled()
        }
        val autostartControl = if (autostart.isAvailable()) AutostartControl(autostartOn, setAutostart) else null
        val showWindow: () -> Unit = {
            windowVisible = true
            windowState.isMinimized = false
            showRequests++
        }
        val shutdownScope = rememberCoroutineScope()
        // Exit runs only once: a second click on “Quit” does nothing.
        val quitting = remember { AtomicBoolean(false) }
        val quit: () -> Unit = {
            if (quitting.compareAndSet(false, true)) {
                shutdownScope.launch {
                    try {
                        services.closePlayers()
                        withContext(Dispatchers.IO) { services.shutdown() }
                    } catch (e: RuntimeException) {
                        Log.e(TAG, "Error while exiting the application", e)
                    } finally {
                        instance.close()
                        exitApplication()
                    }
                }
            }
        }
        LaunchedEffect(Unit) { externalShow.collect { if (it > 0) showWindow() } }
        val trayState = rememberTrayState()
        val liveAlertSettings by liveAlertPrefs.state.collectAsState()
        val pendingAlert = remember { PendingLiveAlert() }
        /** Shows newly live channels as a Windows alert; skips the channel currently playing. */
        fun notifyLive(channels: List<Channel>) {
            val watching = services.liveVm.state.value.key
            val alerts = channels.filterNot { it.liveKey.equals(watching, ignoreCase = true) }
            val text = when (alerts.size) {
                0 -> return
                1 -> liveAlertText(alerts.single()).also { pendingAlert.shown(alerts.single()) }
                // Windows does not distinguish clicks across multiple alerts: send one combined alert.
                else -> liveAlertSummary(alerts).also { pendingAlert.clear() }
            }
            trayState.sendNotification(Notification(text.title, text.message, Notification.Type.Info))
        }
        LaunchedEffect(Unit) {
            val tracker = LiveAlertTracker()
            services.appVm.state.map { it.library.channels }.distinctUntilChanged().collect { channels ->
                val settings = liveAlertPrefs.state.value
                notifyLive(tracker.update(channels).filter(settings::wants))
            }
        }
        // The same for Twitch favorites with a notification, also while the app only sits in the tray.
        LaunchedEffect(Unit) {
            services.appVm.state.map { it.loggedIn && it.library.twitchBrowser }.distinctUntilChanged().collectLatest { allowed ->
                if (!allowed) return@collectLatest
                services.favorites.watch { favorites ->
                    val own = services.appVm.state.value.library.channels.orEmpty()
                    notifyLive(favoriteAlerts(favorites, own, liveAlertPrefs.state.value))
                }
            }
        }
        // Alert switches of this PC and the account; only once it is settled whether someone is signed in.
        val alertSync = remember { services.alertSync(liveAlertPrefs) }
        LaunchedEffect(Unit) {
            services.appVm.state.filterNot { it.starting }.map { it.loggedIn }.distinctUntilChanged().collectLatest { loggedIn ->
                if (!loggedIn) return@collectLatest alertSync.signedOut()
                alertSync.signedIn()
                // Without the own channels it would be unclear which switch a login belongs to.
                services.appVm.state.map { it.library.twitchBrowser && it.library.channels != null }.distinctUntilChanged()
                    .collectLatest { ready -> if (ready) alertSync.run() }
            }
        }
        Tray(
            icon = logo,
            state = trayState,
            tooltip = "StreamVault",
            onAction = {
                val alerted = pendingAlert.take()
                showWindow()
                if (alerted != null && services.appVm.state.value.loggedIn) liveOpenRequest.value = alerted
            },
            menu = {
                Item("Open", onClick = { pendingAlert.clear(); showWindow() })
                CheckboxItem("Live alerts", checked = liveAlertSettings.enabled, onCheckedChange = { on ->
                    liveAlertPrefs.enabled = on
                })
                if (autostart.isAvailable()) {
                    CheckboxItem("Start with Windows", checked = autostartOn, onCheckedChange = setAutostart)
                }
                Separator()
                Item("Stop", onClick = quit)
            },
        )
        Window(
            // Closing minimizes the app to the tray; playback stops, exiting is done via the tray menu.
            onCloseRequest = {
                // When restored from the tray, the window should return to normal; the library view has no fullscreen exit.
                leaveFullscreen()
                if (miniPlayer) toggleMini(null)
                services.playerVm.close()
                services.liveVm.close()
                windowVisible = false
            },
            visible = windowVisible,
            state = windowState,
            title = "StreamVault",
            icon = logo,
            alwaysOnTop = miniPlayer,
        ) {
            LaunchedEffect(window, miniPlayer) {
                window.minimumSize = if (miniPlayer) Dimension(1, 1) else Dimension(900, 600)
            }
            DisposableEffect(window) {
                // fullscreenWindow/miniPlayer are Compose states: reading them here always gets the current value.
                val save = { persistWindowPrefs(window, prefsFile, fullscreenWindow != null, miniPlayer) }
                // Dragging emits dozens of events per second: only save 500 ms after the last one.
                val saveLater = javax.swing.Timer(500) { save() }.apply { isRepeats = false }
                val windowListener = object : WindowAdapter() {
                    override fun windowGainedFocus(e: WindowEvent) { windowFocused = true }
                    override fun windowLostFocus(e: WindowEvent) { windowFocused = false }
                    override fun windowClosing(e: WindowEvent) { saveLater.stop(); save() }
                }
                val componentListener = object : ComponentAdapter() {
                    override fun componentMoved(e: ComponentEvent) = saveLater.restart()
                    override fun componentResized(e: ComponentEvent) = saveLater.restart()
                }
                window.addWindowFocusListener(windowListener)
                window.addWindowListener(windowListener)
                window.addComponentListener(componentListener)
                onDispose {
                    saveLater.stop()
                    window.removeWindowFocusListener(windowListener)
                    window.removeWindowListener(windowListener)
                    window.removeComponentListener(componentListener)
                }
            }
            // Without a title bar, the UI handles buttons and dragging; null = Windows title bar is still present.
            var frameless by remember { mutableStateOf<FramelessWindow?>(null) }
            // windowVisible: when starting in the tray, the Windows window is not created until opened.
            LaunchedEffect(window, windowVisible) { frameless = FramelessWindow.install(window) ?: frameless }
            val windowActions = remember(frameless) {
                frameless?.run { WindowActions(::minimize, ::toggleMaximize, ::close, ::startMove, ::startResizeTop) }
            }
            LaunchedEffect(window, Vault.theme, windowVisible) {
                styleTitleBar(window, Vault.Surface)
                // Rounding at 125% scaling leaves a 1 px gap above the video where Swing light gray showed through.
                java.awt.Color(Vault.Surface.toArgb()).let { window.background = it; window.contentPane.background = it }
            }
            LaunchedEffect(showRequests) { if (showRequests > 0) window.toFront() }
            val fullscreen = fullscreenWindow != null
            val toggleFullscreen = {
                if (fullscreenWindow != null) {
                    leaveFullscreen()
                } else if (miniPlayer) {
                    // Straight from the mini-player: switching back via windowState would take effect later
                    // and shrink the borderless fullscreen again. The old position is restored on exit.
                    val saved = beforeMini
                    miniPlayer = false
                    beforeMini = null
                    beforeFullscreen = saved
                    fullscreenWindow = BorderlessFullscreen.enter(window)
                    restoreAfterFullscreen = saved.takeIf { fullscreenWindow != null }
                    if (fullscreenWindow == null && saved != null) applyPlacement(saved)
                } else {
                    beforeFullscreen = Triple(windowState.placement, windowState.size, windowState.position)
                    fullscreenWindow = BorderlessFullscreen.enter(window)
                }
            }
            StreamVaultTheme {
                val showControls = windowActions != null && !fullscreen && !miniPlayer
                CompositionLocalProvider(
                    LocalAppWindow provides window,
                    LocalWindowActions provides windowActions,
                    LocalWindowControlsInset provides if (showControls) WindowControlsWidth else 0.dp,
                ) {
                    Surface(modifier = Modifier.fillMaxSize(), color = Vault.Background) {
                        val dragArea = if (windowActions == null || fullscreen) Modifier else Modifier.windowDragArea(
                            height = if (miniPlayer) Dp.Infinity else WindowDragHeight,
                            onMove = windowActions.startMove,
                            onDoubleClick = windowActions.toggleMaximize.takeUnless { miniPlayer },
                        )
                        Box(Modifier.fillMaxSize().then(dragArea)) {
                            if (vlcOk) {
                                val chatFilter by services.chatFilter.state.collectAsState()
                                val hideChatUser: (String, Boolean) -> Unit = remember(services) { services.chatFilter::setUserHidden }
                                CompositionLocalProvider(
                                    LocalChatFilter provides chatFilter,
                                    LocalHideChatUser provides hideChatUser,
                                    LocalWindowFocused provides windowFocused,
                                ) {
                                    AppRoot(
                                        services, fullscreen, toggleFullscreen, autostartControl, liveOpenRequest, liveLinkRequest,
                                        liveAlertPrefs,
                                        channelListPrefs,
                                        miniPlayer = miniPlayer,
                                        onToggleMini = { toggleMini(window) },
                                    )
                                }
                            } else {
                                VlcMissing()
                            }
                            if (windowActions != null && !fullscreen) {
                                val maximized = windowState.placement == WindowPlacement.Maximized
                                if (!maximized) WindowResizeEdge(windowActions)
                                if (showControls) WindowControls(windowActions, maximized, Modifier.align(Alignment.TopEnd))
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun AppRoot(
    services: AppServices,
    fullscreen: Boolean,
    onToggleFullscreen: () -> Unit,
    autostart: AutostartControl?,
    liveOpenRequest: MutableStateFlow<Channel?>,
    liveLinkRequest: MutableStateFlow<String?>,
    liveAlertPrefs: LiveAlertPrefs,
    channelListPrefs: ChannelListPrefs,
    miniPlayer: Boolean,
    onToggleMini: () -> Unit,
) {
    val vm = services.appVm
    val playerVm = services.playerVm
    val liveVm = services.liveVm
    val positions = services.positions
    val state by vm.state.collectAsState()
    val playerState by playerVm.state.collectAsState()
    val liveState by liveVm.state.collectAsState()
    val clipState by services.clips.state.collectAsState()
    val clipBusy = clipState is ClipUiState.Working

    // Channel of the currently running live stream; “Try again” opens it again.
    var liveChannel by remember { mutableStateOf<Channel?>(null) }

    // Reload the position after closing a VOD so progress bars stay accurate.
    var progressVersion by remember { mutableIntStateOf(0) }
    var lastVod by remember { mutableStateOf<Vod?>(null) }
    // List from which the running VOD was opened (Latest or channel VODs).
    var openList by remember { mutableStateOf<List<Vod>>(emptyList()) }
    LaunchedEffect(playerState.vod) {
        if (lastVod != null && playerState.vod == null) progressVersion++
        lastVod = playerState.vod
    }
    val progressOf: (Vod) -> Float? = remember(positions, progressVersion, state.library.progressVersion) {
        { vod ->
            val durationMs = vod.durationSec * 1000f
            val positionMs = positions.get(vod.channel, vod.name)
            if (positionMs > 0L && durationMs > 0f) (positionMs / durationMs).coerceIn(0f, 1f) else null
        }
    }

    val localProgressOf: (LocalEntry) -> Float? = remember(progressOf) { { entry -> progressOf(entry.vod) } }

    // Only one player at a time: live closes the VOD, a VOD closes live.
    fun openLiveChannel(channel: Channel) {
        playerVm.close()
        liveChannel = channel
        liveVm.open(channel)
    }

    fun closeLive() {
        liveVm.close()
        liveChannel = null
    }

    fun leaveFullscreen() {
        if (fullscreen) onToggleFullscreen()
    }

    // Without an active player there is nothing for the mini-player: return to normal window size.
    val anyPlayer = playerState.vod != null || liveState.phase != LivePhase.Idle
    LaunchedEffect(anyPlayer, miniPlayer) { if (!anyPlayer && miniPlayer) onToggleMini() }

    if (state.starting) return
    // Even when the session expires: do not leave admin data from the previous account in memory.
    LaunchedEffect(state.loggedIn) {
        if (!state.loggedIn) {
            services.adminVm.clear()
            services.searchVm.clear()
            // The server can only be changed while signed out, so this also covers a server switch.
            services.clips.reset()
            services.resetTwitch()
            services.liveWatch.clear()
            // The sign-in screen covers the player: otherwise audio would keep playing and the slot would stay occupied.
            leaveFullscreen()
            playerVm.close()
            closeLive()
        } else {
            // The Twitch page notices an expired session on its own calls.
            services.twitchModel.state.first { it.loggedOut }
            vm.sessionExpired()
        }
    }
    if (!state.loggedIn) {
        LoginScreen(state = state.login, initialServer = vm.serverAddress, onLogin = vm::login)
        return
    }
    // The server counts live time while a stream is open here: refresh then and after every change of player.
    val liveWatch by services.liveWatch.history.collectAsState()
    val liveOpen = liveState.phase != LivePhase.Idle
    LaunchedEffect(state.library.progressVersion, anyPlayer, liveOpen, liveState.key) {
        services.liveWatch.reload()
        while (liveOpen) {
            delay(LIVE_WATCH_MS)
            services.liveWatch.reload()
        }
    }
    // Click on a live alert: open the channel with the current state from the list.
    val openRequest by liveOpenRequest.collectAsState()
    LaunchedEffect(openRequest) {
        val requested = openRequest ?: return@LaunchedEffect
        liveOpenRequest.value = null
        val channel = state.library.channels?.firstOrNull { it.name == requested.name } ?: requested
        // If this channel is already playing, bringing the window to the front is enough; restarting would interrupt the stream.
        if (!liveVm.state.value.isShowing(channel.liveKey)) openLiveChannel(channel)
    }
    // Live link from the browser: verify with the server first, then open or report clearly.
    val linkLogin by liveLinkRequest.collectAsState()
    val linkOpener = remember { LiveLinkOpener(services.client::liveReady) }
    var linkMessage by remember { mutableStateOf<Pair<String, String>?>(null) }
    LaunchedEffect(linkLogin) {
        val login = linkLogin ?: return@LaunchedEffect
        val outcome = linkOpener.resolve(login, state.library.channels)
        // Expired session: keep the request pending and retry it after signing in.
        if (outcome == LiveLinkOutcome.LoggedOut) {
            vm.sessionExpired()
            return@LaunchedEffect
        }
        liveLinkRequest.compareAndSet(login, null)
        if (outcome is LiveLinkOutcome.Open) {
            // If this channel is already playing, bringing the window to the front is enough; restarting would interrupt the stream.
            if (!liveVm.state.value.isShowing(outcome.channel.liveKey)) openLiveChannel(outcome.channel)
        } else {
            linkMessage = liveLinkMessage(outcome)
        }
    }
    var localOpenList by remember { mutableStateOf<List<LocalEntry>>(emptyList()) }
    fun playLocal(entry: LocalEntry) {
        closeLive()
        openList = emptyList()
        val vod = entry.vod
        playerVm.openLocal(vod) { entry.local.chatFile?.let(LocalChat::load).orEmpty() }
    }
    val playingLocal = playerState.vod?.mediaUrl?.startsWith("file:") == true
    val localIndex = if (playingLocal) localOpenList.indexOfFirst { it.vod.name == playerState.vod?.name } else -1
    val localPrev = localOpenList.getOrNull(localIndex - 1).takeIf { localIndex >= 0 }
    val localNext = localOpenList.getOrNull(localIndex + 1).takeIf { localIndex >= 0 }
    val neighbors = playerState.vod?.let { vodNeighborsOf(openList, it) }
    val nextPart = playerState.vod?.let { nextPartOf(openList, it) }
    LaunchedEffect(nextPart) { playerVm.setNextPart(nextPart) }
    var confirmLogout by remember { mutableStateOf(false) }
    val logout = {
        playerVm.close()
        closeLive()
        services.adminVm.clear()
        services.searchVm.clear()
        services.resetTwitch()
        services.liveWatch.clear()
        vm.logout()
    }
    val playVod: (Vod, List<Vod>) -> Unit = { vod, list ->
        closeLive()
        openList = list
        playerVm.open(vod)
    }
    val openLocal: (LocalEntry) -> Unit = { entry ->
        val ready = services.localCatalog.state.value as? LocalCatalogState.Ready
        // Next/previous works like server VODs: within the channel, latest first.
        localOpenList = ready?.entries?.filter { it.local.channel == entry.local.channel }.orEmpty()
        playLocal(entry)
    }
    var requestedTab by remember { mutableStateOf<LibraryTab?>(null) }
    var requestedAdminSection by remember { mutableStateOf<AdminSection?>(null) }
    var currentTab by remember { mutableStateOf(LibraryTab.Home) }
    var focusVodSearch by remember { mutableStateOf(false) }
    fun refreshVods() {
        services.searchVm.rebuild()
        services.localCatalog.reload()
    }
    val twitchAllowed = state.library.twitchBrowser
    val twitchShown = currentTab == LibraryTab.Twitch && twitchAllowed && state.library.selectedChannel == null
    /** Whether a category or the search is open in the Twitch browser. */
    fun canTwitchBack(): Boolean = twitchShown && services.twitchModel.state.value.let { it.category != null || it.searchOpen }
    val heldKeys = remember { HeldKeys() }
    Box(
        // Mouse back button behaves like Alt+Left.
        Modifier.fillMaxSize().onPointerEvent(PointerEventType.Press) { event ->
            if (event.button == PointerButton.Back && !anyPlayer) {
                if (canTwitchBack()) services.twitchModel.back()
                else if (state.library.selectedChannel != null) vm.closeChannel()
            }
        }.onPreviewKeyEvent { event ->
            // Also tracks while the player is open: holding Esc should not close the channel right after the player.
            val held = heldKeys.isRepeat(event)
            if (event.type != KeyEventType.KeyDown || playerState.vod != null || liveState.phase != LivePhase.Idle) {
                return@onPreviewKeyEvent false
            }
            when (shortcutFor(event.key, event.isCtrlPressed, event.isAltPressed)) {
                Shortcut.Reload -> {
                    when {
                        twitchShown -> services.twitchModel.refresh()
                        state.library.selectedChannel != null -> vm.reloadChannel()
                        currentTab == LibraryTab.Vods -> refreshVods()
                        else -> vm.refresh()
                    }
                    true
                }
                Shortcut.Back -> if (canTwitchBack()) {
                    if (!held) services.twitchModel.back()
                    true
                } else if (state.library.selectedChannel != null) {
                    if (!held) vm.closeChannel()
                    true
                } else false
                Shortcut.Search -> {
                    if (twitchShown) {
                        // Leave a category first, otherwise it would stay in front of the search.
                        if (services.twitchModel.state.value.category != null) services.twitchModel.back()
                        services.twitchModel.openSearch()
                    } else {
                        requestedTab = LibraryTab.Vods
                        focusVodSearch = true
                    }
                    true
                }
                null -> false
            }
        },
    ) {
        // The library stays mounted under the player: pause its continuous animations while covered.
        CompositionLocalProvider(
            LocalWindowFocused provides (LocalWindowFocused.current && !anyPlayer),
            LocalLiveWatch provides liveWatch,
        ) { LibraryScreen(
            library = state.library,
            onLogout = { confirmLogout = true },
            onRefresh = vm::refresh,
            onLoadMoreRecent = vm::loadMoreRecent,
            onOpenChannel = vm::openChannel,
            onCloseChannel = vm::closeChannel,
            onLoadMoreChannelVods = vm::loadMoreChannelVods,
            onReloadChannel = vm::reloadChannel,
            onOpenLive = { channel -> openLiveChannel(channel) },
            onPlayVod = { vod ->
                closeLive()
                openList = if (state.library.selectedChannel != null) {
                    state.library.channelVods.vods
                } else {
                    state.library.recent.vods
                }
                playerVm.open(vod)
            },
            onThemeChange = { theme ->
                Vault.theme = theme
                services.themeStore.save(theme)
            },
            progressOf = progressOf,
            adminContent = if (state.library.isAdmin) {
                {
                    AdminScreen(
                        services.adminVm,
                        channels = AdminChannelList(
                            library = { state.library.channels },
                            favorites = if (twitchAllowed) services.favoriteControls else null,
                            liveAlerts = liveAlertPrefs,
                            listPrefs = channelListPrefs,
                        ),
                        requestedSection = requestedAdminSection,
                        onSectionRequestHandled = { requestedAdminSection = null },
                    )
                }
            } else {
                null
            },
            favorites = if (twitchAllowed) services.favoriteControls else null,
            onRefreshFavorites = { if (twitchAllowed) services.twitchModel.reloadPins() },
            twitchContent = if (twitchAllowed) {
                {
                    TwitchBrowseScreen(services.twitchModel, services.favorites, onOpen = { channel ->
                        // Prefer the channel from the own list: it has clips and the archive.
                        val own = state.library.channels?.firstOrNull { it.liveKey.equals(channel.login, ignoreCase = true) }
                        openLiveChannel(
                            twitchPlayerChannel(channel.login, channel.displayName, channel.title, channel.gameName, channel.viewers, own),
                        )
                    })
                }
            } else {
                null
            },
            onTabChange = { currentTab = it },
            vodsContent = {
                val search by services.searchVm.state.collectAsState()
                val disk by services.localCatalog.state.collectAsState()
                val diskRefreshing by services.localCatalog.refreshing.collectAsState()
                LaunchedEffect(Unit) {
                    services.searchVm.ensureIndex()
                    services.localCatalog.ensureLoaded()
                }
                AllVodsScreen(
                    // The latest ones of the home screen are there right away while the rest is still being read.
                    server = remember(search.vods, state.library.recent.vods) { search.vods + state.library.recent.vods },
                    channels = state.library.channels.orEmpty(),
                    disk = disk,
                    diskRefreshing = diskRefreshing,
                    indexing = search.indexing,
                    indexedVods = search.indexedVods,
                    partial = search.partial,
                    error = search.error,
                    query = search.query,
                    onQuery = services.searchVm::setQuery,
                    channelHits = search.results.channels,
                    onOpenChannel = vm::openChannel,
                    progressOf = progressOf,
                    localProgressOf = localProgressOf,
                    onPlay = playVod,
                    onOpenLocal = openLocal,
                    onChooseFolder = {
                        pickFolder("Choose the folder with your recordings", services.libraryFolder.load())?.let {
                            services.libraryFolder.save(it)
                            services.localCatalog.reload()
                        }
                    },
                    onRefresh = ::refreshVods,
                    focusSearch = focusVodSearch,
                    onSearchFocused = { focusVodSearch = false },
                )
            },
            clipsContent = { ClipsScreen(services.clipLibrary) },
            settingsContent = { openTheme ->
                SettingsScreen(
                    playerVm = playerVm,
                    theme = Vault.theme,
                    onPickTheme = openTheme,
                    autostart = autostart,
                    liveAlerts = liveAlertPrefs,
                    chatFilter = services.chatFilter,
                    channels = state.library.channels.orEmpty(),
                    appVersion = APP_VERSION,
                    onLogout = { confirmLogout = true },
                    favorites = if (twitchAllowed) services.favoriteControls else null,
                    admin = state.library.isAdmin,
                    channelList = channelListPrefs,
                    // Admins set channels up in the admin area, where the server tools are as well.
                    onOpenChannels = if (state.library.isAdmin) {
                        {
                            requestedAdminSection = AdminSection.Channels
                            requestedTab = LibraryTab.Admin
                        }
                    } else {
                        null
                    },
                )
            },
            requestedTab = requestedTab,
            onTabRequestHandled = { requestedTab = null },
        ) }
        if (playerState.vod != null) CompositionLocalProvider(LocalLiveWatch provides liveWatch) {
            PlayerScreen(
                vm = playerVm,
                fullscreen = fullscreen,
                onToggleFullscreen = onToggleFullscreen,
                mini = miniPlayer,
                onToggleMini = onToggleMini,
                onClose = {
                    leaveFullscreen()
                    playerVm.close()
                },
                onLoggedOut = {
                    leaveFullscreen()
                    playerVm.close()
                    closeLive()
                    vm.sessionExpired()
                },
                onPrev = if (playingLocal) {
                    localPrev?.let { prev -> { playLocal(prev) } }
                } else {
                    neighbors?.previous?.let { prev -> { playerVm.open(prev) } }
                },
                onNext = if (playingLocal) {
                    localNext?.let { next -> { playLocal(next) } }
                } else {
                    neighbors?.next?.let { next -> { playerVm.open(next) } }
                },
                // The server cuts clips; it does not know about local files.
                // Before playback starts, the position still belongs to the previous video.
                onClip = if (playingLocal || playerState.phase != PlayerPhase.Ready) {
                    null
                } else {
                    {
                        playerState.vod?.let { vod ->
                            val positionMs = playerVm.player.value?.state?.value?.positionMs ?: 0L
                            services.clips.clipVod(vod.channel, vod.name, positionMs / 1000.0)
                        }
                    }
                },
                clipBusy = clipBusy,
                // Avatar and live ring in the header; local folders are named like the channel, without “_”.
                channel = playerState.vod?.channel?.trim('_')?.let { name ->
                    state.library.channels.orEmpty().firstOrNull { it.name.trim('_').equals(name, ignoreCase = true) }
                },
            )
        }
        if (liveOpen) CompositionLocalProvider(LocalLiveWatch provides liveWatch) {
            LivePlayerScreen(
                vm = liveVm,
                channel = liveChannel,
                fullscreen = fullscreen,
                onToggleFullscreen = onToggleFullscreen,
                mini = miniPlayer,
                onToggleMini = onToggleMini,
                onClose = {
                    leaveFullscreen()
                    closeLive()
                },
                onLoggedOut = {
                    leaveFullscreen()
                    closeLive()
                    vm.sessionExpired()
                },
                // The server only cuts clips from its own channels.
                onClip = if (liveChannel?.foreign == true) null else ({ liveState.key?.let(services.clips::clipLive) }),
                clipBusy = clipBusy,
                favorite = remember(liveChannel, twitchAllowed) {
                    liveChannel?.takeIf { twitchAllowed }?.let(::streamChannel)
                        ?.let { StreamFavorite(it, services.twitchModel, services.favorites) }
                },
            )
        }
        // Sits above the control bar (Compose), never over the native video surface.
        ClipFeedback(
            controller = services.clips,
            mediaUrl = services::clipPreviewUrl,
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 64.dp),
        )
        if (confirmLogout) {
            AppAlertDialog(
                onDismissRequest = { confirmLogout = false },
                title = { Text("Sign out?") },
                text = { Text("The saved sign-in on this PC will be deleted.") },
                confirmButton = {
                    Button(
                        onClick = {
                            confirmLogout = false
                            logout()
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = Vault.Live),
                    ) { Text("Sign out") }
                },
                dismissButton = { TextButton(onClick = { confirmLogout = false }) { Text("Cancel") } },
            )
        }
        linkMessage?.let { (title, text) -> LiveLinkMessageDialog(title, text) { linkMessage = null } }
    }
}

@Composable
private fun VlcMissing() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("VLC library not found.", color = Vault.Text)
            Text(
                "The app normally bundles libVLC. Reinstall it or install VLC 3 (64-bit).",
                color = Vault.TextMuted,
            )
        }
    }
}
