package io.github.blackwellcode.streamvault.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import io.github.blackwellcode.streamvault.chat.ChatIndex
import io.github.blackwellcode.streamvault.chat.ChatLine
import io.github.blackwellcode.streamvault.chat.LocalChatFilter

/** Search field of the chat replay; only visible while searching (otherwise [ChatSearchButton]). */
@Composable
internal fun ChatSearchBar(
    query: String,
    onQuery: (String) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val focus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    LaunchedEffect(Unit) { if (query.isEmpty()) focus.requestFocus() }
    Row(modifier.fillMaxWidth().height(48.dp).background(Vault.Surface), verticalAlignment = Alignment.CenterVertically) {
        BasicTextField(
            value = query,
            onValueChange = onQuery,
            singleLine = true,
            textStyle = TextStyle(color = Vault.Text, fontSize = 15.sp),
            cursorBrush = SolidColor(Vault.AccentBright),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
            modifier = Modifier.weight(1f).padding(start = 14.dp).focusRequester(focus),
            decorationBox = { field ->
                Box {
                    if (query.isEmpty()) Text("Search chat", color = Vault.TextMuted, fontSize = 15.sp)
                    field()
                }
            },
        )
        Box(Modifier.size(48.dp).clickable(role = Role.Button, onClick = onClose), contentAlignment = Alignment.Center) {
            Icon(VaultIcons.CloseLine, contentDescription = "Close search", tint = Vault.Text2, modifier = Modifier.size(18.dp))
        }
    }
}

/** Round magnifier over the chat; opens the search field. */
@Composable
internal fun ChatSearchButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(Vault.SurfaceElevated.copy(alpha = 0.9f))
                .border(1.dp, Vault.Border, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(VaultIcons.Search, contentDescription = "Search chat", tint = Vault.Text2, modifier = Modifier.size(18.dp))
        }
    }
}

/** Line above the hits; [hits] null = the search has not finished yet. */
internal fun searchCountText(hits: Int?): String = when {
    hits == null -> "Searching …"
    hits >= ChatIndex.SEARCH_LIMIT -> "First ${ChatIndex.SEARCH_LIMIT} hits"
    else -> "$hits hits"
}

/** Chat search hit; tapping jumps [JUMP_LEAD_SEC] before the message. */
@Composable
internal fun ChatSearchResults(
    index: ChatIndex,
    query: String,
    onJump: (positionMs: Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val filter = LocalChatFilter.current
    // Hidden users and bots are also missing from the hits, as in the replay.
    val currentIndex by rememberUpdatedState(index)
    // null = no result yet; otherwise “0 hits” would show before the first search has finished.
    val found by produceState<List<ChatLine>?>(null, query, filter) {
        // Do not search for every letter while typing.
        delay(SEARCH_DEBOUNCE_MS)
        // The index grows block by block: refresh hits at most once per [INDEX_REFRESH_MS].
        snapshotFlow { currentIndex }.collect { index ->
            // Long replays have hundreds of thousands of lines: do not search on the UI thread.
            value = withContext(Dispatchers.Default) {
                val context = currentCoroutineContext()
                index.search(
                    query,
                    accept = { !filter.hidesLine(it.user, it.text, it.isNotice) },
                    checkActive = { context.ensureActive() },
                )
            }
            delay(INDEX_REFRESH_MS)
        }
    }
    val hits = found.orEmpty()
    Column(modifier.fillMaxSize().background(Vault.Background)) {
        val count = searchCountText(found?.size)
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
                ChatLineMenu(hit.user, hit.text, hit.relSec, hit.isNotice, onClick = { onJump(jumpPositionMs(hit.relSec)) }) {
                    SearchHitRow(hit, query.trim())
                }
            }
        }
    }
}

@Composable
private fun SearchHitRow(hit: ChatLine, query: String) {
    val text = remember(hit, query) {
        buildAnnotatedString {
            withStyle(SpanStyle(color = Vault.AccentBright, fontSize = 11.sp, fontFamily = FontFamily.Monospace)) {
                append(formatTimestamp(hit.relSec))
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
        color = Vault.Text2,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 10.dp),
    )
}

/** Jump target for a hit: a little before the message, never before 0. */
internal fun jumpPositionMs(relSec: Double): Long = ((relSec - JUMP_LEAD_SEC).coerceAtLeast(0.0) * 1000).toLong()

private const val JUMP_LEAD_SEC = 3.0

private const val SEARCH_DEBOUNCE_MS = 150L

/** How often at most search and highlights recompute while the chat index is still loading. */
internal const val INDEX_REFRESH_MS = 1_000L
