package io.github.blackwellcode.streamvault.desktop.link

import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import io.github.blackwellcode.streamvault.ui.AppAlertDialog
import io.github.blackwellcode.streamvault.data.Channel
import io.github.blackwellcode.streamvault.data.LiveResult
import io.github.blackwellcode.streamvault.data.LiveStatus

/** What a `streamvault://live/<login>` call becomes. */
sealed interface LiveLinkOutcome {
    /** Server provides the channel: open in the live player. */
    data class Open(val channel: Channel) : LiveLinkOutcome

    /** Server rejects (404): channel banned for this account or not a valid Twitch login. */
    data class NotAvailable(val login: String) : LiveLinkOutcome

    /** Session expired: try again after signing in. */
    data object LoggedOut : LiveLinkOutcome

    /** Server unreachable or response unusable. */
    data class Failed(val login: String, val reason: String) : LiveLinkOutcome
}

/**
 * Checks a live link once against `GET /api/live/ready/<login>` before the player opens.
 * The server already starts the ad-free fetch via the livebot (watch demand), also for
 * channels that are not in the channel list; 404 means: not visible for this account.
 * The live player itself shows 404 as “not live”, hence this separate message here.
 */
class LiveLinkOpener(private val ready: suspend (String) -> LiveResult<LiveStatus>) {

    suspend fun resolve(login: String, known: List<Channel>?): LiveLinkOutcome =
        when (val result = ready(login)) {
            is LiveResult.Ok -> LiveLinkOutcome.Open(channelFor(login, known))
            LiveResult.NotFound, LiveResult.Forbidden -> LiveLinkOutcome.NotAvailable(login)
            LiveResult.TooManyLive -> LiveLinkOutcome.Failed(login, "Too many other channels are running at the same time")
            LiveResult.LoggedOut -> LiveLinkOutcome.LoggedOut
            is LiveResult.Failed -> LiveLinkOutcome.Failed(login, result.reason)
        }

    companion object {
        /** Channel from the library (display name, archive name for badges), otherwise a plain Twitch channel. */
        fun channelFor(login: String, known: List<Channel>?): Channel =
            known?.firstOrNull { it.liveKey.equals(login, ignoreCase = true) }
                ?: Channel(
                    name = login,
                    displayName = login,
                    avatarUrl = null,
                    live = false,
                    vodCount = 0,
                    latestTs = 0L,
                    twitchLogin = login,
                )
    }
}

/** Message text for cases where the player does not open; null = no message. */
fun liveLinkMessage(outcome: LiveLinkOutcome): Pair<String, String>? = when (outcome) {
    is LiveLinkOutcome.NotAvailable -> "Channel not available" to
        "“${outcome.login}” cannot be played in StreamVault: The channel is not enabled for your account " +
        "or is not a valid Twitch channel."
    is LiveLinkOutcome.Failed -> "Failed to start live" to
        "“${outcome.login}” could not be opened (${outcome.reason}). Please try again later."
    is LiveLinkOutcome.Open, LiveLinkOutcome.LoggedOut -> null
}

@Composable
fun LiveLinkMessageDialog(title: String, text: String, onDismiss: () -> Unit) {
    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = { Button(onClick = onDismiss) { Text("OK") } },
    )
}
