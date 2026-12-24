package io.github.blackwellcode.streamvault.desktop.system

import com.sun.jna.Native
import com.sun.jna.win32.StdCallLibrary
import com.sun.jna.win32.W32APIOptions
import io.github.blackwellcode.streamvault.platform.Log

/** Allows the running instance to bring its window to the front (`AllowSetForegroundWindow`). */
internal object ForegroundGrant {
    private const val TAG = "ForegroundGrant"
    private const val ASFW_ANY = -1

    @Suppress("FunctionName")
    private interface User32Ext : StdCallLibrary {
        fun AllowSetForegroundWindow(processId: Int): Boolean
    }

    fun allowAny() {
        try {
            val user32 = Native.load("user32", User32Ext::class.java, W32APIOptions.DEFAULT_OPTIONS)
            if (!user32.AllowSetForegroundWindow(ASFW_ANY)) {
                Log.w(TAG, "AllowSetForegroundWindow rejected (error ${Native.getLastError()})")
            }
        } catch (e: UnsatisfiedLinkError) {
            Log.e(TAG, "user32 could not be loaded", e)
        }
    }
}
