package io.github.blackwellcode.streamvault.live

import io.github.blackwellcode.streamvault.data.Channel

/** Tapped live alert; [atMs] is the time of the tap. */
data class LiveTap(val login: String, val atMs: Long)

/** What happens with a [LiveTap]. */
sealed interface LiveTapAction {
    /** Channel list still missing: the tap stays pending. */
    data object Wait : LiveTapAction
    data object Drop : LiveTapAction

    /** Open the live player; [own] = your own channel, null = a saved Twitch channel. */
    data class Open(val own: Channel?) : LiveTapAction
}

/**
 * Decides about a tap. Other apps can send the same address, so only your own channels and those in
 * [wanted]. [channels] is null as long as the list is not loaded, also after a load error ([loadFailed]); after
 * [LIVE_TAP_MAX_AGE_MS] the tap expires so that a player does not open unasked much later.
 * [playingKey] is the channel that is actually playing right now.
 */
fun liveTapAction(
    tap: LiveTap,
    channels: List<Channel>?,
    loadFailed: Boolean,
    wanted: Set<String>,
    playingKey: String?,
    now: Long,
): LiveTapAction {
    if (now - tap.atMs !in 0..LIVE_TAP_MAX_AGE_MS) return LiveTapAction.Drop
    if (channels == null && (!loadFailed || tap.login !in wanted)) return LiveTapAction.Wait
    val own = channels?.firstOrNull { it.liveKey.equals(tap.login, ignoreCase = true) }
    if (own == null && tap.login !in wanted) return LiveTapAction.Drop
    if (playingKey.equals(tap.login, ignoreCase = true)) return LiveTapAction.Drop
    return LiveTapAction.Open(own)
}

const val LIVE_TAP_MAX_AGE_MS = 120_000L

private val LIVE_LINK = Regex("streamvault://live/([a-z0-9_]{1,25})/?", RegexOption.IGNORE_CASE)

/** Login from `streamvault://live/<login>`; any app or web page can send such an address, so it is strictly checked. */
internal fun liveLinkLogin(raw: String?): String? = raw?.let(LIVE_LINK::matchEntire)?.groupValues?.get(1)?.lowercase()
