package io.github.blackwellcode.streamvault.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.ScrollbarStyle
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
fun VerticalScrollbarFor(state: LazyListState, modifier: Modifier = Modifier) {
    VerticalScrollbar(rememberScrollbarAdapter(state), modifier, style = vaultScrollbarStyle())
}

@Composable
fun VerticalScrollbarFor(state: LazyGridState, modifier: Modifier = Modifier) {
    VerticalScrollbar(rememberScrollbarAdapter(state), modifier, style = vaultScrollbarStyle())
}

@Composable
fun VerticalScrollbarFor(state: ScrollState, modifier: Modifier = Modifier) {
    VerticalScrollbar(rememberScrollbarAdapter(state), modifier, style = vaultScrollbarStyle())
}

@Composable
private fun vaultScrollbarStyle() = ScrollbarStyle(
    minimalHeight = 16.dp,
    thickness = 8.dp,
    shape = androidx.compose.foundation.shape.RoundedCornerShape(4.dp),
    hoverDurationMillis = 300,
    unhoverColor = Vault.Border,
    hoverColor = Vault.AccentBright,
)
