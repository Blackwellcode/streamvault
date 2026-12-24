package io.github.blackwellcode.streamvault.data

import org.json.JSONArray
import org.json.JSONObject

/** Emote span in a chat message; [start]/[end] count Unicode code points, [end] inclusive (matching Twitch). */
data class ChatEmote(val id: String, val start: Int, val end: Int) {
    val imageUrl: String get() = "https://static-cdn.jtvnw.net/emoticons/v2/$id/default/dark/1.0"
}

/** A Twitch badge on a message; [info] is the optional extra value (e.g. subscription months). */
data class ChatBadge(val setId: String, val id: String, val info: String? = null)

internal fun parseChatEmotes(arr: JSONArray?): List<ChatEmote> {
    if (arr == null) return emptyList()
    val out = ArrayList<ChatEmote>(arr.length())
    for (i in 0 until arr.length()) {
        val e = arr.optJSONObject(i) ?: continue
        val id = e.optString("id")
        if (id.isBlank() || !id.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '_' }) continue
        val start = e.optInt("start", -1)
        val end = e.optInt("end", -1)
        if (start < 0 || end < start) continue
        out += ChatEmote(id, start, end)
    }
    return out
}

data class ChatMessage(
    /** Seconds from the start of the VOD. */
    val relSec: Double,
    val user: String,
    val text: String,
    /** Name color as #RRGGBB or null. */
    val color: String?,
    val emotes: List<ChatEmote> = emptyList(),
    /** Badges on the message; system notices carry none. */
    val badges: List<ChatBadge> = emptyList(),
    /** System line (subscription, raid, moderation, …): display as a notice instead of a message. */
    val isNotice: Boolean = false,
    /** Kind of system line; null for regular messages. */
    val noticeKind: NoticeKind? = null,
    /** User's own message attached to the system line (e.g. resub message); otherwise null. */
    val noticeMessage: String? = null,
) {
    sealed interface Segment {
        data class Text(val text: String) : Segment
        data class Emote(val emote: ChatEmote, val code: String) : Segment
    }

    /** Text split into segments; invalid or overlapping emote spans remain plain text. */
    fun segments(): List<Segment> {
        if (emotes.isEmpty()) return listOf(Segment.Text(text))
        val cps = text.codePoints().toArray()
        fun sub(from: Int, to: Int) = String(cps, from, to - from)
        val out = mutableListOf<Segment>()
        var pos = 0
        for (e in emotes.sortedBy { it.start }) {
            if (e.start < pos || e.end >= cps.size || e.end < e.start) continue
            if (e.start > pos) out += Segment.Text(sub(pos, e.start))
            out += Segment.Emote(e, sub(e.start, e.end + 1))
            pos = e.end + 1
        }
        if (pos < cps.size) out += Segment.Text(sub(pos, cps.size))
        return out
    }
}

data class ChatMeta(val chunkDurationSec: Int, val totalChunks: Int, val totalMessages: Int)

internal object ChatParsing {
    private val colorRe = Regex("^#[0-9A-Fa-f]{6}$")

    /** Response from `?meta=1`. Without chat: totalChunks = 0. */
    fun meta(body: String): ChatMeta {
        // Some servers answer with an empty list for a recording without chat.
        if (body.trimStart().startsWith("[")) return ChatMeta(600, 0, 0)
        val o = JSONObject(body)
        if (!o.optBoolean("ok")) return ChatMeta(600, 0, 0)
        return ChatMeta(
            chunkDurationSec = o.optInt("chunk_duration", 600).coerceAtLeast(1),
            totalChunks = o.optInt("total_chunks", 0).coerceAtLeast(0),
            totalMessages = o.optInt("total_messages", 0).coerceAtLeast(0),
        )
    }

    /** Response from `?chunk=N`: JSON array, returned sorted by time. Malformed entries are dropped. */
    fun chunk(body: String): List<ChatMessage> {
        val arr = JSONArray(body)
        val out = ArrayList<ChatMessage>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            message(o)?.let(out::add)
        }
        out.sortBy { it.relSec }
        return out
    }

    internal fun message(o: JSONObject): ChatMessage? {
        val rel = o.optDouble("rel", Double.NaN)
        if (rel.isNaN() || rel < 0) return null
        val event = o.optJSONObject("event")
        val moderation = classifyModeration(event?.optText("type"))
        val msg = o.optRaw("msg").orEmpty()
        // Moderation (ban, timeout, deletion) has no event.text: the notice is in msg.
        val notice = (event?.optText("text") ?: event?.optText("system") ?: msg.takeIf { moderation != null }).orEmpty()
        val isNotice = notice.isNotBlank()
        val text = if (isNotice) notice else msg
        if (text.isBlank()) return null
        val emotes = if (isNotice) emptyList() else parseChatEmotes(o.optJSONArray("emotes"))
        val badges = if (isNotice) emptyList() else ChatBadges.parseList(o.optJSONArray("badges"))
        return ChatMessage(
            relSec = rel,
            user = o.optRaw("user").orEmpty(),
            text = text,
            color = o.optText("color")?.takeIf { colorRe.matches(it) },
            emotes = emotes,
            badges = badges,
            isNotice = isNotice,
            noticeKind = if (isNotice) moderation ?: classifyNotice(event?.optText("kind"), notice) else null,
            noticeMessage = if (isNotice && moderation == null) msg.takeIf { it.isNotBlank() } else null,
        )
    }

}

/**
 * Holds loaded chat chunks ([ChatMeta.chunkDurationSec] seconds each) and returns
 * what is visible up to a video position. Pure logic, no network.
 */
class ChatTimeline(val meta: ChatMeta) {
    private val chunks = HashMap<Int, List<ChatMessage>>()

    fun chunkIndex(posSec: Double): Int =
        (posSec / meta.chunkDurationSec).toInt().coerceIn(0, (meta.totalChunks - 1).coerceAtLeast(0))

    fun has(index: Int): Boolean = chunks.containsKey(index)

    fun put(index: Int, messages: List<ChatMessage>) {
        chunks[index] = messages
    }

    /**
     * Chunks that should be loaded for [posSec]: the current one, the previous one (history right after
     * a seek), and from 80% progress onwards, the next one too. Order = priority.
     */
    fun wanted(posSec: Double): List<Int> {
        if (meta.totalChunks == 0) return emptyList()
        val cur = chunkIndex(posSec)
        val inChunk = posSec - cur * meta.chunkDurationSec.toDouble()
        val list = mutableListOf(cur)
        if (cur > 0) list += cur - 1
        if (inChunk > meta.chunkDurationSec * 0.8 && cur + 1 < meta.totalChunks) list += cur + 1
        return list
    }

    /** Discard all chunks except [keep] (memory). */
    fun retainOnly(keep: Collection<Int>) {
        chunks.keys.retainAll(keep.toSet())
    }

    /** At most [limit] messages with time ≤ [posSec], oldest first. */
    fun visible(posSec: Double, limit: Int = 150): List<ChatMessage> {
        val cur = chunkIndex(posSec)
        val result = ArrayDeque<ChatMessage>()
        var idx = cur
        while (idx >= 0 && result.size < limit) {
            val list = chunks[idx] ?: break
            val upto = if (idx == cur) upperBound(list, posSec) else list.size
            var i = upto - 1
            while (i >= 0 && result.size < limit) {
                result.addFirst(list[i])
                i--
            }
            idx--
        }
        return result.toList()
    }

    /** Index of the first message with time > [posSec]. */
    private fun upperBound(list: List<ChatMessage>, posSec: Double): Int {
        var lo = 0
        var hi = list.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (list[mid].relSec <= posSec) lo = mid + 1 else hi = mid
        }
        return lo
    }
}

/**
 * List keys that stay stable as the window advances (do not include position).
 * Identical messages (time, name, text) are numbered sequentially.
 */
fun chatKeys(messages: List<ChatMessage>): List<String> {
    val seen = HashMap<String, Int>()
    return messages.map { m ->
        val base = "${m.relSec}|${m.user}|${m.text.hashCode()}"
        val n = seen.merge(base, 1, Int::plus) ?: 1
        if (n == 1) base else "$base#$n"
    }
}
