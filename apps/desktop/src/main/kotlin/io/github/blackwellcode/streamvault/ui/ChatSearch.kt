package io.github.blackwellcode.streamvault.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import io.github.blackwellcode.streamvault.desktop.chat.ChatIndex
import io.github.blackwellcode.streamvault.desktop.chat.ChatLine
import io.github.blackwellcode.streamvault.desktop.chat.LocalChatFilter

/**
 * Chat replay with search behind a magnifying glass: the search field is shown only while [open] is true.
 * Without [available] (no chat loaded yet), the magnifying glass is hidden too.
 */
@Composable
internal fun SearchableChat(
    available: Boolean,
    open: Boolean,
    query: String,
    onOpen: () -> Unit,
    onClose: () -> Unit,
    onQuery: (String) -> Unit,
    onFocusChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    // Only clicking the magnifying glass grabs focus; if chat reappears with search open, the player keeps it.
    var grabFocus by remember { mutableStateOf(false) }
    Column(modifier) {
        if (available && open) {
            val field = remember { FocusRequester() }
            ChatSearchField(
                query = query,
                onQuery = onQuery,
                onFocusChange = onFocusChange,
                onLeave = onClose,
                modifier = Modifier.fillMaxWidth().padding(8.dp).focusRequester(field),
            )
            Box(Modifier.fillMaxWidth().height(1.dp).background(Vault.Border))
            LaunchedEffect(Unit) {
                if (grabFocus) field.requestFocus()
                grabFocus = false
            }
        }
        Box(Modifier.weight(1f)) {
            content()
            if (available && !open) {
                SearchButton(Modifier.align(Alignment.TopEnd).padding(8.dp)) {
                    grabFocus = true
                    onOpen()
                }
            }
        }
    }
}

@Composable
private fun SearchButton(modifier: Modifier, onClick: () -> Unit) {
    HoverHint("Search chat", modifier) {
        Box(
            Modifier
                .size(32.dp)
                .clip(CircleShape)
                .background(Vault.SurfaceElevated.copy(alpha = 0.9f))
                .border(1.dp, Vault.Border, CircleShape)
                .quietClick(onClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(VaultIcons.Search, contentDescription = "Search chat", tint = Vault.Text2, modifier = Modifier.size(16.dp))
        }
    }
}

/**
 * Search field above the chat replay. Esc clears the search, a second Esc closes it ([onLeave]), as does the close button.
 * [onFocusChange] reports whether the field has focus; player shortcuts must stay inactive while it does.
 */
@Composable
internal fun ChatSearchField(
    query: String,
    onQuery: (String) -> Unit,
    onFocusChange: (Boolean) -> Unit,
    onLeave: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // Clear focus when the field disappears (chat hidden), otherwise player shortcuts would stay blocked.
    DisposableEffect(Unit) { onDispose { onFocusChange(false) } }
    BasicTextField(
        value = query,
        onValueChange = onQuery,
        singleLine = true,
        textStyle = TextStyle(color = Vault.Text, fontSize = 13.sp),
        cursorBrush = SolidColor(Vault.AccentBright),
        modifier = modifier
            .onFocusChanged { onFocusChange(it.isFocused) }
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown || event.key != Key.Escape) return@onPreviewKeyEvent false
                if (query.isNotEmpty()) onQuery("") else onLeave()
                true
            },
        decorationBox = { field ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(Vault.Background)
                    .border(1.dp, Vault.Border, RoundedCornerShape(8.dp))
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(VaultIcons.Search, contentDescription = null, tint = Vault.Text2, modifier = Modifier.size(15.dp))
                Box(Modifier.weight(1f).padding(start = 8.dp)) {
                    if (query.isEmpty()) Text("Search chat", color = Vault.Text2, fontSize = 13.sp)
                    field()
                }
                val close = {
                    onQuery("")
                    onLeave()
                }
                Box(Modifier.clip(RoundedCornerShape(6.dp)).quietClick(close).padding(6.dp)) {
                    Icon(
                        VaultIcons.Close,
                        contentDescription = "Close search",
                        tint = Vault.TextMuted,
                        modifier = Modifier.size(15.dp),
                    )
                }
            }
        },
    )
}

/** Chat search result; clicking jumps [JUMP_LEAD_SEC] before the message. */
@Composable
internal fun ChatSearchResults(
    index: ChatIndex,
    query: String,
    onJump: (positionMs: Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val filter = LocalChatFilter.current
    // Hidden users and bots are also missing from the hits, as in the replay.
    val found by produceState<List<ChatLine>?>(null, index, query, filter) {
        // Do not search for every letter while typing.
        delay(SEARCH_DEBOUNCE_MS)
        // Long replays have hundreds of thousands of lines: do not search on the UI thread.
        value = withContext(Dispatchers.Default) {
            val context = currentCoroutineContext()
            index.search(
                query,
                accept = { it.isNotice || !filter.hidesUser(it.user) },
                checkActive = { context.ensureActive() },
            )
        }
    }
    Column(modifier.fillMaxSize().background(Vault.Surface)) {
        val hits = found.orEmpty()
        val count = if (found == null) "Search …" else if (hits.size >= ChatIndex.SEARCH_LIMIT) "${ChatIndex.SEARCH_LIMIT}+ results" else "${hits.size} hits"
        val progress = if (index.complete) "" else " · searched ${index.loadedChunks}/${index.totalChunks}"
        Text(
            count + progress,
            color = Vault.TextMuted,
            fontSize = 11.sp,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
        )
        val keyedHits = remember(hits) {
            val duplicates = mutableMapOf<String, Int>()
            hits.map { hit ->
                val base = "${hit.relSec}|${hit.user}|${hit.text.hashCode()}"
                val suffix = duplicates.getOrDefault(base, 0)
                duplicates[base] = suffix + 1
                hit to "$base|$suffix"
            }
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
            items(keyedHits, key = { it.second }) { (hit, _) ->
                ChatLineMenu(hit.user, hit.text, hit.relSec) { SearchHitRow(hit, query.trim()) { onJump(jumpPositionMs(hit.relSec)) } }
            }
        }
    }
}

@Composable
private fun SearchHitRow(hit: ChatLine, query: String, onClick: () -> Unit) {
    val text = remember(hit, query) {
        buildAnnotatedString {
            withStyle(SpanStyle(color = Vault.AccentBright, fontSize = 11.sp)) {
                append(formatPlayerTime((hit.relSec * 1000).toLong()))
            }
            append("  ")
            userTarget(hit.user) {
                withStyle(SpanStyle(color = Vault.Text, fontWeight = FontWeight.Bold)) { append(hit.user) }
            }
            append(": ")
            var pos = 0
            var found = hit.text.indexOf(query, ignoreCase = true)
            while (query.isNotEmpty() && found >= 0) {
                append(hit.text.substring(pos, found))
                pos = found + query.length
                withStyle(SpanStyle(color = Vault.Text, background = Vault.Accent.copy(alpha = 0.35f))) { append(hit.text.substring(found, pos)) }
                found = hit.text.indexOf(query, pos, ignoreCase = true)
            }
            append(hit.text.substring(pos))
        }
    }
    ChatText(
        text,
        idleCursor = PointerIcon.Hand,
        color = Vault.Text2,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        modifier = Modifier
            .fillMaxWidth()
            .quietClick(onClick)
            .padding(horizontal = 12.dp, vertical = 5.dp),
    )
}

/** Jump target for a hit: a little before the message, never before 0. */
internal fun jumpPositionMs(relSec: Double): Long = ((relSec - JUMP_LEAD_SEC).coerceAtLeast(0.0) * 1000).toLong()

private const val JUMP_LEAD_SEC = 3.0

private const val SEARCH_DEBOUNCE_MS = 150L
