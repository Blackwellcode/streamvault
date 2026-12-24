package io.github.blackwellcode.streamvault.desktop

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.sun.jna.Native
import com.sun.jna.NativeLibrary
import com.sun.jna.platform.win32.WinDef.HWND
import com.sun.jna.ptr.IntByReference
import io.github.blackwellcode.streamvault.platform.Log
import java.awt.Window

private const val TAG = "TitleBar"
private const val DWMWA_USE_IMMERSIVE_DARK_MODE = 20
private const val DWMWA_CAPTION_COLOR = 35

/** Windows expects colors as 0x00BBGGRR. */
internal fun colorRef(color: Color): Int {
    val argb = color.toArgb()
    return ((argb and 0xFF) shl 16) or (argb and 0xFF00) or ((argb shr 16) and 0xFF)
}

/** Windows title bar dark and in the color of the sidebar; older Windows versions keep their own. */
internal fun styleTitleBar(window: Window, color: Color) {
    if (!window.isDisplayable) return
    try {
        val hwnd = HWND(Native.getWindowPointer(window) ?: return)
        val set = NativeLibrary.getInstance("dwmapi").getFunction("DwmSetWindowAttribute")
        for ((attribute, value) in listOf(DWMWA_USE_IMMERSIVE_DARK_MODE to 1, DWMWA_CAPTION_COLOR to colorRef(color))) {
            val result = set.invokeInt(arrayOf(hwnd, attribute, IntByReference(value), Int.SIZE_BYTES))
            if (result != 0) Log.w(TAG, "Title bar attribute $attribute not set (code $result)")
        }
    } catch (e: UnsatisfiedLinkError) {
        Log.e(TAG, "dwmapi not available", e)
    }
}
