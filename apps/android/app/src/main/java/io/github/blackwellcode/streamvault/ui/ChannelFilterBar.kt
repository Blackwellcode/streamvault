package io.github.blackwellcode.streamvault.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Sort and status bar on a channel screen: sort toggle and search icon on top, horizontally
 * scrollable status chips below. Tapping the search icon opens the search field in place; the close button
 * closes it again. [focusSearch] opens the keyboard once, reported via [onSearchFocused].
 */
@Composable
fun ChannelFilterBar(
    query: String,
    onQueryChange: (String) -> Unit,
    searchOpen: Boolean,
    onSearchOpen: () -> Unit,
    onSearchClose: () -> Unit,
    focusSearch: Boolean,
    onSearchFocused: () -> Unit,
    status: VodStatus,
    onStatusChange: (VodStatus) -> Unit,
    newestFirst: Boolean,
    onSort: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    searchLabel: String = "Search this channel",
) {
    val pillShape = RoundedCornerShape(24.dp)
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (searchOpen) {
                val focus = remember { FocusRequester() }
                LaunchedEffect(focusSearch) {
                    if (focusSearch) {
                        focus.requestFocus()
                        onSearchFocused()
                    }
                }
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .clip(pillShape)
                        .background(Vault.SurfaceElevated)
                        .border(1.dp, Vault.Border, pillShape),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    BasicTextField(
                        value = query,
                        onValueChange = onQueryChange,
                        singleLine = true,
                        textStyle = TextStyle(color = Vault.Text, fontSize = 14.sp),
                        cursorBrush = SolidColor(Vault.AccentBright),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(
                            onSearch = {
                                keyboardController?.hide()
                                focusManager.clearFocus()
                            },
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .focusRequester(focus),
                        decorationBox = { field ->
                            Row(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(start = 14.dp, end = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    imageVector = VaultIcons.Search,
                                    contentDescription = null,
                                    tint = Vault.Text2,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(Modifier.width(10.dp))
                                Box(
                                    modifier = Modifier.weight(1f),
                                    contentAlignment = Alignment.CenterStart,
                                ) {
                                    if (query.isEmpty()) {
                                        Text(
                                            text = searchLabel,
                                            color = Vault.TextMuted,
                                            fontSize = 14.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    field()
                                }
                            }
                        },
                    )
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clickable(role = Role.Button, onClick = onSearchClose),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = VaultIcons.CloseLine,
                            contentDescription = "Close search",
                            tint = Vault.Text2,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            } else {
                val sortLabel = if (newestFirst) "Newest first" else "Oldest first"
                Box(
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp)
                        .height(48.dp)
                        .clip(pillShape)
                        .background(Vault.SurfaceElevated)
                        .border(1.dp, Vault.Border, pillShape)
                        .clickable(
                            role = Role.Button,
                            onClick = { onSort(!newestFirst) },
                        )
                        .padding(horizontal = 14.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = sortLabel,
                        color = Vault.Text,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                    )
                }
                Spacer(Modifier.weight(1f))
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(pillShape)
                        .background(Vault.SurfaceElevated)
                        .border(1.dp, Vault.Border, pillShape)
                        .clickable(role = Role.Button, onClick = onSearchOpen),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = VaultIcons.Search,
                        contentDescription = searchLabel,
                        tint = Vault.Text2,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            VodStatus.entries.forEach { option ->
                StatusChip(
                    label = option.label,
                    selected = option == status,
                    onClick = { onStatusChange(option) },
                )
            }
        }
    }
}

@Composable
internal fun StatusChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(24.dp)
    Box(
        modifier = Modifier
            .defaultMinSize(minWidth = 48.dp)
            .height(48.dp)
            .clip(shape)
            .background(if (selected) Vault.Accent else Vault.SurfaceElevated)
            .border(1.dp, if (selected) Vault.Accent else Vault.Border, shape)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (selected) Vault.Heading else Vault.Text2,
            fontSize = 14.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
        )
    }
}
