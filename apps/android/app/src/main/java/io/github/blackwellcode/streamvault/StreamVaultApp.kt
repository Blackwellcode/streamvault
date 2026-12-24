package io.github.blackwellcode.streamvault

import android.app.Application
import android.content.Context
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import io.github.blackwellcode.streamvault.chat.ChatFilterPrefs
import io.github.blackwellcode.streamvault.data.AccountAlerts
import io.github.blackwellcode.streamvault.data.ApiResult
import io.github.blackwellcode.streamvault.data.ClipFiles
import io.github.blackwellcode.streamvault.data.ClipGallery
import io.github.blackwellcode.streamvault.data.EncryptedPrefsCookieStorage
import io.github.blackwellcode.streamvault.data.StreamVaultClient
import io.github.blackwellcode.streamvault.data.SessionCookieJar
import io.github.blackwellcode.streamvault.data.TwitchResult
import io.github.blackwellcode.streamvault.live.AvatarUrls
import io.github.blackwellcode.streamvault.live.LiveAlertCenter
import io.github.blackwellcode.streamvault.live.LiveAlertNotifier
import io.github.blackwellcode.streamvault.live.LiveAlertServer
import io.github.blackwellcode.streamvault.live.LiveAlertStore
import io.github.blackwellcode.streamvault.live.StreamerPictures
import io.github.blackwellcode.streamvault.player.ClipController
import io.github.blackwellcode.streamvault.player.ClipSaver
import io.github.blackwellcode.streamvault.player.VolumeLevelingSetting
import io.github.blackwellcode.streamvault.player.VolumeLevelingStore
import java.time.LocalTime

class StreamVaultApp : Application(), SingletonImageLoader.Factory {

    /** For short cleanup calls that must outlive a ViewModel (e.g. releasing a slot). */
    val appScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val serverStore: ServerStore by lazy { ServerStore(this) }

    val client: StreamVaultClient by lazy {
        val saved = serverStore.load() ?: ServerStore.UNSET
        StreamVaultClient(
            baseUrl = saved,
            cookieJar = SessionCookieJar(
                server = saved,
                storage = EncryptedPrefsCookieStorage(this),
            ),
        )
    }

    /** Clip playback for the whole app: keeps running when the player is closed. */
    val clips: ClipController by lazy {
        val gallery = ClipGallery(contentResolver)
        ClipController(
            api = client,
            saver = ClipSaver { job, write ->
                val name = ClipFiles.safeDisplayName(job.clipFilename, System.currentTimeMillis())
                gallery.save(name, write).toString()
            },
            scope = appScope,
        ).also { clipNotifier.watch(it, appScope) }
    }

    /** Signed out: a running clip and its message belong to the previous account. */
    fun resetClips() {
        clips.reset()
        clipNotifier.clear()
    }

    /** Chat filter for VOD and live chat. */
    val chatFilter: ChatFilterPrefs by lazy { ChatFilterPrefs(getSharedPreferences("chat_filter", Context.MODE_PRIVATE)) }

    /** “Normalize volume” for VODs and live streams. */
    val volumeLeveling: VolumeLevelingSetting by lazy { VolumeLevelingSetting(VolumeLevelingStore(this)) }

    /** Streamer images for all notifications. */
    val pictures: StreamerPictures by lazy {
        StreamerPictures(this, AvatarUrls(client::channelsKeepingSession, client::avatarKeepingSession))
    }

    val liveNotifier = LiveAlertNotifier(this)

    /** Live alerts: used by the open app and by the background job (LiveCheckService). */
    val liveAlerts: LiveAlertCenter by lazy {
        LiveAlertCenter(
            store = LiveAlertStore(getSharedPreferences("live_alerts", Context.MODE_PRIVATE)),
            sink = liveNotifier,
            channels = client::channelsKeepingSession,
            pins = client::pinsKeepingSession,
            now = System::currentTimeMillis,
            minuteOfDay = { LocalTime.now().let { it.hour * 60 + it.minute } },
            server = object : LiveAlertServer {
                override suspend fun load(): ApiResult<AccountAlerts> {
                    val server = client.baseUrl
                    val answer = client.alertsKeepingSession()
                    // The only answer that names the signed-in user.
                    if (answer is ApiResult.Ok && client.baseUrl == server) {
                        LastAccount(this@StreamVaultApp).rememberIfUnknown(server, answer.value.user)
                    }
                    return answer
                }

                override suspend fun save(login: String, on: Boolean) = client.setAlert(login, on) is TwitchResult.Ok
            },
            picture = { pictures.of(it) },
            scope = appScope,
        )
    }

    /** Reports finished clips when the app is not in the foreground. */
    private val clipNotifier = ClipNotifier(this) { pictures.of(it) }

    override fun onCreate() {
        super.onCreate()
        clipNotifier.register()
        liveNotifier.register()
    }

    /** Images (thumbnails, avatars) go through the same client, so with the session cookie. */
    override fun newImageLoader(context: PlatformContext): ImageLoader =
        ImageLoader.Builder(context)
            .components { add(OkHttpNetworkFetcherFactory(callFactory = { client.http })) }
            .build()
}
