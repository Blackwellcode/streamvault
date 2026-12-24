package io.github.blackwellcode.streamvault.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** Search field with magnifier and clear button; the same in search and local VODs. */
@Composable
internal fun SearchField(value: String, onValueChange: (String) -> Unit, placeholder: String, modifier: Modifier = Modifier) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = true,
        shape = RoundedCornerShape(12.dp),
        placeholder = { Text(placeholder) },
        // Set the spacing yourself: without a minimum size for switches (see StreamVaultTheme) the icon sticks to the edge.
        leadingIcon = {
            Icon(VaultIcons.Search, contentDescription = null, tint = Vault.Text2,
                modifier = Modifier.padding(start = 14.dp, end = 4.dp).size(20.dp))
        },
        trailingIcon = if (value.isEmpty()) null else {
            { IconAction(VaultIcons.CloseLine, "Clear search", { onValueChange("") }) }
        },
        modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth().then(modifier),
    )
}
