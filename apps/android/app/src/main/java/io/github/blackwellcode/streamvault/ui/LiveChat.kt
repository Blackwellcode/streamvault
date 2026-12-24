package io.github.blackwellcode.streamvault.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.blackwellcode.streamvault.data.LiveChatLine
import io.github.blackwellcode.streamvault.data.ChatBadges
import io.github.blackwellcode.streamvault.data.ChatMessage
import io.github.blackwellcode.streamvault.data.chatKeys
import io.github.blackwellcode.streamvault.chat.LocalChatFilter
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Live chat of the open channel: speech bubbles with time (HH:mm, local time), name in the
 * user color and text. [overlay] hides the surface background and puts the text
 * with a shadow over the video (style like [ChatPane] with `overlay = true`).
 * New lines are only followed while the user was at the end.
 */
@Composable
fun LiveChatOverlay(
    lines: List<LiveChatLine>,
    overlay: Boolean,
    modifier: Modifier = Modifier,
    badges: ChatBadges = ChatBadges.Empty,
) {
    // Build the model once per line list; here relSec carries the wall-clock time (key and time of day).
    val filter = LocalChatFilter.current
    val messages = remember(lines, filter) { filter.apply(lines.map { it.toChatMessage() }) }
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(if (overlay) Color.Transparent else PaneBackground),
    ) {
        if (messages.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    "No messages in the chat yet.",
                    color = if (overlay) Color.White else Vault.TextMuted,
                    fontSize = 13.sp * LocalChatStyle.current.font.scale,
                    style = if (overlay) OverlayChatTextStyle else TextStyle.Default,
                )
            }
        } else {
            LiveChatList(messages = messages, overlay = overlay, badges = badges, modifier = Modifier.weight(1f))
        }
    }
}

@Composable
private fun LiveChatList(
    messages: List<ChatMessage>,
    overlay: Boolean,
    badges: ChatBadges,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    val follow = rememberChatFollow(listState)
    var autoScroll by follow
    val openMenus = remember { mutableIntStateOf(0) }
    val keys = remember(messages) { chatKeys(messages) }
    val places = remember(messages) { bubblePlaces(messages) }

    // The key is the last line, not the count: from 200 lines on, the size stays the same.
    LaunchedEffect(messages.size, messages.lastOrNull(), autoScroll, openMenus.intValue) {
        if (autoScroll && openMenus.intValue == 0 && messages.isNotEmpty()) {
            listState.scrollToEnd(messages.lastIndex)
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 10.dp, top = 10.dp, end = 10.dp, bottom = 40.dp),
            // Few messages sit at the bottom, where the next one also appears.
            verticalArrangement = Arrangement.Bottom,
        ) {
            itemsIndexed(
                items = messages,
                key = { index, _ -> keys[index] },
                contentType = { _, m -> m.isNotice },
            ) { index, message ->
                CompositionLocalProvider(LocalOpenChatMenus provides openMenus) {
                    ChatListRow(message, badges, overlay, places[index], formatChatTime(message.relSec))
                }
            }
        }
        if (!autoScroll) {
            NewestButton { autoScroll = true }
        }
    }
}

internal fun LiveChatLine.toChatMessage() = ChatMessage(
    relSec = t,
    user = user,
    text = msg,
    color = color,
    emotes = emotes,
    badges = badges,
    isNotice = isNotice,
    noticeKind = noticeKind,
    noticeMessage = noticeMessage,
)

/** Time HH:mm in the device time zone; missing timestamps are shown as “--:--”. */
internal fun formatChatTime(t: Double): String {
    if (!t.isFinite() || t <= 0.0) return "--:--"
    val dateTime = Instant.ofEpochSecond(t.toLong()).atZone(ZoneId.systemDefault())
    return dateTime.format(ChatTimeFormat)
}

private val ChatTimeFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
