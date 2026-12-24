package io.github.blackwellcode.streamvault.desktop

import org.junit.Assert.assertEquals
import org.junit.Assume.assumeFalse
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.awt.Frame
import java.awt.GraphicsEnvironment
import java.awt.Insets
import javax.swing.JFrame
import javax.swing.SwingUtilities

/**
 * Real window test: briefly opens a window. Runs only with `STREAMVAULT_GUI_TESTS=1` on Windows,
 * so the normal test run does not pop up any windows.
 */
class BorderlessFullscreenWindowTest {
    private fun requireGui() {
        assumeTrue(System.getenv("STREAMVAULT_GUI_TESTS") == "1")
        assumeTrue(System.getProperty("os.name").startsWith("Windows"))
        assumeFalse(GraphicsEnvironment.isHeadless())
    }

    private fun <T> onEdt(block: () -> T): T {
        var result: Result<T>? = null
        SwingUtilities.invokeAndWait { result = runCatching(block) }
        return result!!.getOrThrow()
    }

    /** Waits until the native resize events have been processed on the EDT. */
    private fun settle() {
        repeat(5) {
            Thread.sleep(100)
            SwingUtilities.invokeAndWait { }
        }
    }

    private fun roundTrip(maximized: Boolean) {
        requireGui()
        val frame = onEdt {
            JFrame("BorderlessFullscreenWindowTest").apply {
                setBounds(200, 200, 800, 500)
                isVisible = true
                if (maximized) extendedState = Frame.MAXIMIZED_BOTH
            }
        }
        try {
            settle()
            val before: Insets = onEdt { frame.insets }
            val fullscreen = onEdt { BorderlessFullscreen.enter(frame) }!!
            settle()
            assertEquals(Insets(0, 0, 0, 0), onEdt { frame.insets })
            assertEquals("Content fills fullscreen", onEdt { frame.height }, onEdt { frame.contentPane.height })
            onEdt { fullscreen.exit() }
            settle()
            assertEquals("Frame dimensions after fullscreen", before, onEdt { frame.insets })
            val (contentH, expectedH) = onEdt {
                frame.contentPane.height to frame.height - frame.insets.top - frame.insets.bottom
            }
            assertEquals("Content height fits in the window", expectedH, contentH)
        } finally {
            onEdt { frame.dispose() }
        }
    }

    @Test
    fun restoresInsetsAfterMaximizedFullscreen() = roundTrip(maximized = true)

    @Test
    fun restoresInsetsAfterFloatingFullscreen() = roundTrip(maximized = false)
}
