package io.github.blackwellcode.streamvault.data

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONObject

data class LiveStatus(
    val ready: Boolean,
    val twitchLive: Boolean?,
    val title: String,
    val game: String,
    val viewers: Int?,
    val playlistUrl: String?,
)

data class LiveChatLine(
    /** Unix seconds (wall clock). */
    val t: Double,
    val user: String,
    val color: String? = null,
    val msg: String,
    val badges: List<ChatBadge> = emptyList(),
    val emotes: List<ChatEmote> = emptyList(),
    val isNotice: Boolean = false,
    /** Kind of system line; null for regular messages. */
    val noticeKind: NoticeKind? = null,
    /** The user's own text for the system line; otherwise null. */
    val noticeMessage: String? = null,
)

sealed interface LiveResult<out T> {
    data class Ok<T>(val value: T) : LiveResult<T>
    data object LoggedOut : LiveResult<Nothing>
    data object NotFound : LiveResult<Nothing>

    /** The account is not allowed to start this channel. */
    data object Forbidden : LiveResult<Nothing>

    /** Too many other channels are running at the same time. */
    data object TooManyLive : LiveResult<Nothing>
    data class Failed(val reason: String) : LiveResult<Nothing>
}

private val liveColorRe = Regex("^#[0-9A-Fa-f]{6}$")

private fun JSONObject.cleanString(key: String): String =
    if (isNull(key)) "" else optString(key, "")

private fun resolveLiveUrl(base: String, raw: String): String? {
    val trimmed = raw.trim().takeIf { it.isNotEmpty() } ?: return null
    trimmed.toHttpUrlOrNull()?.let { return it.toString() }
    val baseUrl = base.trim().toHttpUrlOrNull() ?: return null
    return baseUrl.resolve(trimmed)?.toString()
}

/**
 * Parses the response from `GET /api/live/ready/<channel>`.
 * Relative `playlist_url` values are resolved to absolute URLs against [base].
 */
fun parseLiveReady(base: String, body: String): LiveStatus {
    val o = JSONObject(body)
    val ok = o.optBoolean("ok", true)
    val ready = ok && o.optBoolean("ready", false)
    val twitchLive = when (val raw = o.opt("twitch_live")) {
        is Boolean -> raw
        else -> null
    }
    val viewers = when (val raw = o.opt("viewer_count")) {
        is Int -> raw.takeIf { it >= 0 }
        is Long -> raw.takeIf { it in 0L..Int.MAX_VALUE.toLong() }?.toInt()
        is Number -> raw.toDouble().takeIf { it.isFinite() && it >= 0.0 && it <= Int.MAX_VALUE }?.toInt()
        is String -> raw.toIntOrNull()?.takeIf { it >= 0 }
        else -> null
    }
    return LiveStatus(
        ready = ready,
        twitchLive = twitchLive,
        title = o.cleanString("title"),
        game = o.cleanString("game_name").ifEmpty { o.cleanString("game") },
        viewers = viewers,
        playlistUrl = resolveLiveUrl(base, o.cleanString("playlist_url")),
    )
}

/**
 * Parses the response from `GET /chat/live/<channel>?since=<since>` (JSON array).
 * Defective individual entries are skipped; valid lines are sorted by [LiveChatLine.t].
 */
fun parseLiveChat(body: String): List<LiveChatLine> {
    val arr = JSONArray(body)
    val out = ArrayList<LiveChatLine>(arr.length())
    for (i in 0 until arr.length()) {
        val o = arr.optJSONObject(i) ?: continue
        parseLiveChatEntry(o)?.let(out::add)
    }
    out.sortBy { it.t }
    return out
}

private fun parseLiveChatEntry(o: JSONObject): LiveChatLine? {
    if (o.isNull("t")) return null
    val t = o.optDouble("t", Double.NaN)
    if (!t.isFinite() || t < 0.0) return null
    val event = o.optJSONObject("event")
    val moderation = classifyModeration(event?.optText("type"))
    val rawMsg = o.cleanString("msg")
    // Moderation (ban, timeout, deletion) has no event.text: the notice is in msg.
    val notice = (event?.optText("text") ?: event?.optText("system") ?: rawMsg.takeIf { moderation != null }).orEmpty()
    val isNotice = notice.isNotBlank()
    val msg = if (isNotice) notice else rawMsg
    if (msg.isBlank()) return null
    val badges = if (isNotice) emptyList() else ChatBadges.parseList(o.optJSONArray("badges"))
    val emotes = if (isNotice) emptyList() else parseChatEmotes(o.optJSONArray("emotes"))
    return LiveChatLine(
        t = if (t == 0.0) 0.0 else t,
        user = o.cleanString("user"),
        color = o.cleanString("color").takeIf { liveColorRe.matches(it) },
        msg = msg,
        badges = badges,
        emotes = emotes,
        isNotice = isNotice,
        noticeKind = if (isNotice) moderation ?: classifyNotice(event?.optText("kind"), notice) else null,
        noticeMessage = if (isNotice && moderation == null) rawMsg.trim().takeIf { it.isNotEmpty() } else null,
    )
}
