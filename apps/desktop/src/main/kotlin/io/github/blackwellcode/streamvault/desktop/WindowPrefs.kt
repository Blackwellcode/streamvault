package io.github.blackwellcode.streamvault.desktop

import org.json.JSONException
import org.json.JSONObject
import io.github.blackwellcode.streamvault.platform.Log
import java.awt.Rectangle
import java.io.File
import java.io.IOException

/** Window geometry in pixels; positions refer to the virtual desktop. */
data class WindowPrefs(val x: Int, val y: Int, val width: Int, val height: Int, val maximized: Boolean) {
    /**
     * Fits the geometry to the available screens: at most as large as the largest
     * screen, and a graspable part of the title bar must be visible, otherwise it is
     * centered on the first screen (e.g. after unplugging a second monitor).
     */
    fun adjustedTo(screens: List<Rectangle>): WindowPrefs {
        if (screens.isEmpty()) return this
        val w = width.coerceAtMost(screens.maxOf { it.width })
        val h = height.coerceAtMost(screens.maxOf { it.height })
        val titleBar = Rectangle(x, y, w, TITLE_BAR_PX)
        val reachable = screens.any { screen ->
            val overlap = screen.intersection(titleBar)
            !overlap.isEmpty && overlap.width >= MIN_VISIBLE_PX && overlap.height >= TITLE_BAR_PX / 2
        }
        if (reachable) return copy(width = w, height = h)
        val screen = screens.first()
        return copy(x = screen.x + (screen.width - w) / 2, y = screen.y + (screen.height - h) / 2, width = w, height = h)
    }

    /**
     * Normal position matching the screen on which the window is currently maximized: Windows
     * maximizes at the next start where the normal position lies.
     */
    fun movedTo(screen: Rectangle): WindowPrefs {
        if (screen.contains(x + width / 2, y + height / 2)) return this
        val w = width.coerceAtMost(screen.width)
        val h = height.coerceAtMost(screen.height)
        return copy(x = screen.x + (screen.width - w) / 2, y = screen.y + (screen.height - h) / 2, width = w, height = h)
    }

    fun save(file: File) {
        try {
            file.parentFile?.mkdirs()
            file.writeText(JSONObject().put("x", x).put("y", y).put("width", width).put("height", height).put("maximized", maximized).toString(), Charsets.UTF_8)
        } catch (e: IOException) {
            Log.e(TAG, "Window position could not be saved", e)
        }
    }

    companion object {
        val DEFAULT = WindowPrefs(0, 0, 1280, 800, false)
        private const val TAG = "WindowPrefs"
        private const val TITLE_BAR_PX = 32
        private const val MIN_VISIBLE_PX = 120

        fun load(file: File, screens: List<Rectangle> = emptyList()): WindowPrefs {
            if (!file.isFile) return DEFAULT.adjustedTo(screens)
            return try {
                val json = JSONObject(file.readText(Charsets.UTF_8))
                WindowPrefs(json.getInt("x"), json.getInt("y"), json.getInt("width").coerceAtLeast(900), json.getInt("height").coerceAtLeast(600), json.optBoolean("maximized", false)).adjustedTo(screens)
            } catch (e: JSONException) {
                Log.e(TAG, "Window position is invalid; using the default", e)
                DEFAULT.adjustedTo(screens)
            } catch (e: IOException) {
                Log.e(TAG, "Window position could not be read; using the default", e)
                DEFAULT.adjustedTo(screens)
            }
        }
    }
}
