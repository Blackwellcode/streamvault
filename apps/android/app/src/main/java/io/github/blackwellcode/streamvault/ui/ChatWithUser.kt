package io.github.blackwellcode.streamvault.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import io.github.blackwellcode.streamvault.chat.ChatIndex
import io.github.blackwellcode.streamvault.chat.ChatLine
import io.github.blackwellcode.streamvault.chat.toLine
import io.github.blackwellcode.streamvault.data.ChatBadges
import io.github.blackwellcode.streamvault.data.ChatMessage
import io.github.blackwellcode.streamvault.data.LiveChatLine
import io.github.blackwellcode.streamvault.player.ChatUiState

/** Chat with user card: [card] overlays the chat, Back closes it ([backEnabled] false = disabled). */
@Composable
private fun ChatWithUser(
    user: String?,
    onClose: () -> Unit,
    backEnabled: Boolean,
    modifier: Modifier,
    card: @Composable (String) -> Unit,
    chat: @Composable () -> Unit,
) {
    Box(modifier) {
        chat()
        if (user != null) {
            BackHandler(enabled = backEnabled, onBack = onClose)
            card(user)
        }
    }
}

/** UI state of replay chat; survives rotation and picture-in-picture, applies only to VOD [vodKey]. */
internal class ReplayChatState(user: String?, query: String, searchOpen: Boolean) {
    var user by mutableStateOf(user)
    var query by mutableStateOf(query)
    var searchOpen by mutableStateOf(searchOpen)

    /** Search and user card need the full chat; otherwise it is not loaded (mobile data). */
    val needsIndex: Boolean get() = user != null || searchOpen
}

@Composable
internal fun rememberReplayChatState(vodKey: String?): ReplayChatState = rememberSaveable(
    vodKey,
    saver = androidx.compose.runtime.saveable.listSaver(
        save = { listOf(it.user, it.query, it.searchOpen) },
        restore = { ReplayChatState(it[0] as String?, it[1] as String, it[2] as Boolean) },
    ),
) { ReplayChatState(null, "", false) }

/** Chat replay with search ([overlay]: magnifying glass in the player header), user card and jump to message. */
@Composable
internal fun ReplayChat(
    state: ChatUiState,
    index: ChatIndex?,
    ui: ReplayChatState,
    durationSec: Double,
    onNeedIndex: () -> Unit,
    onJump: (positionMs: Long) -> Unit,
    backEnabled: Boolean,
    modifier: Modifier = Modifier,
    overlay: Boolean = false,
) {
    val currentOnNeedIndex by rememberUpdatedState(onNeedIndex)
    val currentOnJump by rememberUpdatedState(onJump)
    LaunchedEffect(ui, ui.needsIndex, index == null) { if (ui.needsIndex) currentOnNeedIndex() }
    val focusManager = LocalFocusManager.current
    val actions = remember(ui) {
        ChatActions(
            showUser = {
                focusManager.clearFocus()
                ui.user = it
            },
            jumpTo = { currentOnJump(jumpPositionMs(it)) },
        )
    }
    CompositionLocalProvider(LocalChatActions provides actions) {
        ChatWithUser(
            user = ui.user,
            onClose = { ui.user = null },
            backEnabled = backEnabled,
            modifier = modifier,
            card = { ReplayUser(it, state, index, onClose = { ui.user = null }) },
        ) {
            if (overlay && !ui.searchOpen) {
                ChatPane(state = state, overlay = true)
            } else {
                Column(Modifier.fillMaxSize().background(Vault.Background)) {
                    if (ui.searchOpen) {
                        val closeSearch = {
                            ui.query = ""
                            ui.searchOpen = false
                        }
                        if (state.available == true) ChatSearchBar(ui.query, { ui.query = it }, closeSearch)
                        BackHandler(enabled = backEnabled && ui.user == null, onBack = closeSearch)
                    }
                    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                        // Keyboard open: on the outer screen only the jump chips, in landscape nothing.
                        val highlights = index.takeIf {
                            ui.searchOpen && state.available == true && durationSec > 0.0 && maxHeight >= 110.dp
                        }
                        val compact = maxHeight < 260.dp
                        when {
                            !ui.searchOpen || ui.query.trim().length < ChatIndex.MIN_QUERY -> {
                                Column(Modifier.fillMaxSize()) {
                                    highlights?.let { loaded ->
                                        ChatHighlights(loaded, durationSec, compact = compact, onJump = {
                                            focusManager.clearFocus()
                                            currentOnJump(it)
                                        })
                                    }
                                    Box(Modifier.weight(1f).fillMaxWidth()) { ChatPane(state = state) }
                                }
                            }
                            index == null -> Text(
                                "Loading chat …",
                                color = Vault.TextMuted,
                                fontSize = 13.sp,
                                modifier = Modifier.padding(14.dp),
                            )
                            else -> ChatSearchResults(index, ui.query, onJump = {
                                focusManager.clearFocus()
                                currentOnJump(it)
                            })
                        }
                        if (state.available == true && !ui.searchOpen) {
                            ChatSearchButton({ ui.searchOpen = true }, Modifier.align(Alignment.TopEnd).padding(4.dp))
                        }
                    }
                }
            }
        }
    }
}

/** User card in replay: all messages from the user in the VOD, as far as loaded. */
@Composable
private fun ReplayUser(user: String, state: ChatUiState, index: ChatIndex?, onClose: () -> Unit) {
    // Until the full chat is loaded, the card shows what is already in the chat window.
    val visible = state.messages
    val sample = index?.sampleOf(user)
        ?: remember(user, visible) { visible.lastOrNull { !it.isNotice && it.user.equals(user, ignoreCase = true) } }
    val startAt = remember(user) { visible.lastOrNull()?.relSec }
    // Different user: start empty, otherwise the previous user's lines would briefly appear under the new name.
    val lines by key(user) {
        produceState<List<ChatLine>?>(null, index) {
            // Long replays have hundreds of thousands of lines: do not search on the UI thread.
            value = withContext(Dispatchers.Default) {
                val found = index?.byUser(user).orEmpty()
                val known = found.toHashSet()
                val shown = visible.filter { it.user.equals(user, ignoreCase = true) }.map { it.toLine() }
                (found + shown.filterNot { it in known }).sortedBy { it.relSec }
            }
        }
    }
    ChatUserPanel(
        user = sample?.user ?: user,
        lines = lines.orEmpty(),
        loading = lines == null,
        incomplete = index == null || !index.complete,
        sample = sample,
        badges = state.badges,
        timeLabel = ::formatTimestamp,
        onClose = onClose,
        startAt = startAt,
        note = when {
            index == null -> " · chat still loading"
            index.complete -> " in this VOD"
            else -> " · searched ${index.loadedChunks}/${index.totalChunks}"
        },
    )
}

/** Live chat with user card. */
@Composable
internal fun LiveChatWithUser(
    lines: List<LiveChatLine>,
    badges: ChatBadges,
    overlay: Boolean,
    user: String?,
    onUser: (String?) -> Unit,
    backEnabled: Boolean,
    modifier: Modifier = Modifier,
) {
    val currentOnUser by rememberUpdatedState(onUser)
    val actions = remember { ChatActions(showUser = { currentOnUser(it) }) }
    CompositionLocalProvider(LocalChatActions provides actions) {
        ChatWithUser(
            user = user,
            onClose = { onUser(null) },
            backEnabled = backEnabled,
            modifier = modifier,
            card = { LiveUser(it, lines, badges, onClose = { onUser(null) }) },
        ) {
            LiveChatOverlay(lines = lines, overlay = overlay, badges = badges)
        }
    }
}

/** User card in live chat: the user's messages still in the chat window. */
@Composable
private fun LiveUser(user: String, lines: List<LiveChatLine>, badges: ChatBadges, onClose: () -> Unit) {
    val own = remember(user, lines) { lines.filter { it.user.equals(user, ignoreCase = true) } }
    // Color and badges are kept even when the last message drops out of the buffer.
    val sample = remember(user) { arrayOfNulls<ChatMessage>(1) }
    own.lastOrNull { !it.isNotice }?.let { sample[0] = it.toChatMessage() }
    ChatUserPanel(
        user = sample[0]?.user ?: user,
        lines = remember(own) { own.map { it.toChatMessage().toLine() } },
        sample = sample[0],
        badges = badges,
        timeLabel = ::formatChatTime,
        onClose = onClose,
        note = " in loaded chat",
        stickToEnd = true,
    )
}
