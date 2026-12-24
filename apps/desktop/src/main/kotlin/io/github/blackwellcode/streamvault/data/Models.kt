package io.github.blackwellcode.streamvault.data

/** An archived VOD (MP4 only). URLs are absolute. */
data class Vod(
    val channel: String,
    val name: String,
    val title: String,
    val category: String,
    val durationSec: Long,
    val recordedTs: Long,
    val sizeBytes: Long?,
    val thumbUrl: String,
    val mediaUrl: String,
    val chatUrl: String,
)

data class VodPage(
    val page: Int,
    val totalPages: Int,
    val totalCount: Int,
    val vods: List<Vod>,
)

data class Channel(
    val name: String,
    val displayName: String,
    val avatarUrl: String?,
    /** Absolute banner image; null = show a gradient, never guess a route. */
    val bannerUrl: String? = null,
    /** live = twitch_live || online (server logic). */
    val live: Boolean,
    val vodCount: Int,
    val latestTs: Long,
    /** Twitch login for the live routes; null = use [name]. */
    val twitchLogin: String? = null,
    val twitchLive: Boolean = false,
    val viewers: Int? = null,
    val twitchTitle: String? = null,
    val twitchGame: String? = null,
    /** Channel from the Twitch browser that is not set up here: no clips, no playback log. */
    val foreign: Boolean = false,
) {
    /** Key for `/api/live/ready/<k>`, `/live/<k>/stream.m3u8` and `/chat/live/<k>`. */
    val liveKey: String get() = twitchLogin ?: name
}

data class ChannelList(
    val role: String,
    val vodsAllowed: Boolean,
    val channels: List<Channel>,
    /** The Twitch browser may be shown; older servers do not send the field. */
    val twitchBrowser: Boolean = false,
) {
    /** The browser is for admins only, whatever the server sends. */
    val offersTwitchBrowser: Boolean get() = twitchBrowser && role == "admin"
}

/** Result of an API call. Error cases are distinguishable for the UI. */
sealed interface ApiResult<out T> {
    data class Ok<T>(val value: T) : ApiResult<T>

    /** No longer a valid session: go back to sign-in. */
    data object LoggedOut : ApiResult<Nothing>

    /** Terms of use must be accepted once in the browser at /terms. */
    data object TermsRequired : ApiResult<Nothing>

    /** The role is not allowed to do this (e.g. live_only for VODs). */
    data object Forbidden : ApiResult<Nothing>

    /** Endpoint or channel does not exist or is not visible. */
    data object NotFound : ApiResult<Nothing>

    data object RateLimited : ApiResult<Nothing>

    data class ServerError(val code: Int) : ApiResult<Nothing>

    data class NetworkError(val message: String) : ApiResult<Nothing>
}

sealed interface LoginResult {
    data object Success : LoginResult

    /** Signed in, but consent to the terms/usage rules is still missing. */
    data object TermsRequired : LoginResult
    data object WrongCredentials : LoginResult

    data object RateLimited : LoginResult
    data class Failed(val reason: String) : LoginResult
}

/** A playback position from the user account (`/api/app/progress`). */
data class WatchProgress(
    val channel: String,
    val filename: String,
    val positionSec: Double,
    val durationSec: Double,
    val done: Boolean,
    /** Server time in seconds; determines whether the server or the local value applies. */
    val updatedTs: Long,
)

/** Result of a playback position call. */
sealed interface ProgressResult {
    data class Ok(val items: List<WatchProgress>) : ProgressResult

    /** The server does not (yet) know the endpoint: continue working locally only. */
    data object NotSupported : ProgressResult
    data object LoggedOut : ProgressResult
    data class Failed(val reason: String) : ProgressResult
}

/** Viewer slot for VOD playback (server: at most 20 at a time, admins excluded). */
sealed interface SlotResult {
    data class Granted(val heartbeatSec: Int) : SlotResult

    /** All slots are taken; try again at the earliest after [retryAfterSec]. */
    data class Busy(val retryAfterSec: Int, val message: String) : SlotResult
    data object LoggedOut : SlotResult
    data class Failed(val reason: String) : SlotResult
}
