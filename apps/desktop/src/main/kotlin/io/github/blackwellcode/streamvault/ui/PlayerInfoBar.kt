package io.github.blackwellcode.streamvault.ui

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle

/** Meta line made of parts; highlighted parts appear in the channel colour. */
internal fun metaLine(parts: List<MetaPart>): AnnotatedString = buildAnnotatedString {
    parts.forEachIndexed { index, part ->
        if (index > 0) append(" · ")
        if (part.highlight) withStyle(SpanStyle(color = Vault.ChannelName)) { append(part.text) }
        else append(part.text)
    }
}
