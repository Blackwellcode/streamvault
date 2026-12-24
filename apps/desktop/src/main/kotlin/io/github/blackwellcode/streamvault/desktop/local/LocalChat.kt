package io.github.blackwellcode.streamvault.desktop.local

import org.json.JSONException
import org.json.JSONObject
import io.github.blackwellcode.streamvault.data.ChatMessage
import io.github.blackwellcode.streamvault.data.ChatParsing
import io.github.blackwellcode.streamvault.platform.Log
import java.io.File
import java.io.IOException

object LocalChat {
    private const val TAG = "LocalChat"

    fun load(file: File): List<ChatMessage> {
        val parsed = mutableListOf<ChatMessage>()
        var skipped = 0
        try {
            file.bufferedReader(Charsets.UTF_8).useLines { lines ->
                lines.forEach { raw ->
                    val line = raw.removePrefix("\uFEFF").trim()
                    if (line.isEmpty()) return@forEach
                    try {
                        val obj = JSONObject(line)
                        val message = ChatParsing.message(obj)
                        if (message == null || !obj.has("rel")) skipped++ else parsed += message
                    } catch (e: JSONException) { skipped++ }
                }
            }
        } catch (e: IOException) {
            Log.e(TAG, "Chat file not readable: ${file.path}", e)
            return emptyList()
        } catch (e: SecurityException) {
            Log.e(TAG, "Chat file not readable: ${file.path}", e)
            return emptyList()
        }
        if (skipped > 0) Log.w(TAG, "Skipped $skipped invalid chat lines: ${file.path}")
        return parsed.distinctBy { Triple(it.relSec, it.user, it.text) }.sortedBy { it.relSec }
    }
}
