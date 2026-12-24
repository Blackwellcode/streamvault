package io.github.blackwellcode.streamvault.ui

import io.github.blackwellcode.streamvault.platform.Log
import java.io.File
import java.io.IOException

private const val TAG = "FileActions"

/** Reveals and selects the file in Explorer; returns a message on error, otherwise null. */
internal fun revealFile(file: File): String? = try {
    ProcessBuilder("explorer.exe", "/select,", file.absolutePath).start()
    null
} catch (e: IOException) {
    Log.e(TAG, "Could not launch Explorer", e)
    "Could not open Explorer."
}
