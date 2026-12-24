package io.github.blackwellcode.streamvault.ui

import androidx.compose.foundation.ContextMenuArea
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.ContextMenuState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import java.util.Locale
import io.github.blackwellcode.streamvault.desktop.chat.LocalChatFilter
import io.github.blackwellcode.streamvault.platform.Log
import java.awt.Desktop
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.io.IOException
import java.net.URI
import java.net.URISyntaxException
import kotlin.concurrent.thread

/** What a click in the chat triggers. Without [jumpTo] (live), timestamps are not clickable. */
class ChatActions(
    val showUser: (user: String) -> Unit,
    val jumpTo: ((relSec: Double) -> Unit)? = null,
)

/** Click targets of the chat; null = display only (overlay). */
val LocalChatActions = staticCompositionLocalOf<ChatActions?> { null }

/** Permanently hides a user (true) or shows them again (false); null where this is not possible. */
val LocalHideChatUser = staticCompositionLocalOf<((user: String, hidden: Boolean) -> Unit)?> { null }

/** Part of a chat text: plain text, a mention (@name) or a web address. */
internal sealed interface ChatTextPart {
    val text: String

    data class Plain(override val text: String) : ChatTextPart
    data class Mention(override val text: String, val user: String) : ChatTextPart
    data class Link(override val text: String) : ChatTextPart
}

/** Splits [text] into text, mentions and web addresses; together the parts make up [text] again. */
internal fun chatTextParts(text: String): List<ChatTextPart> {
    val out = mutableListOf<ChatTextPart>()
    var pos = 0
    for (match in LinkOrMention.findAll(text)) {
        val mention = match.groupValues[1]
        val shown = if (mention.isNotEmpty()) match.value else trimLinkEnd(match.value)
        if (mention.isEmpty() && chatLinkUri(shown) == null) continue
        if (match.range.first > pos) out += ChatTextPart.Plain(text.substring(pos, match.range.first))
        out += if (mention.isNotEmpty()) ChatTextPart.Mention(shown, mention) else ChatTextPart.Link(shown)
        pos = match.range.first + shown.length
    }
    if (pos < text.length) out += ChatTextPart.Plain(text.substring(pos))
    return out
}

/** Endings for which an address without “www.” also counts as a link; kept short so that “Hallo.Wie” does not become one. */
private const val LINK_TLDS = "tv|com|de|at|ch|net|org|gg|be|eu|io|app|site|info"

private val LinkOrMention = Regex(
    """(?<![\p{L}\p{N}_])(?:https?://|www\.)[^\s<>"]+""" +
        """|(?<![\p{L}\p{N}_@.:/-])(?:[a-z0-9][a-z0-9-]*\.)+(?:$LINK_TLDS)(?::\d{1,5})?(?![\p{L}\p{N}_@-]|\.[\p{L}\p{N}])(?:/[^\s<>"]*)?""" +
        """|(?<![\p{L}\p{N}_@])@([A-Za-z0-9_]{2,25})(?![\p{L}\p{N}_])""",
    RegexOption.IGNORE_CASE,
)

/** Punctuation after an address belongs to the sentence; “)” stays if the address itself opens a bracket. */
private fun trimLinkEnd(link: String): String =
    link.trimEnd { it in ".,!?;:'…]}»“”„" || (it == ')' && '(' !in link) }

/**
 * Address to open in the browser; only http and https. Addresses with a login part (“https://twitch.tv@fremd.de”)
 * pretend to point elsewhere and are rejected.
 */
internal fun chatLinkUri(link: String): URI? {
    val full = (if (HasScheme.containsMatchIn(link)) link else "https://$link").let { url ->
        // People also type characters in path and query that must not appear there (“?q=50%”): encode them.
        val path = url.indexOfAny(charArrayOf('/', '?', '#'), startIndex = url.indexOf("://") + 3)
        if (path < 0) url else url.take(path) + url.drop(path).replace(NotAllowedInUri) { "%%%02X".format(Locale.ROOT, it.value[0].code) }
    }
    val uri = try {
        URI(full)
    } catch (_: URISyntaxException) {
        return null // not a valid address: stays plain text
    }
    // Without a dot (“www”), it is not an address on the web.
    if ('.' !in uri.host.orEmpty()) return null
    val webScheme = uri.scheme.equals("http", true) || uri.scheme.equals("https", true)
    return uri.takeIf { webScheme && !it.host.isNullOrBlank() && it.userInfo == null }
}

private val HasScheme = Regex("^[a-z][a-z0-9+-]*:", RegexOption.IGNORE_CASE)
private val NotAllowedInUri = Regex("""[|\[\]{}^`\\]|%(?![0-9A-Fa-f]{2})""")

/** Twitch profile for a sign-in name; null for names that cannot be a Twitch login. */
internal fun twitchProfileUri(user: String): URI? =
    user.takeIf(TwitchLogin::matches)?.let { URI("https://www.twitch.tv/${it.lowercase()}") }

private val TwitchLogin = Regex("[A-Za-z0-9_]{2,25}")

/** Opens the address in the default browser; tests replace this, otherwise real tabs would open there. */
@Volatile
internal var browse: (URI) -> Unit = { Desktop.getDesktop().browse(it) }

internal fun openInBrowser(uri: URI) {
    // Starting the browser can hang; not in the drawing thread.
    thread(isDaemon = true, name = "open-browser") {
        try {
            browse(uri)
        } catch (e: IOException) {
            Log.e(TAG, "Could not open browser", e)
        } catch (e: UnsupportedOperationException) {
            Log.e(TAG, "Browser cannot be opened on this system", e)
        }
    }
}

private fun copyToClipboard(text: String) {
    try {
        Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null)
    } catch (e: IllegalStateException) {
        Log.e(TAG, "Clipboard is currently busy", e)
    }
}

/** Appends [text]; mentions and web addresses are highlighted and clickable. */
internal fun AnnotatedString.Builder.appendChatText(text: String) {
    for (part in chatTextParts(text)) when (part) {
        is ChatTextPart.Plain -> append(part.text)
        is ChatTextPart.Mention -> clickTarget(TAG_USER, part.user) {
            withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(part.text) }
        }
        is ChatTextPart.Link -> clickTarget(TAG_LINK, part.text) {
            withStyle(SpanStyle(color = Vault.AccentBright, textDecoration = TextDecoration.Underline)) { append(part.text) }
        }
    }
}

/** Whatever [block] appends shows the user [user] when clicked. */
internal fun AnnotatedString.Builder.userTarget(user: String, block: AnnotatedString.Builder.() -> Unit) {
    if (user.isBlank()) block() else clickTarget(TAG_USER, user, block)
}

/** Whatever [block] appends jumps to position [relSec] when clicked. */
internal fun AnnotatedString.Builder.timeTarget(relSec: Double, block: AnnotatedString.Builder.() -> Unit) =
    clickTarget(TAG_TIME, relSec.toString(), block)

private fun AnnotatedString.Builder.clickTarget(tag: String, value: String, block: AnnotatedString.Builder.() -> Unit) {
    pushStringAnnotation(tag, value)
    block()
    pop()
}

/**
 * Text with clickable parts (see [userTarget], [timeTarget], [appendChatText]). Deliberately without `LinkAnnotation`:
 * their parts take keyboard focus away from the player as soon as they are clicked.
 */
@Composable
internal fun ChatText(
    text: AnnotatedString,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    fontSize: TextUnit = TextUnit.Unspecified,
    lineHeight: TextUnit = TextUnit.Unspecified,
    inlineContent: Map<String, InlineTextContent> = emptyMap(),
    style: TextStyle = TextStyle.Default,
    idleCursor: PointerIcon = PointerIcon.Default,
) {
    val actions = LocalChatActions.current
    val currentActions by rememberUpdatedState(actions)
    val layout = remember { arrayOfNulls<TextLayoutResult>(1) }
    var overTarget by remember { mutableStateOf(false) }
    val interactive = if (actions == null) Modifier else Modifier
        .pointerHoverIcon(if (overTarget) PointerIcon.Hand else idleCursor)
        .pointerInput(text) {
            fun hit(position: Offset) =
                layout[0]?.let { text.targetAt(it, position) }?.takeIf { currentActions?.handles(it) == true }
            awaitPointerEventScope {
                var pressed: AnnotatedString.Range<String>? = null
                while (true) {
                    val event = awaitPointerEvent()
                    val change = event.changes.firstOrNull() ?: continue
                    when (event.type) {
                        PointerEventType.Enter, PointerEventType.Move -> overTarget = hit(change.position) != null
                        PointerEventType.Exit -> overTarget = false
                        // The target applies from pressing down: if the chat keeps running until release, the click still hits.
                        PointerEventType.Press -> {
                            pressed = if (event.buttons.isPrimaryPressed && !change.isConsumed) hit(change.position) else null
                            // A hit target takes precedence: the row around it (search hit) should not also jump.
                            if (pressed != null) change.consume()
                        }
                        PointerEventType.Release -> {
                            val over = hit(change.position)
                            pressed?.takeIf {
                                over != null && over.tag == it.tag && over.item == it.item &&
                                    over.start == it.start && over.end == it.end
                            }?.let { currentActions?.run(it) }
                            pressed = null
                        }
                    }
                }
            }
        }
    Text(
        text = text,
        modifier = modifier.then(interactive),
        color = color,
        fontSize = fontSize,
        lineHeight = lineHeight,
        inlineContent = inlineContent,
        onTextLayout = { layout[0] = it },
        style = style,
    )
}

/** Clickable range at [position]; empty area next to the text does not count. */
private fun AnnotatedString.targetAt(layout: TextLayoutResult, position: Offset): AnnotatedString.Range<String>? {
    if (layout.layoutInput.text.length != length) return null // Text just changed, not yet set anew
    val cursor = layout.getOffsetForPosition(position)
    // The insertion point is before or after the character hit.
    val index = listOf(cursor, cursor - 1).firstOrNull { it in 0 until length && layout.getBoundingBox(it).contains(position) }
        ?: return null
    return getStringAnnotations(index, index + 1).firstOrNull { it.tag in ClickTags }
}

private fun ChatActions.handles(target: AnnotatedString.Range<String>): Boolean =
    target.tag != TAG_TIME || jumpTo != null

private fun ChatActions.run(target: AnnotatedString.Range<String>) {
    when (target.tag) {
        TAG_USER -> showUser(target.item)
        TAG_TIME -> target.item.toDoubleOrNull()?.let { jumpTo?.invoke(it) }
        TAG_LINK -> chatLinkUri(target.item)?.let(::openInBrowser)
    }
}

/** Chat row with right-click menu; the row under the mouse is slightly highlighted. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun ChatLineMenu(
    user: String,
    text: String,
    relSec: Double,
    isNotice: Boolean = false,
    content: @Composable () -> Unit,
) {
    val actions = LocalChatActions.current
    val hidden = user.lowercase() in LocalChatFilter.current.hiddenUsers
    val menu = remember { ContextMenuState() }
    // If the chat keeps running, the row including the open menu would scroll out of view.
    val openMenus = LocalOpenChatMenus.current
    if (openMenus != null && menu.status is ContextMenuState.Status.Open) {
        DisposableEffect(openMenus) {
            openMenus.intValue++
            onDispose { openMenus.intValue-- }
        }
    }
    val hideUser = LocalHideChatUser.current
    ContextMenuArea(
        items = {
            buildList {
                val link = chatTextParts(text).firstNotNullOfOrNull { part -> (part as? ChatTextPart.Link)?.let { chatLinkUri(it.text) } }
                if (link != null) {
                    add(ContextMenuItem("Open link") { openInBrowser(link) })
                    add(ContextMenuItem("Copy link") { copyToClipboard(link.toString()) })
                }
                actions?.jumpTo?.let { jump -> add(ContextMenuItem("Play from here") { jump(relSec) }) }
                add(ContextMenuItem("Copy message") { copyToClipboard(if (user.isBlank()) text else "$user: $text") })
                if (user.isNotBlank()) {
                    actions?.let { add(ContextMenuItem("All messages from $user") { it.showUser(user) }) }
                    add(ContextMenuItem("Copy name") { copyToClipboard(user) })
                    twitchProfileUri(user)?.let { uri -> add(ContextMenuItem("Open Twitch profile") { openInBrowser(uri) }) }
                    // System lines (raid, subscription) remained despite hiding.
                    if (hideUser != null && !isNotice) {
                        add(ContextMenuItem(if (hidden) "Show messages from $user" else "Hide messages from $user") { hideUser(user, !hidden) })
                    }
                }
            }
        },
        state = menu,
        enabled = actions != null,
    ) {
        if (actions == null) {
            content()
        } else {
            var hovered by remember { mutableStateOf(false) }
            Box(
                Modifier
                    .onPointerEvent(PointerEventType.Enter) { hovered = true }
                    .onPointerEvent(PointerEventType.Exit) { hovered = false }
                    .drawBehind { if (hovered) drawRoundRect(HoverBackground, cornerRadius = CornerRadius(4.dp.toPx())) },
            ) { content() }
        }
    }
}

private val HoverBackground = Color.White.copy(alpha = 0.05f)

private const val TAG = "ChatInteraction"
private const val TAG_USER = "chat-user"
private const val TAG_TIME = "chat-time"
private const val TAG_LINK = "chat-link"
private val ClickTags = setOf(TAG_USER, TAG_TIME, TAG_LINK)
