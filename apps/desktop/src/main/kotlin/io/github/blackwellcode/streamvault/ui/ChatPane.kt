package io.github.blackwellcode.streamvault.ui

import androidx.compose.foundation.background
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import io.github.blackwellcode.streamvault.data.NoticeKind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import io.github.blackwellcode.streamvault.data.ChatBadge
import io.github.blackwellcode.streamvault.data.ChatBadges
import io.github.blackwellcode.streamvault.data.ChatMessage
import io.github.blackwellcode.streamvault.data.chatKeys
import io.github.blackwellcode.streamvault.desktop.chat.LocalChatFilter
import io.github.blackwellcode.streamvault.desktop.chat.toLine
import io.github.blackwellcode.streamvault.player.ChatUiState
import java.util.Locale

/**
 * Chat replay for the current VOD: speech bubbles (see [ChatBubbleRow]) with badges, name, time and inline emotes;
 * system lines (subscription, gift, raid, streak …) as colored alert cards.
 * Shows states (loading/no chat/empty) and loading errors and only follows new
 * messages while the user was at the end.
 * [overlay]: transparent variant over the video (text with shadow, no flat background,
 * no timestamps, 12 sp).
 */
@Composable
fun ChatPane(
    state: ChatUiState,
    modifier: Modifier = Modifier,
    overlay: Boolean = false,
) {
    Column(modifier = modifier.fillMaxSize().background(if (overlay) Color.Transparent else PaneBackground)) {
        val error = state.error
        if (error != null) {
            Text(
                text = error,
                color = ErrorColor,
                fontSize = 12.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 2.dp),
            )
        }
        when {
            state.available == null -> CenterHint("Loading chat …", overlay)
            state.available == false -> CenterHint("No recorded chat available.", overlay)
            state.messages.isEmpty() && !state.loaded -> CenterHint("Loading chat …", overlay)
            else -> {
                val filter = LocalChatFilter.current
                val shown = remember(state.messages, filter) { filter.apply(state.messages) }
                if (shown.isEmpty()) {
                    CenterHint("No messages up to here yet.", overlay)
                } else {
                    ChatList(shown, state.badges, overlay, Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.CenterHint(text: String, overlay: Boolean) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .weight(1f),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = if (overlay) Color.White else HintColor, fontSize = 14.sp * LocalChatStyle.current.font.scale, style = if (overlay) OverlayTextStyle else TextStyle.Default)
    }
}

@Composable
private fun ChatList(
    messages: List<ChatMessage>,
    badges: ChatBadges,
    overlay: Boolean,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    val follow = rememberChatFollow(listState)
    var autoScroll by follow
    val openMenus = remember { mutableIntStateOf(0) }
    val keys = remember(messages) { chatKeys(messages) }
    val places = remember(messages) { bubblePlaces(messages) }

    LaunchedEffect(messages, autoScroll, openMenus.intValue) {
        if (autoScroll && openMenus.intValue == 0 && messages.isNotEmpty()) {
            listState.scrollToItem(messages.lastIndex)
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize().stopFollowOnWheelUp(listState, follow),
            contentPadding = ChatListPadding,
            // Few messages sit at the bottom, where the next one also appears.
            verticalArrangement = Arrangement.Bottom,
        ) {
            itemsIndexed(
                items = messages,
                key = { index, _ -> keys[index] },
            ) { index, message ->
                CompositionLocalProvider(LocalOpenChatMenus provides openMenus) {
                    ChatListRow(message, badges, overlay, places[index], formatTimestamp(message.relSec))
                }
            }
        }
        if (!autoScroll) {
            NewestButton("Go to current position") { autoScroll = true }
        }
    }
}

/** Row of the chat list: next to the video as a speech bubble, over the video and for system rows compact. */
@Composable
internal fun ChatListRow(message: ChatMessage, badgeImages: ChatBadges, overlay: Boolean, place: BubblePlace, timeLabel: String) {
    if (overlay || message.isNotice) {
        ChatMessageRow(message, badgeImages, overlay, timeLabel)
    } else {
        ChatBubbleRow(message, badgeImages, place, timeLabel)
    }
}

@Composable
internal fun ChatMessageRow(message: ChatMessage, badgeImages: ChatBadges, overlay: Boolean, timeLabel: String) {
    ChatLineMenu(message.user, message.toLine().text, message.relSec, isNotice = message.isNotice) {
        if (message.isNotice) NoticeRow(message, overlay, timeLabel) else PlainRow(message, badgeImages, overlay, timeLabel)
    }
}

@Composable
private fun PlainRow(message: ChatMessage, badgeImages: ChatBadges, overlay: Boolean, timeLabel: String) {
    val scale = LocalChatStyle.current.font.scale
    val emoteSize = chatEmoteSize()
    val density = LocalDensity.current
    val label = if (overlay) null else timeLabel
    val (text, inline) = remember(message, badgeImages, emoteSize, density) {
        buildMessage(message, badgeImages, emoteSize, density)
    }
    val filter = LocalChatFilter.current
    val highlighted = remember(message, filter) { filter.highlights(message) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (highlighted) {
                    Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(HighlightBackground)
                        .drawBehind { drawRect(HighlightBar, size = Size(2.dp.toPx(), size.height)) }
                } else {
                    Modifier
                },
            )
            .padding(horizontal = if (overlay) 0.dp else 8.dp, vertical = if (overlay) 2.dp else 4.dp),
    ) {
        // Separate column for the time: wrapped text starts under the name, not under the time.
        if (label != null) {
            ChatTime(message.relSec, label, Modifier.alignByBaseline().padding(end = 8.dp).widthIn(min = 30.dp))
        }
        ChatText(
            text = text,
            modifier = Modifier.weight(1f).alignByBaseline(),
            color = MessageText,
            fontSize = (if (overlay) 12.sp else 13.5.sp) * scale,
            lineHeight = (if (overlay) 16.8.sp else 20.sp) * scale,
            inlineContent = inline,
            style = if (overlay) OverlayTextStyle else EvenLines,
        )
    }
}

/** Time of a chat row; in replay a click jumps there. */
@Composable
internal fun ChatTime(relSec: Double, label: String, modifier: Modifier = Modifier) {
    val text = remember(relSec, label) { buildAnnotatedString { timeTarget(relSec) { append(label) } } }
    ChatText(text, modifier, color = TimeColor, fontSize = 11.sp * LocalChatStyle.current.font.scale)
}

/**
 * System line as a card: color bar on the left, symbol in a circle, short label in the accent color,
 * text at full brightness (name bold) and below it the user's own message.
 */
@Composable
private fun NoticeRow(message: ChatMessage, overlay: Boolean, timeLabel: String) {
    val look = noticeLook(message.noticeKind ?: NoticeKind.Other)
    val body = remember(message, look) { noticeText(message, look) }
    val textStyle = if (overlay) OverlayTextStyle else TextStyle.Default
    val scale = LocalChatStyle.current.font.scale
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = if (overlay) 4.dp else 10.dp, bottom = if (overlay) 4.dp else 2.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(if (overlay) Color.Black.copy(alpha = 0.55f) else look.bar.copy(alpha = 0.13f))
            .drawBehind { drawRect(look.bar, size = Size(3.dp.toPx(), size.height)) }
            .padding(start = 12.dp, end = 10.dp, top = 9.dp, bottom = 9.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            modifier = Modifier
                .size(28.dp)
                .clip(CircleShape)
                .background(look.bar.copy(alpha = 0.24f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(look.icon, contentDescription = null, tint = look.fg, modifier = Modifier.size(16.dp))
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (look.label != null) {
                    Text(
                        look.label,
                        color = look.fg,
                        fontSize = 11.sp * scale,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.04.em,
                        style = textStyle,
                        modifier = Modifier.weight(1f),
                    )
                } else {
                    Spacer(Modifier.weight(1f))
                }
                if (!overlay) ChatTime(message.relSec, timeLabel)
            }
            ChatText(
                body,
                color = Vault.Text,
                fontSize = (if (overlay) 12.sp else 13.sp) * scale,
                lineHeight = (if (overlay) 16.8.sp else 18.2.sp) * scale,
                style = textStyle,
                modifier = Modifier.padding(top = 2.dp),
            )
            message.noticeMessage?.let { own ->
                ChatText(
                    remember(own) { buildAnnotatedString { appendChatText(own) } },
                    color = MessageText,
                    fontSize = (if (overlay) 12.sp else 13.sp) * scale,
                    lineHeight = (if (overlay) 16.8.sp else 18.2.sp) * scale,
                    style = textStyle,
                    modifier = Modifier
                        .padding(top = 6.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color.White.copy(alpha = 0.06f))
                        .padding(horizontal = 8.dp, vertical = 5.dp),
                )
            }
        }
    }
}

/** Appearance per alert type: bar/circle color, lighter foreground color, symbol, short label. */
private data class NoticeLook(val bar: Color, val fg: Color, val icon: ImageVector, val label: String?)

private fun noticeLook(kind: NoticeKind): NoticeLook = when (kind) {
    NoticeKind.Sub -> NoticeLook(Color(0xFF9147FF), Color(0xFFC3A6FF), VaultIcons.Star, "SUB")
    NoticeKind.Gift -> NoticeLook(Color(0xFFE15BB5), Color(0xFFF7A8DC), VaultIcons.Gift, "GIFT")
    NoticeKind.Raid -> NoticeLook(Vault.Live, Color(0xFFFF8E9B), VaultIcons.Users, "RAID")
    NoticeKind.Streak -> NoticeLook(Color(0xFFF59E0B), Color(0xFFFCD38A), VaultIcons.Flame, "STREAK")
    NoticeKind.Announcement -> NoticeLook(Color(0xFF8FA3B8), Color(0xFFC9D6E3), VaultIcons.Megaphone, "ANNOUNCEMENT")
    NoticeKind.Other -> NoticeLook(Vault.AvatarBorder, Vault.Text2, VaultIcons.Info, null)
    NoticeKind.Ban -> NoticeLook(Color(0xFFE5484D), Color(0xFFFF9C9F), VaultIcons.Shield, "BANNED")
    NoticeKind.Timeout -> NoticeLook(Color(0xFFF97316), Color(0xFFFDBA74), VaultIcons.Shield, "TIMEOUT")
    NoticeKind.Deleted -> NoticeLook(Color(0xFF8B8B9A), Color(0xFFC8C8D2), VaultIcons.CloseLine, "DELETED")
    NoticeKind.Cleared -> NoticeLook(Color(0xFF8B8B9A), Color(0xFFC8C8D2), VaultIcons.CloseLine, "CHAT CLEARED")
}

/** Alert text; if it starts with the user's name, the name is set bold in the accent color. */
private fun noticeText(message: ChatMessage, look: NoticeLook): AnnotatedString = buildAnnotatedString {
    val text = message.text
    val user = message.user
    if (user.isNotBlank() && text.startsWith(user, ignoreCase = true)) {
        userTarget(user) {
            withStyle(SpanStyle(color = look.fg, fontWeight = FontWeight.Bold)) { append(text.substring(0, user.length)) }
        }
        appendChatText(text.substring(user.length))
    } else {
        appendChatText(text)
    }
}

/** Builds AnnotatedString and inline content once per message; emotes and badges get their own IDs. */
private fun buildMessage(
    message: ChatMessage,
    badgeImages: ChatBadges,
    emoteSize: TextUnit,
    density: Density,
): Pair<AnnotatedString, Map<String, InlineTextContent>> {
    val inline = LinkedHashMap<String, InlineTextContent>()
    val annotated = buildAnnotatedString {
        appendBadges(message.badges, badgeImages, inline, density)
        userTarget(message.user) {
            withStyle(SpanStyle(color = nameColor(message.color, message.user), fontWeight = FontWeight.Bold)) {
                append(message.user)
            }
        }
        withStyle(SpanStyle(color = Vault.Text2)) { append(": ") }
        appendSegments(message, emoteSize, inline)
    }
    return annotated to inline
}

/** Badges before the name; after the last one the gap is larger. */
internal fun AnnotatedString.Builder.appendBadges(
    badges: List<ChatBadge>,
    badgeImages: ChatBadges,
    inline: MutableMap<String, InlineTextContent>,
    density: Density,
) = badges.forEachIndexed { index, badge ->
    val gapAfterDp = if (index == badges.lastIndex) 6f else 3f
    appendBadge(badge, badgeImages.imageFor(badge), gapAfterDp, inline, index, density)
}

/** Edge length of an emote in the text, matching the selected chat font size. */
@Composable
internal fun chatEmoteSize(): TextUnit = with(LocalDensity.current) { (EMOTE_DP * LocalChatStyle.current.font.scale).dp.toSp() }

/** Appends the message text: emotes as images (in [inline]), mentions and links clickable. */
internal fun AnnotatedString.Builder.appendSegments(
    message: ChatMessage,
    emoteSize: TextUnit,
    inline: MutableMap<String, InlineTextContent>,
) {
    message.segments().forEachIndexed { index, segment ->
        when (segment) {
            is ChatMessage.Segment.Text -> appendChatText(segment.text)
            is ChatMessage.Segment.Emote -> {
                val id = "emote-${segment.emote.id}-$index"
                inline[id] = InlineTextContent(Placeholder(emoteSize, emoteSize, PlaceholderVerticalAlign.Center)) {
                    AsyncImage(
                        model = sharpEmoteUrl(segment.emote.imageUrl),
                        contentDescription = segment.code,
                        filterQuality = FilterQuality.Medium,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                appendInlineContent(id, segment.code)
            }
        }
    }
}

/** Emote at double resolution: the single one (28 px) looks blurry on scaled screens. */
private fun sharpEmoteUrl(url: String): String = if (url.endsWith("/1.0")) url.removeSuffix("1.0") + "2.0" else url

/** Badge [BADGE_DP]; [gapAfterDp] is the gap to the next element (3 dp, 6 dp before the name). */
private fun AnnotatedString.Builder.appendBadge(
    badge: ChatBadge,
    imageUrl: String?,
    gapAfterDp: Float,
    inline: MutableMap<String, InlineTextContent>,
    index: Int,
    density: Density,
) {
    val totalDp = BADGE_DP + gapAfterDp
    val width = with(density) { totalDp.dp.toSp() }
    val height = with(density) { BADGE_DP.dp.toSp() }
    val id = "badge-$index"
    inline[id] = InlineTextContent(Placeholder(width, height, PlaceholderVerticalAlign.Center)) {
        Box(
            modifier = Modifier
                .width(totalDp.dp)
                .height(BADGE_DP.dp)
                .padding(end = gapAfterDp.dp),
        ) {
            if (imageUrl != null) {
                AsyncImage(
                    model = imageUrl,
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(4.dp)),
                    filterQuality = FilterQuality.Medium,
                )
            } else {
                BadgeFallback(badge.setId)
            }
        }
    }
    appendInlineContent(id, "\uFFFC")
}

/** Placeholder tile without image: gradient per set, star 12 dp. */
@Composable
private fun BadgeFallback(setId: String) {
    val (from, to) = badgeGradient(setId)
    Box(
        modifier = Modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(4.dp))
            .background(Brush.linearGradient(listOf(from, to))),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = StarIcon,
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(12.dp),
        )
    }
}

private fun badgeGradient(setId: String): Pair<Color, Color> = when (setId) {
    "broadcaster" -> Color(0xFFFF667F) to Color(0xFFD92352)
    "moderator" -> Color(0xFF4ADE80) to Color(0xFF159447)
    "subscriber", "founder" -> Color(0xFFA78BFA) to Color(0xFF6D4EE8)
    else -> Color(0xFF3B3B44) to Color(0xFF24242B)
}

private val StarIcon: ImageVector = ImageVector.Builder(
    name = "badge-star",
    defaultWidth = 24.dp,
    defaultHeight = 24.dp,
    viewportWidth = 24f,
    viewportHeight = 24f,
).addPath(
    pathData = PathParser().parsePathString(
        "m12 2.8 2.7 5.4 5.9.9-4.3 4.2 1 5.9-5.3-2.8-5.3 2.8 1-5.9-4.3-4.2 5.9-.9L12 2.8Z",
    ).toNodes(),
    fill = SolidColor(Color.White),
).build()

/** Timestamp H:MM:SS from VOD start; the hour is always included, otherwise the text would shift after the first hour. */
private fun formatTimestamp(relSec: Double): String {
    val total = relSec.toLong().coerceAtLeast(0L)
    val hours = total / 3600
    val minutes = (total % 3600) / 60
    val seconds = total % 60
    return "%d:%02d:%02d".format(Locale.ROOT, hours, minutes, seconds)
}

/** Name color from #RRGGBB; without its own color, [user] gets a fixed one from [NameColors]. Too-dark ones are lightened. */
internal fun nameColor(hex: String?, user: String): Color {
    val parsed = hex
        ?.takeIf { it.length == 7 && it[0] == '#' }
        ?.substring(1)
        ?.toIntOrNull(16)
        ?.let { Color(0xFF000000L or it.toLong()) }
        ?: NameColors[Math.floorMod(user.lowercase(Locale.ROOT).hashCode(), NameColors.size)]
    return (0..10).asSequence().map { lerp(parsed, Color.White, it / 10f) }.first { it.luminance() >= MIN_NAME_LUMINANCE }
}

/** Darker than the speech bubbles so they stand out. */
internal val PaneBackground get() = Vault.Background

/** Readability over a bright video picture: dark, soft shadow. */
private val OverlayTextStyle = TextStyle(
    shadow = Shadow(color = Color.Black.copy(alpha = 0.9f), offset = Offset(0f, 1.5f), blurRadius = 4f),
)
internal val OverlayChatTextStyle = OverlayTextStyle
internal val MessageText = Color(0xFFEFEFF1)
internal val HighlightBar = Color(0xFFF59E0B)
private val HighlightBackground = Color(0xFFF59E0B).copy(alpha = 0.12f)

/** Colors for names without their own Twitch color. */
private val NameColors = listOf(
    Color(0xFFB794FF), Color(0xFF6CB6FF), Color(0xFF5FD3BC), Color(0xFF8BD450),
    Color(0xFFF2C14E), Color(0xFFFF9F68), Color(0xFFFF7E8A), Color(0xFFF48FD0),
)

/** From this luminance on, a name on the dark chat surface has at least 4.5:1 contrast. */
private const val MIN_NAME_LUMINANCE = 0.24f

/** First and last lines also get full line height: even spacing, larger click target. */
internal val EvenLines = TextStyle(lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None))

internal val ChatListPadding = PaddingValues(start = 10.dp, top = 8.dp, end = 10.dp, bottom = 12.dp)
private val HintColor get() = Vault.TextMuted
private val TimeColor get() = Vault.TextMuted
private val ErrorColor = Vault.Live

private const val EMOTE_DP = 26
private const val BADGE_DP = 18

/** Mouse wheel up (does not emit a DragInteraction) – stop jumping chat to the bottom. */
@OptIn(ExperimentalComposeUiApi::class)
internal fun Modifier.onWheelUp(action: () -> Unit): Modifier =
    onPointerEvent(PointerEventType.Scroll, PointerEventPass.Initial) { event ->
        if (event.changes.any { it.scrollDelta.y < 0f }) action()
    }
