package io.github.blackwellcode.streamvault.ui

import com.sun.jna.Native
import com.sun.jna.NativeLibrary
import com.sun.jna.Pointer
import java.awt.Color
import java.awt.GraphicsEnvironment
import java.awt.Window
import javax.swing.JFrame
import javax.swing.JWindow
import javax.swing.SwingUtilities
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Real window test: briefly opens two windows on a secondary monitor, never on the primary one. Runs only on Windows
 * with `STREAMVAULT_POPUP_TEST=1` and `--tests '*PopupWindowsTest*'`, never together with the other tests, because
 * it switches off their headless mode.
 */
class PopupWindowsTest {
    private val user32 by lazy { NativeLibrary.getInstance("user32") }

    private fun handle(window: Window) = Pointer.nativeValue(Native.getWindowPointer(window))

    /** Window that Windows selects for a click in the middle of [window] (GA_ROOT = 2). */
    private fun clickTarget(window: Window): Long {
        val screen = window.graphicsConfiguration.bounds
        val scale = window.graphicsConfiguration.defaultTransform
        // AWT keeps the physical origin of each screen and scales only the distance from it.
        val x = (screen.x + (window.bounds.centerX - screen.x) * scale.scaleX).toLong()
        val y = (screen.y + (window.bounds.centerY - screen.y) * scale.scaleY).toLong()
        val hit = user32.getFunction("WindowFromPoint").invokePointer(arrayOf((y shl 32) or (x and 0xFFFFFFFFL)))
        return Pointer.nativeValue(user32.getFunction("GetAncestor").invokePointer(arrayOf(hit, 2)))
    }

    /** Opens a transparent window like the ones Compose creates for menus and passes it to [check]. */
    private fun withPopup(focusable: Boolean, check: (Window) -> Unit) {
        assumeTrue(System.getenv("STREAMVAULT_POPUP_TEST") == "1")
        assumeTrue(System.getProperty("os.name").startsWith("Windows"))
        System.setProperty("java.awt.headless", "false")
        val screens = GraphicsEnvironment.getLocalGraphicsEnvironment()
        val second = screens.screenDevices.firstOrNull { it != screens.defaultScreenDevice }
        assumeTrue("Needs a secondary monitor", second != null)
        val area = second!!.defaultConfiguration.bounds
        keepClicksInPopups()
        lateinit var owner: JFrame
        lateinit var popup: JWindow
        SwingUtilities.invokeAndWait {
            owner = JFrame("PopupWindowsTest").apply {
                focusableWindowState = false
                isAlwaysOnTop = true
                setBounds(area.x + 200, area.y + 200, 400, 300)
                isVisible = true
            }
            popup = JWindow(owner).apply {
                type = Window.Type.POPUP
                focusableWindowState = focusable
                isAutoRequestFocus = false
                isAlwaysOnTop = true
                background = Color(0, 0, 0, 0)
                setBounds(area.x + 250, area.y + 260, 200, 150)
                isVisible = true
            }
        }
        try {
            Thread.sleep(1000)
            SwingUtilities.invokeAndWait { check(popup) }
        } finally {
            SwingUtilities.invokeAndWait { owner.dispose() }
        }
    }

    @Test fun clickOnMenuHitsTheMenuAndNotThePageBelow() = withPopup(focusable = true) {
        assertEquals(handle(it), clickTarget(it))
    }

    @Test fun clickOnTooltipPassesThroughToThePageBelow() = withPopup(focusable = false) {
        assertNotEquals(handle(it), clickTarget(it))
    }
}
