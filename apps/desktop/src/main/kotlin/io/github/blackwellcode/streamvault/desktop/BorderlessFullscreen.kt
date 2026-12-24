package io.github.blackwellcode.streamvault.desktop

import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef.HWND
import com.sun.jna.platform.win32.WinUser
import io.github.blackwellcode.streamvault.platform.Log
import java.awt.Window
import javax.swing.SwingUtilities

private const val TAG = "BorderlessFullscreen"

private const val GWL_STYLE = -16
private const val WS_OVERLAPPEDWINDOW = 0x00CF0000
private const val MONITOR_DEFAULTTONEAREST = 2
private const val SW_SHOWMAXIMIZED = 3
private const val SW_SHOWNOACTIVATE = 4
private const val SWP_NOSIZE = 0x0001
private const val SWP_NOMOVE = 0x0002
private const val SWP_NOZORDER = 0x0004
private const val SWP_FRAMECHANGED = 0x0020
private const val SWP_NOOWNERZORDER = 0x0200

/** Window style without title bar, frame and system buttons. */
internal fun borderlessStyle(style: Int): Int = style and WS_OVERLAPPEDWINDOW.inv()

/**
 * Borderless fullscreen: the window loses its frame and title bar and covers its screen.
 *
 * Replaces `WindowPlacement.Fullscreen`. On Windows this uses Java's exclusive fullscreen mode
 * (`GraphicsDevice.setFullScreenWindow`), which minimizes the window as soon as it loses focus,
 * for example when clicking on a second screen. The window handle is retained, so the native
 * video surface keeps running without interruption.
 */
internal class BorderlessFullscreen private constructor(
    private val window: Window,
    private val hwnd: HWND,
    private val style: Int,
    private val placement: WinUser.WINDOWPLACEMENT,
) {
    /** Restore frame and position from before fullscreen. */
    fun exit() {
        val user32 = User32.INSTANCE
        user32.SetWindowLong(hwnd, GWL_STYLE, style)
        // Have the frame recalculated first: otherwise, during the restore size events, AWT
        // still measures the borderless frame, and the content stays screen-high (control bar cut off).
        user32.SetWindowPos(
            hwnd, null, 0, 0, 0, 0,
            SWP_NOMOVE or SWP_NOSIZE or SWP_NOZORDER or SWP_NOOWNERZORDER or SWP_FRAMECHANGED,
        )
        // Maximizes only via “normal”: otherwise the window stays maximized for Windows throughout, AWT does not learn the new
        // size and the content sits offset by the frame.
        val maximized = placement.showCmd == SW_SHOWMAXIMIZED
        if (maximized) {
            placement.showCmd = SW_SHOWNOACTIVATE
            user32.SetWindowPlacement(hwnd, placement)
            placement.showCmd = SW_SHOWMAXIMIZED
        }
        if (!user32.SetWindowPlacement(hwnd, placement).booleanValue()) {
            Log.e(TAG, "Window position cannot be restored after fullscreen (error ${Native.getLastError()})")
        }
        // Re-layout after the size events: AWT adopts new frame dimensions without a new layout
        // when the window size is unchanged from its point of view.
        SwingUtilities.invokeLater {
            window.invalidate()
            window.validate()
        }
    }

    companion object {
        /** Switches [window] to borderless fullscreen; null when Windows refuses the required data. */
        fun enter(window: Window): BorderlessFullscreen? {
            val user32 = User32.INSTANCE
            val hwnd = HWND(Native.getWindowPointer(window) ?: return null)
            val placement = WinUser.WINDOWPLACEMENT()
            if (!user32.GetWindowPlacement(hwnd, placement).booleanValue()) {
                Log.e(TAG, "Window position could not be read (error ${Native.getLastError()})")
                return null
            }
            val monitor = user32.MonitorFromWindow(hwnd, MONITOR_DEFAULTTONEAREST)
            val info = WinUser.MONITORINFO()
            if (!user32.GetMonitorInfo(monitor, info).booleanValue()) {
                Log.e(TAG, "The window's screen could not be read (error ${Native.getLastError()})")
                return null
            }
            val style = user32.GetWindowLong(hwnd, GWL_STYLE)
            user32.SetWindowLong(hwnd, GWL_STYLE, borderlessStyle(style))
            val r = info.rcMonitor
            // HWND_TOP (0): to the front, but not “always on top” like the exclusive mode.
            user32.SetWindowPos(
                hwnd, HWND(Pointer.createConstant(0L)), r.left, r.top, r.right - r.left, r.bottom - r.top,
                SWP_NOOWNERZORDER or SWP_FRAMECHANGED,
            )
            return BorderlessFullscreen(window, hwnd, style, placement)
        }
    }
}
