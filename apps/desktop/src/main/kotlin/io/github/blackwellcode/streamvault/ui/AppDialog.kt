package io.github.blackwellcode.streamvault.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.dialog
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindow
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberDialogState

/**
 * Dialog over the whole window, also over the video. Replaces `Dialog`, `AlertDialog` and `ModalBottomSheet` from
 * Compose: they draw their overlay without bounds, and with `compose.layers.type=WINDOW` their window
 * thereby grows to 65535×65535 pixels and takes the app down with it (Compose 1.13.0). [Popup] does not have this bug.
 */
@Composable
fun AppDialog(onDismissRequest: () -> Unit, content: @Composable () -> Unit) {
    val dismiss by rememberUpdatedState(onDismissRequest)
    Popup(
        popupPositionProvider = remember { WindowOrigin },
        onDismissRequest = { dismiss() },
        properties = PopupProperties(focusable = true, dismissOnClickOutside = false),
    ) {
        Box(
            Modifier.fillMaxSize().background(Scrim).pointerInput(Unit) { detectTapGestures { dismiss() } },
            contentAlignment = Alignment.Center,
        ) {
            // Clicks next to the dialog's controls do not close it.
            Box(Modifier.semantics { dialog() }.pointerInput(Unit) { detectTapGestures {} }) {
                CompositionLocalProvider(LocalContentColor provides Vault.Text, content = content)
            }
        }
    }
}

/**
 * Dialog with video surface. The window of [AppDialog] is transparent, native surfaces stay white inside it;
 * therefore here a separate, opaque window centered over the app. Esc closes.
 */
@Composable
fun AppVideoDialog(title: String, width: Dp, onDismissRequest: () -> Unit, content: @Composable () -> Unit) {
    val owner = LocalAppWindow.current?.bounds
    val position = remember {
        // Otherwise Windows would place it centered on the main screen instead of over the app.
        owner?.let { WindowPosition((it.centerX.dp - width / 2), (it.centerY.dp - width * HEIGHT_SHARE / 2)) }
            ?: WindowPosition.PlatformDefault
    }
    DialogWindow(
        onCloseRequest = onDismissRequest,
        // Height based on content.
        state = rememberDialogState(position = position, size = DpSize(width, Dp.Unspecified)),
        title = title,
        undecorated = true,
        resizable = false,
        onPreviewKeyEvent = { event ->
            (event.type == KeyEventType.KeyDown && event.key == Key.Escape).also { if (it) onDismissRequest() }
        },
    ) {
        // Otherwise the bright Swing gray flashes when opening.
        SideEffect { window.background = java.awt.Color(Vault.SurfaceElevated.toArgb()) }
        Box(Modifier.background(Vault.SurfaceElevated).border(1.dp, Vault.TextMuted.copy(alpha = 0.4f))) {
            CompositionLocalProvider(LocalContentColor provides Vault.Text, content = content)
        }
    }
}

/** Confirmation prompt with title, text and buttons. */
@Composable
fun AppAlertDialog(
    onDismissRequest: () -> Unit,
    title: @Composable () -> Unit,
    text: @Composable () -> Unit,
    confirmButton: @Composable () -> Unit,
    dismissButton: (@Composable () -> Unit)? = null,
) {
    AppDialog(onDismissRequest) {
        Column(
            Modifier.padding(24.dp).widthIn(min = 280.dp, max = 560.dp).clip(RoundedCornerShape(24.dp))
                .background(Vault.SurfaceElevated).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            CompositionLocalProvider(LocalContentColor provides Vault.Heading) {
                ProvideTextStyle(MaterialTheme.typography.headlineSmall) { title() }
            }
            CompositionLocalProvider(LocalContentColor provides Vault.Text2) {
                ProvideTextStyle(MaterialTheme.typography.bodyMedium) { text() }
            }
            Row(
                Modifier.align(Alignment.End).padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                dismissButton?.invoke()
                confirmButton()
            }
        }
    }
}

/** Estimated height of an [AppVideoDialog] relative to its width (video 16:9 plus controls). */
private const val HEIGHT_SHARE = 0.9f

/** App window, so that dialogs with their own window appear centered over it. */
val LocalAppWindow = staticCompositionLocalOf<java.awt.Window?> { null }

private val Scrim = Color.Black.copy(alpha = 0.55f)

private object WindowOrigin : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize,
    ): IntOffset = IntOffset.Zero
}
