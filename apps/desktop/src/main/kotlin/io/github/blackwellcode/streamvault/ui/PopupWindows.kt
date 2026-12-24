package io.github.blackwellcode.streamvault.ui

import java.awt.AWTEvent
import java.awt.Color
import java.awt.Toolkit
import java.awt.Window
import java.awt.event.WindowEvent
import javax.swing.JWindow

/**
 * Opacity 1 of 255: invisible, but Windows only delivers clicks to a window where it is not
 * completely transparent.
 */
private val ALMOST_TRANSPARENT = Color(0, 0, 0, 1)

/**
 * With `compose.layers.type=WINDOW` every menu is its own window with a completely transparent background (Windows
 * does not see what Skia draws on it). Clicks fell through to the page below. Windows without focus are excluded:
 * tooltips should not catch clicks.
 */
fun keepClicksInPopups() = Toolkit.getDefaultToolkit().addAWTEventListener(
    { event ->
        val window = event.source as? JWindow ?: return@addAWTEventListener
        if (event.id == WindowEvent.WINDOW_OPENED && window.focusableWindowState) window.catchClicks()
    },
    AWTEvent.WINDOW_EVENT_MASK,
)

/** Lets a transparent popup window accept all clicks on its area. */
fun Window.catchClicks() {
    if (type != Window.Type.POPUP || background?.alpha != 0) return
    background = ALMOST_TRANSPARENT
    // Only repainting passes the new background on to Windows.
    repaint()
}
