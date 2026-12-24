package io.github.blackwellcode.streamvault.data

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** Server state of a source: whether it is recorded. */
data class SourceFlags(val record: Boolean)

/** Result of an admin call; [Failed] carries a message for the UI. */
sealed interface ServerResult<out T> {
    data class Ok<T>(val value: T) : ServerResult<T>
    data class Failed(val message: String) : ServerResult<Nothing>
    data object LoggedOut : ServerResult<Nothing>
    data object Forbidden : ServerResult<Nothing>

    /** The server does not support this route (yet). */
    data object NotSupported : ServerResult<Nothing>
}

/** Recording settings for Twitch sources on the server (admins only). */
interface ChannelServer {
    /** All registered Twitch logins with their current state. */
    suspend fun sources(): ServerResult<Map<String, SourceFlags>>

    /** Registers a new channel, with recording enabled or only for live status. */
    suspend fun addSource(login: String, record: Boolean): ServerResult<Unit>
    suspend fun setRecord(login: String, on: Boolean): ServerResult<Unit>
}

/** Parser for `/api/app/admin/overview` (channels only) and the admin route responses in app mode. */
internal object ChannelServerParsing {
    /** null if the server could not return the channel list; otherwise every channel would look new and get overwritten. */
    fun sources(body: String): Map<String, SourceFlags>? {
        val o = JSONObject(body)
        val failed = o.optJSONArray("failed")
        if (failed != null && (0 until failed.length()).any { failed.optString(it) == "channels" }) return null
        val archives = objects(o.optJSONObject("channels")?.optJSONArray("archives"))
        // A new server has no channels yet: an empty list is fine as long as the response reports on failures at all.
        if (archives.isEmpty() && failed == null) return null
        return archives.flatMap { objects(it.optJSONArray("sources")) }
            .filterNot { it.optText("platform").equals("youtube", ignoreCase = true) }
            .mapNotNull { s -> s.optText("name")?.lowercase()?.takeIf(TwitchParsing::isLogin)?.let { it to SourceFlags(s.flag("record")) } }
            .toMap()
    }

    /** null = action succeeded; otherwise the error message (empty if the server did not provide one). */
    fun refusal(body: String): String? {
        val o = try {
            JSONObject(body)
        } catch (_: JSONException) {
            // An HTML page is not a confirmation.
            return ""
        }
        val error = o.optText("error")
        val ok = if (o.has("ok")) o.flag("ok") else error == null
        return if (ok) null else error?.takeUnless { it.startsWith("http_") } ?: o.optText("msg") ?: o.optText("message").orEmpty()
    }

    private fun objects(a: JSONArray?): List<JSONObject> =
        if (a == null) emptyList() else (0 until a.length()).mapNotNull(a::optJSONObject)

    /** Boolean value that the server returns either as a boolean or as 0/1 (SQLite). */
    private fun JSONObject.flag(key: String): Boolean = when (val v = opt(key)) {
        is Boolean -> v
        is Number -> v.toInt() != 0
        is String -> v.equals("true", ignoreCase = true) || v == "1"
        else -> false
    }
}
