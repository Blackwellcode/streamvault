@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package io.github.blackwellcode.streamvault.ui

import androidx.compose.foundation.TooltipArea
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Tooltip shown on mouse hover, in the theme colors. */
@Composable
internal fun HoverHint(text: String, modifier: Modifier = Modifier, content: @Composable () -> Unit) = TooltipArea(
    tooltip = {
        val shape = RoundedCornerShape(8.dp)
        Text(
            text,
            color = Vault.Text,
            fontSize = 12.sp,
            modifier = Modifier.clip(shape).background(Vault.SurfaceElevated).border(1.dp, Vault.Border, shape)
                .padding(horizontal = 10.dp, vertical = 6.dp),
        )
    },
    modifier = modifier,
    content = content,
)
