package io.github.blackwellcode.streamvault.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import io.github.blackwellcode.streamvault.data.ChatBadges
import io.github.blackwellcode.streamvault.data.ChatMessage
import io.github.blackwellcode.streamvault.desktop.chat.ChatLine
import io.github.blackwellcode.streamvault.desktop.chat.LocalChatFilter

/**
 * User card (see [ChatWithUserCard]): name, badges, and all loaded messages from [user].
 * [sample] is one of the user's messages (color, badges); [note] appends to the count line.
 * [stickToEnd]: list follows the bottom until scrolled up (live). Otherwise it starts at the message
 * for playback position [startAt]. The card can be dragged by its header with [dragHandle].
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ChatUserPanel(
    user: String,
    lines: List<ChatLine>,
    sample: ChatMessage?,
    badges: ChatBadges,
    timeLabel: (relSec: Double) -> String,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    dragHandle: Modifier = Modifier,
    note: String = "",
    stickToEnd: Boolean = false,
    startAt: Double? = null,
    loading: Boolean = false,
    incomplete: Boolean = false,
) {
    val hideUser = LocalHideChatUser.current
    val hidden = user.lowercase() in LocalChatFilter.current.hiddenUsers
    val profile = remember(user) { twitchProfileUri(user) }
    // Different user (clicked a mention): reset the list to the start.
    val listState = key(user) { rememberLazyListState() }
    val follow = key(user) { rememberChatFollow(listState) }
    val openMenus = remember { mutableIntStateOf(0) }
    val keyedLines = remember(lines) {
        val duplicates = mutableMapOf<String, Int>()
        lines.map { line ->
            val base = "${line.relSec}|${line.text.hashCode()}"
            val suffix = duplicates.getOrDefault(base, 0)
            duplicates[base] = suffix + 1
            line to "$base|$suffix"
        }
    }
    if (stickToEnd) {
        LaunchedEffect(listState, lines.size, lines.lastOrNull(), follow.value, openMenus.intValue) {
            if (follow.value && openMenus.intValue == 0 && lines.isNotEmpty()) listState.scrollToItem(lines.lastIndex)
        }
    } else if (startAt != null) {
        LaunchedEffect(listState, lines.isNotEmpty()) {
            val index = lines.indexOfLast { it.relSec <= startAt }
            if (index > 0) listState.scrollToItem(index)
        }
    }
    val color = nameColor(sample?.color, user)
    // Without its own mouse input handling, clicks on empty space would pass through to what lies behind the card.
    Column(modifier.fillMaxSize().background(Vault.Background).pointerInput(Unit) {}) {
        Column(
            dragHandle
                .fillMaxWidth()
                .background(Vault.Surface)
                .background(Brush.verticalGradient(listOf(color.copy(alpha = 0.45f), color.copy(alpha = 0.08f))))
                .padding(start = 12.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(
                    Modifier.size(48.dp).clip(CircleShape).background(Vault.Background).border(2.dp, color, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(initialOf(user), color = color, fontSize = 22.sp, fontWeight = FontWeight.Black)
                }
                Column(Modifier.weight(1f).align(Alignment.CenterVertically), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        user,
                        color = Vault.Heading,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        sample?.badges.orEmpty().forEach { badge ->
                            badges.imageFor(badge)?.let { AsyncImage(it, contentDescription = null, modifier = Modifier.size(18.dp)) }
                        }
                        val count = if (lines.size == 1) "1 message" else "${lines.size} messages"
                        Text(count + note, color = Vault.Text2, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                Box(Modifier.clip(RoundedCornerShape(8.dp)).quietClick(onClose).padding(6.dp)) {
                    Icon(VaultIcons.CloseLine, contentDescription = "Close card", tint = Vault.Text, modifier = Modifier.size(18.dp))
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (profile != null) PanelButton("Twitch profile") { openInBrowser(profile) }
                if (hideUser != null) PanelButton(if (hidden) "Show again" else "Hide") { hideUser(user, !hidden) }
            }
        }
        if (lines.isEmpty() && !loading) {
            Text(
                if (incomplete) "No messages found yet, still searching chat …" else "No messages from $user found.",
                color = Vault.TextMuted,
                fontSize = 13.sp,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 16.dp),
            )
        }
        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth().stopFollowOnWheelUp(listState, follow),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        ) {
            items(keyedLines, key = { it.second }) { (line, _) ->
                CompositionLocalProvider(LocalOpenChatMenus provides openMenus) { UserLine(line, timeLabel(line.relSec)) }
            }
        }
    }
}

@Composable
private fun UserLine(line: ChatLine, time: String) {
    val emoteSize = chatEmoteSize()
    // In live chat, the timestamp is not clickable and should not look like it.
    val timeColor = if (LocalChatActions.current?.jumpTo != null) Vault.AccentBright else Vault.TextMuted
    val (text, inline) = remember(line, time, emoteSize, timeColor) {
        val inline = HashMap<String, InlineTextContent>()
        val text = buildAnnotatedString {
            timeTarget(line.relSec) {
                withStyle(SpanStyle(color = timeColor, fontSize = 11.sp)) { append(time) }
            }
            append("  ")
            appendSegments(ChatMessage(line.relSec, line.user, line.text, color = null, emotes = line.emotes), emoteSize, inline)
        }
        text to inline
    }
    ChatLineMenu(line.user, line.text, line.relSec) {
        ChatText(
            text,
            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
            color = Vault.Text,
            fontSize = 13.sp * LocalChatStyle.current.font.scale,
            lineHeight = 18.sp * LocalChatStyle.current.font.scale,
            inlineContent = inline,
        )
    }
}

@Composable
private fun PanelButton(label: String, onClick: () -> Unit) {
    Text(
        label,
        color = Vault.Text,
        fontSize = 12.sp,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(Vault.SurfaceElevated)
            .quietClick(onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
    )
}

/** Click without keyboard focus: focus stays where it is (player or search field). */
internal fun Modifier.quietClick(onClick: () -> Unit): Modifier =
    focusProperties { canFocus = false }.pointerHoverIcon(PointerIcon.Hand).clickable(onClick = onClick)
