package io.github.blackwellcode.streamvault.desktop

import com.sun.jna.Function
import com.sun.jna.Native
import com.sun.jna.NativeLibrary
import com.sun.jna.Pointer
import com.sun.jna.platform.win32.BaseTSD.LONG_PTR
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef
import com.sun.jna.platform.win32.WinDef.HWND
import com.sun.jna.platform.win32.WinDef.LPARAM
import com.sun.jna.platform.win32.WinDef.LRESULT
import com.sun.jna.platform.win32.WinDef.WPARAM
import com.sun.jna.platform.win32.WinUser
import io.github.blackwellcode.streamvault.platform.Log
import java.awt.Window

private const val TAG = "FramelessWindow"

private const val GWL_STYLE = -16
private const val GWLP_WNDPROC = -4
private const val WS_CAPTION = 0x00C00000
private const val WS_MINIMIZE = 0x20000000

private const val WM_NCDESTROY = 0x0082
private const val WM_NCCALCSIZE = 0x0083
private const val WM_SYSCOMMAND = 0x0112

/** Custom message to the window thread: start dragging or resizing (wParam = system command). */
private const val WM_START_MOVE_SIZE = 0x8000 + 0x0E53

private const val SC_MINIMIZE = 0xF020
private const val SC_MAXIMIZE = 0xF030
private const val SC_RESTORE = 0xF120
private const val SC_CLOSE = 0xF060

/** SC_MOVE or SC_SIZE respectively, with the indication that the mouse already holds the window (at the top). */
private const val SC_DRAG_MOVE = 0xF012
private const val SC_DRAG_SIZE_TOP = 0xF003

private const val SM_SWAPBUTTON = 23
private const val SM_CYSIZEFRAME = 33
private const val SM_CXPADDEDBORDER = 92

private const val VK_LBUTTON = 0x01
private const val VK_RBUTTON = 0x02

private const val SWP_FRAME_ONLY = 0x0001 or 0x0002 or 0x0004 or 0x0010 or 0x0020 or 0x0200

/** Top edge of the content: when not maximized, the window edge; when maximized, the window protrudes beyond the screen by the frame. */
internal fun framelessTop(windowTop: Int, maximized: Boolean, frame: Int): Int = if (maximized) windowTop + frame else windowTop

/**
 * Windows window without a title bar. Window style and frame remain, only the title bar strip belongs to the
 * content: this keeps shadow, resize borders, snapping and Win+arrow working as usual
 * (`undecorated` would lose all of that). Without WS_CAPTION, i.e. in [BorderlessFullscreen], nothing intervenes.
 */
internal class FramelessWindow private constructor(private val hwnd: HWND) {
    private var previous: Pointer? = null

    private val proc = object : WinUser.WindowProc {
        override fun callback(h: HWND, msg: Int, w: WPARAM, l: LPARAM): LRESULT = when (msg) {
            WM_NCCALCSIZE -> calcSize(h, w, l)
            // If the button is already up again (quick swipe), the window would stick to the mouse until the next click.
            WM_START_MOVE_SIZE -> if (!mainButtonDown()) LRESULT(0) else {
                // AWT caught the mouse click; Windows should take it over for dragging.
                releaseCapture.invokeInt(emptyArray())
                val mouse = WinDef.POINT()
                User32.INSTANCE.GetCursorPos(mouse)
                pass(h, WM_SYSCOMMAND, w, LPARAM(((mouse.y and 0xFFFF) shl 16 or (mouse.x and 0xFFFF)).toLong()))
            }
            WM_NCDESTROY -> {
                val old = previous
                if (old != null) User32.INSTANCE.SetWindowLongPtr(h, GWLP_WNDPROC, old)
                synchronized(installed) { installed.remove(key(h)) }
                pass(h, msg, w, l)
            }
            else -> pass(h, msg, w, l)
        }
    }

    /** Queries the real button; with swapped mouse buttons (left-handed), that is the right one. */
    private fun mainButtonDown(): Boolean {
        val user32 = User32.INSTANCE
        val key = if (user32.GetSystemMetrics(SM_SWAPBUTTON) != 0) VK_RBUTTON else VK_LBUTTON
        return user32.GetAsyncKeyState(key).toInt() and 0x8000 != 0
    }

    private fun pass(h: HWND, msg: Int, w: WPARAM, l: LPARAM): LRESULT =
        User32.INSTANCE.CallWindowProc(previous, h, msg, w, l)

    /** wParam ≠ 0: lParam points to the proposed window rectangle from which Windows makes the content area.
     *  A minimized window has no content and is left untouched. */
    private fun calcSize(h: HWND, w: WPARAM, l: LPARAM): LRESULT {
        val style = User32.INSTANCE.GetWindowLong(h, GWL_STYLE)
        if (w.toInt() == 0 || style and WS_CAPTION != WS_CAPTION || style and WS_MINIMIZE != 0) {
            return pass(h, WM_NCCALCSIZE, w, l)
        }
        val rect = Pointer(l.toLong())
        val top = rect.getInt(RECT_TOP)
        val result = pass(h, WM_NCCALCSIZE, w, l)
        rect.setInt(RECT_TOP, framelessTop(top, isZoomed.invokeInt(arrayOf(h)) != 0, frameHeight(h)))
        return result
    }

    private fun frameHeight(h: HWND): Int {
        val dpi = getDpiForWindow.invokeInt(arrayOf(h))
        return metricForDpi.invokeInt(arrayOf(SM_CYSIZEFRAME, dpi)) + metricForDpi.invokeInt(arrayOf(SM_CXPADDEDBORDER, dpi))
    }

    /** Drag the window with the pressed mouse button, with snapping at the screen edge. */
    fun startMove() = post(WM_START_MOVE_SIZE, SC_DRAG_MOVE)

    /** Drag the top edge with the pressed mouse button. */
    fun startResizeTop() = post(WM_START_MOVE_SIZE, SC_DRAG_SIZE_TOP)

    fun minimize() = post(WM_SYSCOMMAND, SC_MINIMIZE)

    fun toggleMaximize() =
        post(WM_SYSCOMMAND, if (isZoomed.invokeInt(arrayOf(hwnd)) != 0) SC_RESTORE else SC_MAXIMIZE)

    /** Like the close button in the title bar: triggers `windowClosing`. */
    fun close() = post(WM_SYSCOMMAND, SC_CLOSE)

    private fun post(msg: Int, command: Int) {
        User32.INSTANCE.PostMessage(hwnd, msg, WPARAM(command.toLong()), LPARAM(0))
    }

    companion object {
        private const val RECT_TOP = 4L
        private val installed = HashMap<Long, FramelessWindow>()

        /** Keeps every procedure forever: Windows still calls it when tearing down the window, otherwise a crash would be possible. */
        private val retained = ArrayList<FramelessWindow>()

        private fun user32(name: String): Function = NativeLibrary.getInstance("user32").getFunction(name)
        private val isZoomed by lazy { user32("IsZoomed") }
        private val getDpiForWindow by lazy { user32("GetDpiForWindow") }
        private val metricForDpi by lazy { user32("GetSystemMetricsForDpi") }
        private val releaseCapture by lazy { user32("ReleaseCapture") }

        private fun key(hwnd: HWND): Long = Pointer.nativeValue(hwnd.pointer)

        /** Removes the title bar from [window]; can be called multiple times. null if there is no Windows window yet. */
        fun install(window: Window): FramelessWindow? {
            if (!window.isDisplayable) return null
            return try {
                val hwnd = HWND(Native.getWindowPointer(window) ?: return null)
                synchronized(installed) { installed[key(hwnd)] }?.let { return it }
                val frameless = FramelessWindow(hwnd)
                synchronized(installed) { retained += frameless }
                val user32 = User32.INSTANCE
                frameless.previous = user32.GetWindowLongPtr(hwnd, GWLP_WNDPROC).let { it: LONG_PTR -> Pointer(it.toLong()) }
                if (user32.SetWindowLongPtr(hwnd, GWLP_WNDPROC, com.sun.jna.CallbackReference.getFunctionPointer(frameless.proc)) == null) {
                    Log.e(TAG, "Title bar cannot be disabled (error ${Native.getLastError()})")
                    return null
                }
                synchronized(installed) { installed[key(hwnd)] = frameless }
                user32.SetWindowPos(hwnd, null, 0, 0, 0, 0, SWP_FRAME_ONLY)
                frameless
            } catch (e: UnsatisfiedLinkError) {
                Log.e(TAG, "Title bar cannot be disabled", e)
                null
            }
        }
    }
}
