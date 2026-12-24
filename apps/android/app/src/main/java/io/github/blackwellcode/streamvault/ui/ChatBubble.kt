package io.github.blackwellcode.streamvault.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.blackwellcode.streamvault.data.ChatBadges
import io.github.blackwellcode.streamvault.data.ChatMessage
import io.github.blackwellcode.streamvault.chat.LocalChatFilter
import io.github.blackwellcode.streamvault.chat.toLine

/** Position of a message within its sender's block: the first shows name and time, the last closes the block. */
@Immutable
internal data class BubblePlace(val first: Boolean, val last: Boolean)

/**
 * Groups consecutive messages from the same sender into blocks. System lines split blocks,
 * as does exceeding [BLOCK_SEC] from the block start, so the header timestamp stays roughly accurate.
 */
internal fun bubblePlaces(messages: List<ChatMessage>): List<BubblePlace> {
    var start: ChatMessage? = null
    val firsts = messages.map { message ->
        val joined = start?.let {
            !it.isNotice && !message.isNotice && message.user.isNotBlank() &&
                it.user.equals(message.user, ignoreCase = true) && message.relSec - it.relSec <= BLOCK_SEC
        } ?: false
        if (!joined) start = message
        !joined
    }
    return firsts.mapIndexed { index, first -> BubblePlace(first, last = firsts.getOrElse(index + 1) { true }) }
}

/** Message containing only emotes: shown large without a bubble. */
internal fun isEmoteOnly(message: ChatMessage): Boolean {
    val segments = message.segments()
    val emotes = segments.count { it is ChatMessage.Segment.Emote }
    return emotes in 1..MAX_BIG_EMOTES &&
        segments.all { it is ChatMessage.Segment.Emote || (it as ChatMessage.Segment.Text).text.isBlank() }
}

/** Message shown as a speech bubble; badges, name, and time appear above the first message in a block. */
@Composable
internal fun ChatBubbleRow(message: ChatMessage, badgeImages: ChatBadges, place: BubblePlace, timeLabel: String) {
    val color = remember(message.color, message.user) { nameColor(message.color, message.user) }
    Box(Modifier.padding(top = if (place.first) 10.dp else 0.dp)) {
        ChatLineMenu(message.user, message.toLine().text, message.relSec) {
            Column(Modifier.fillMaxWidth()) {
                if (place.first) BubbleHeader(message, badgeImages, color, timeLabel)
                Box(Modifier.fillMaxWidth().padding(top = 1.5.dp, bottom = 1.5.dp, end = 16.dp)) {
                    BubbleBody(message, place, color)
                }
            }
        }
    }
}

@Composable
private fun BubbleHeader(message: ChatMessage, badgeImages: ChatBadges, color: Color, timeLabel: String) {
    val scale = LocalChatStyle.current.font.scale
    val density = LocalDensity.current
    val (name, inline) = remember(message, badgeImages, color, density) {
        val inline = LinkedHashMap<String, InlineTextContent>()
        val text = buildAnnotatedString {
            appendBadges(message.badges, badgeImages, inline, density)
            userTarget(message.user) {
                withStyle(SpanStyle(color = color, fontWeight = FontWeight.Bold)) { append(message.user) }
            }
        }
        text to inline
    }
    Row(
        Modifier.fillMaxWidth().padding(start = 2.dp, end = 4.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ChatText(name, Modifier.weight(1f, fill = false), fontSize = 13.5.sp * scale, lineHeight = 20.sp * scale, inlineContent = inline)
        ChatTime(message.relSec, timeLabel, Modifier.padding(start = 8.dp))
    }
}

@Composable
private fun BubbleBody(message: ChatMessage, place: BubblePlace, color: Color) {
    val scale = LocalChatStyle.current.font.scale
    val filter = LocalChatFilter.current
    val highlighted = remember(message, filter) { filter.highlights(message) }
    val bare = remember(message) { isEmoteOnly(message) } && !highlighted
    val emoteSize = if (bare) bigEmoteSize() else chatEmoteSize()
    val (text, inline) = remember(message, emoteSize, bare) {
        val inline = LinkedHashMap<String, InlineTextContent>()
        buildAnnotatedString { appendSegments(message, emoteSize, inline, big = bare) } to inline
    }
    val shape = RoundedCornerShape(
        topStart = JOINT, // points toward the name or bubble above
        topEnd = ROUND,
        bottomEnd = ROUND,
        bottomStart = if (place.last) ROUND else JOINT,
    )
    val bubble = when {
        bare -> Modifier.padding(horizontal = 4.dp)
        highlighted -> Modifier.clip(shape).background(lerp(Vault.SurfaceElevated, HighlightBar, 0.2f)).border(1.dp, HighlightBar.copy(alpha = 0.7f), shape)
        else -> Modifier.clip(shape).background(lerp(Vault.SurfaceElevated, color, BUBBLE_TINT))
    }
    ChatText(
        text = text,
        modifier = if (bare) bubble else bubble.padding(horizontal = 12.dp, vertical = 6.dp),
        color = MessageText,
        fontSize = 14.sp * scale,
        lineHeight = if (bare) TextUnit.Unspecified else 20.sp * scale,
        inlineContent = inline,
        style = EvenLines,
    )
}

@Composable
private fun bigEmoteSize(): TextUnit =
    with(LocalDensity.current) { (BIG_EMOTE_DP * LocalChatStyle.current.font.scale).dp.toSp() }

private val ROUND = 16.dp
private val JOINT = 5.dp
private const val BUBBLE_TINT = 0.13f
private const val BIG_EMOTE_DP = 40
private const val MAX_BIG_EMOTES = 6
private const val BLOCK_SEC = 120.0
