package io.github.blackwellcode.streamvault

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.delay
import io.github.blackwellcode.streamvault.admin.AdminClient
import io.github.blackwellcode.streamvault.admin.AdminViewModel
import io.github.blackwellcode.streamvault.data.Channel
import io.github.blackwellcode.streamvault.data.Vod
import io.github.blackwellcode.streamvault.data.twitchPlayerChannel
import io.github.blackwellcode.streamvault.live.LiveAlertNotifier
import io.github.blackwellcode.streamvault.live.LiveCheckService
import io.github.blackwellcode.streamvault.live.LiveTap
import io.github.blackwellcode.streamvault.live.LiveTapAction
import io.github.blackwellcode.streamvault.live.liveTapAction
import io.github.blackwellcode.streamvault.player.LivePhase
import io.github.blackwellcode.streamvault.player.LiveViewModel
import io.github.blackwellcode.streamvault.player.PlayerViewModel
import io.github.blackwellcode.streamvault.player.PositionStore
import io.github.blackwellcode.streamvault.player.ResumeMeta
import io.github.blackwellcode.streamvault.player.resumeVods
import io.github.blackwellcode.streamvault.search.SearchViewModel
import io.github.blackwellcode.streamvault.ui.ChannelControls
import io.github.blackwellcode.streamvault.ui.LibraryScreen
import io.github.blackwellcode.streamvault.ui.LivePlayerScreen
import io.github.blackwellcode.streamvault.ui.LocalAmbientMotion
import io.github.blackwellcode.streamvault.ui.LocalFavorites
import io.github.blackwellcode.streamvault.ui.LocalLiveWatch
import io.github.blackwellcode.streamvault.ui.LoginScreen
import io.github.blackwellcode.streamvault.ui.StreamVaultTheme
import io.github.blackwellcode.streamvault.ui.Vault
import io.github.blackwellcode.streamvault.ui.PlaybackSettings
import io.github.blackwellcode.streamvault.ui.PlayerScreen
import io.github.blackwellcode.streamvault.ui.favoriteScope
import io.github.blackwellcode.streamvault.ui.nextPartOf
import io.github.blackwellcode.streamvault.ui.vodNeighborsOf

class MainActivity : ComponentActivity() {
    /** Notifications for finished clips (Android 13+); the response is only logged. */
    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            // Remember as asked only after a response: if the app is ended with the dialog open, it asks again.
            getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(KEY_NOTIFICATIONS_ASKED, true).apply()
            android.util.Log.i("MainActivity", "Notifications allowed: $granted")
        }

    /** Channel from a tapped live alert; stays pending until the channel list is there. */
    private var liveTap by mutableStateOf<LiveTap?>(null)

    private fun tapFrom(intent: Intent?): LiveTap? =
        LiveAlertNotifier.loginFrom(intent)?.let { LiveTap(it, SystemClock.elapsedRealtime()) }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        tapFrom(intent)?.let { liveTap = it }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) liveTap = tapFrom(intent)
        // Don't ask again after rotating or switching the foldable form factor; the dialog survives recreation on its own.
        if (savedInstanceState == null) askNotificationPermissionOnce()
        // Set the saved theme before the first frame so nothing flashes in the default color.
        Vault.theme = ThemeStore(this).load()
        // Always dark UI: light symbols in the status and navigation bars, even with a light system.
        enableEdgeToEdge(SystemBarStyle.dark(android.graphics.Color.TRANSPARENT), SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        setContent {
            StreamVaultTheme {
                Surface(modifier = Modifier.fillMaxSize(), color = Vault.Background) {
                    val vm: AppViewModel = viewModel()
                    AppRoot(vm, liveTap = liveTap, onLiveTapDone = { liveTap = null })
                }
            }
        }
    }

    /** Asks once for the notification permission; a no remains respected. */
    private fun askNotificationPermissionOnce() {
        if (!ClipNotifier.needsPermission(this)) return
        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        if (prefs.getBoolean(KEY_NOTIFICATIONS_ASKED, false)) return
        // POST_NOTIFICATIONS only exists from Android 13 on; below that the call would be ineffective.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    private companion object {
        const val PREFS = "app_flags"
        const val KEY_NOTIFICATIONS_ASKED = "notifications_asked"
    }
}

@Composable
private fun AppRoot(vm: AppViewModel, liveTap: LiveTap?, onLiveTapDone: () -> Unit) {
    val state by vm.state.collectAsState()
    val playerVm: PlayerViewModel = viewModel()
    val liveVm: LiveViewModel = viewModel()
    val clips: ClipsViewModel = viewModel()
    val twitch = viewModel<TwitchBrowserViewModel>().model
    val twitchState by twitch.state.collectAsState()
    val client = (LocalContext.current.applicationContext as StreamVaultApp).client
    val search = viewModel { SearchViewModel(client::channels, { channel, page -> client.channelVods(channel, page) }, vm::sessionExpired) }
    val admin = viewModel {
        AdminViewModel(
            AdminClient(client::baseUrl, client.media),
            onLoggedOut = vm::sessionExpired,
            vodLoader = { channel, page -> client.channelVods(channel, page) },
            onVodsChanged = { gone ->
                if (gone != null) search.forget(gone.channel, gone.name) else search.invalidate()
                vm.refresh()
            },
            onArchivesChanged = vm::refresh,
        )
    }
    val playerState by playerVm.state.collectAsState()
    val liveState by liveVm.state.collectAsState()
    val context = LocalContext.current
    val positions = remember(context) { PositionStore(context) }
    val resumeMeta = remember(context) { ResumeMeta(context) }
    val themeStore = remember(context) { ThemeStore(context) }

    // Channel of the currently running live stream; “Try again” opens it again.
    var liveChannel by remember { mutableStateOf<Channel?>(null) }

    // After closing a VOD, re-read the saved position so that the
    // progress bars in the library show the current position.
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
            if (positionMs > 0L && durationMs > 0f) {
                (positionMs / durationMs).coerceIn(0f, 1f)
            } else {
                null
            }
        }
    }
    val watchedOf: (Vod) -> Boolean = remember(positions, progressVersion, state.library.progressVersion) {
        { vod -> positions.isDone(vod.channel, vod.name) }
    }

    // progressOf changes with each new playback position and thereby also retriggers this list.
    val continueVods = remember(state.library.recent.vods, progressOf) {
        resumeVods(state.library.recent.vods, resumeMeta.all(), progressOf, savedAt = { positions.savedAt(it.channel, it.name) })
    }

    // Only one player at a time: live closes the VOD, a VOD closes live.
    fun openLiveChannel(channel: Channel) {
        onLiveTapDone()
        playerVm.close()
        liveChannel = channel
        liveVm.open(channel)
    }

    fun closeLive() {
        liveVm.close()
        liveChannel = null
    }

    val alerts = (context.applicationContext as StreamVaultApp).liveAlerts
    val alertSettings by alerts.settings.collectAsState()

    // Briefly at startup: only the background, until the stored session has been read.
    if (state.starting) return
    LaunchedEffect(state.loggedIn, alertSettings.enabled) {
        LiveCheckService.setActive(context, state.loggedIn && alertSettings.enabled)
    }
    if (!state.loggedIn) {
        // Session lost: An open player would immediately report “expired” again after signing in.
        LaunchedEffect(Unit) {
            playerVm.close()
            closeLive()
            twitch.reset()
            vm.channelManager.reset()
            alerts.signedOut()
            clips.reset()
            (context.applicationContext as StreamVaultApp).resetClips()
            search.clear()
            admin.clear()
        }
        LoginScreen(state = state.login, initialServer = vm.serverAddress, onLogin = vm::login)
        return
    }
    // Check every minute while the app is visible, otherwise the background job takes over.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle, alertSettings.enabled) {
        if (!alertSettings.enabled) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                alerts.check()
                delay(60_000)
            }
        }
    }
    LaunchedEffect(liveTap, state.library.channels, state.library.channelsError) {
        val tap = liveTap ?: return@LaunchedEffect
        val action = liveTapAction(
            tap, state.library.channels, loadFailed = state.library.channelsError != null, alertSettings.wanted,
            playingKey = liveVm.playingKey, now = SystemClock.elapsedRealtime(),
        )
        if (action == LiveTapAction.Wait) return@LaunchedEffect
        onLiveTapDone()
        if (action !is LiveTapAction.Open) return@LaunchedEffect
        val pin = twitchState.pins.items.firstOrNull { it.login == tap.login }
        openLiveChannel(
            twitchPlayerChannel(tap.login, pin?.displayName ?: tap.login, pin?.title.orEmpty(), pin?.gameName.orEmpty(), pin?.viewers, action.own),
        )
    }
    // The server counts along while the live stream is running: update every minute, plus on open and close.
    val liveOpen = liveState.phase != LivePhase.Idle
    LaunchedEffect(liveOpen, lifecycle) {
        if (!liveOpen) {
            vm.reloadLiveWatch()
            return@LaunchedEffect
        }
        // Only while the app is visible: in the background nobody sees the display.
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                vm.reloadLiveWatch()
                delay(60_000)
            }
        }
    }
    LaunchedEffect(twitchState.loggedOut) {
        if (twitchState.loggedOut) vm.sessionExpired()
    }
    val neighbors = playerState.vod?.let { vodNeighborsOf(openList, it) }
    val nextPart = playerState.vod?.let { nextPartOf(openList, it) }
    LaunchedEffect(nextPart) { playerVm.setNextPart(nextPart) }
    // The library sheen is paused while a fullscreen player is on top of it.
    val playerOpen = playerState.vod != null || liveState.phase != LivePhase.Idle
    // The library remains under the player so that scroll position and section are preserved.
    val controls = remember(alerts, twitch, state.library.twitchBrowser) {
        // The server offers the Twitch browser exactly to admins; only they may toggle recording.
        val admin = state.library.twitchBrowser
        ChannelControls(alerts, vm.channelManager.takeIf { admin }, twitch.takeIf { admin })
    }
    val favorites = remember(controls, state.library.channels) { favoriteScope(controls, state.library.channels) }
    val normalizeVolume by playerVm.normalizeVolume.collectAsState()
    CompositionLocalProvider(LocalLiveWatch provides state.library.liveWatch, LocalFavorites provides favorites.takeIf { controls.twitch != null }) {
    Box(Modifier.fillMaxSize()) {
        CompositionLocalProvider(LocalAmbientMotion provides !playerOpen) {
            LibraryScreen(
                library = state.library,
                onLogout = {
                    playerVm.close()
                    closeLive()
                    vm.logout()
                },
                onRefresh = vm::refresh,
                onLoadMoreRecent = vm::loadMoreRecent,
                onSessionExpired = {
                    playerVm.close()
                    closeLive()
                    vm.sessionExpired()
                },
                onOpenChannel = vm::openChannel,
                onCloseChannel = vm::closeChannel,
                onLoadMoreChannelVods = vm::loadMoreChannelVods,
                onReloadChannel = vm::reloadChannel,
                onSort = vm::setChannelSort,
                onOpenLive = { channel -> openLiveChannel(channel) },
                onPlayVod = { vod, shown ->
                    closeLive()
                    openList = if (shown != null) {
                        shown
                    } else if (state.library.selectedChannel != null) {
                        state.library.channelVods.vods
                    } else {
                        state.library.recent.vods
                    }
                    onLiveTapDone()
                    playerVm.open(vod)
                },
                onThemeChange = { theme ->
                    Vault.theme = theme
                    themeStore.save(theme)
                },
                progressOf = progressOf,
                watchedOf = watchedOf,
                onMarkWatched = vm::markWatched,
                onMarkUnwatched = vm::markUnwatched,
                continueVods = continueVods,
                twitch = twitch.takeIf { state.library.twitchBrowser },
                controls = controls,
                search = search,
                admin = admin.takeIf { state.library.twitchBrowser },
                playback = PlaybackSettings(
                    autoNext = playerState.autoNextEnabled,
                    onAutoNext = playerVm::setAutoNextEnabled,
                    speed = playerState.speed,
                    onSpeed = playerVm::setSpeed,
                    normalizeVolume = normalizeVolume,
                    onNormalizeVolume = playerVm::setNormalizeVolume,
                ),
                onOpenTwitch = { channel ->
                    // A self-recorded channel keeps its rights (clip, playback log).
                    val own = state.library.channels?.firstOrNull { it.liveKey.equals(channel.login, ignoreCase = true) }
                    openLiveChannel(twitchPlayerChannel(channel.login, channel.displayName, channel.title, channel.gameName, channel.viewers, own))
                },
            )
        }
        if (playerState.vod != null) {
            PlayerScreen(
                vm = playerVm,
                onClose = playerVm::close,
                onLoggedOut = {
                    playerVm.close()
                    closeLive()
                    vm.sessionExpired()
                },
                onPrev = neighbors?.previous?.let { prev -> { playerVm.open(prev) } },
                onNext = neighbors?.next?.let { next -> { playerVm.open(next) } },
            )
        }
        if (liveState.phase != LivePhase.Idle) {
            LivePlayerScreen(
                vm = liveVm,
                channel = liveChannel,
                onClose = { closeLive() },
                onLoggedOut = {
                    closeLive()
                    vm.sessionExpired()
                },
            )
        }
    }
    }
}
