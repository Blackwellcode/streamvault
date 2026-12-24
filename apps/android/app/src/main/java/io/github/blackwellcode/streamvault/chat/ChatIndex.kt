package io.github.blackwellcode.streamvault.chat

import io.github.blackwellcode.streamvault.data.ChatEmote
import io.github.blackwellcode.streamvault.data.ChatMessage

/** Compact chat line for search, user card, and activity chart. */
data class ChatLine(
    val relSec: Double,
    val user: String,
    val text: String,
    val emotes: List<ChatEmote> = emptyList(),
    val isNotice: Boolean = false,
)

/** An unusually busy segment in replay chat. */
data class ChatPeak(val relSec: Double, val strength: Float)

/** Density spikes at least 1.5x above the average, with a minimum time gap between them. */
fun chatPeaks(
    density: FloatArray,
    durationSec: Double,
    limit: Int = 6,
    minGapSec: Double = 120.0,
): List<ChatPeak> {
    if (density.isEmpty() || durationSec <= 0.0 || density.all { it <= 0f } || limit <= 0) return emptyList()
    val average = density.average().toFloat()
    if (average <= 0f) return emptyList()
    val selected = mutableListOf<ChatPeak>()
    for (index in density.indices.sortedByDescending { density[it] }) {
        if (density[index] < average * 1.5f) continue
        val relSec = index.toDouble() / density.size * durationSec
        if (selected.none { kotlin.math.abs(it.relSec - relSec) < minGapSec }) {
            selected += ChatPeak(relSec, density[index])
            if (selected.size >= limit) break
        }
    }
    return selected.sortedBy { it.relSec }
}

/** Compact form; for system lines (e.g. subscriptions), includes the user's own message. */
fun ChatMessage.toLine() = ChatLine(
    relSec, user, if (noticeMessage == null) text else "$text – $noticeMessage", if (isNotice) emptyList() else emotes, isNotice,
)

/**
 * Full text of a VOD's chat replay, populated in chunks. Immutable: [put] returns a new instance
 * so the UI sees each loaded chunk as a new value.
 */
class ChatIndex private constructor(
    private val chunks: Map<Int, List<ChatLine>>,
    val totalChunks: Int,
    /** One message per user (lowercase) for name color and badges. */
    private val samples: Map<String, ChatMessage>,
) {
    constructor(totalChunks: Int) : this(emptyMap(), totalChunks, emptyMap())

    val loadedChunks: Int get() = chunks.size
    val complete: Boolean get() = chunks.size >= totalChunks

    fun has(index: Int): Boolean = index in chunks

    fun put(index: Int, messages: List<ChatMessage>): ChatIndex {
        if (index !in 0 until totalChunks) return this
        val lines = messages.map { it.toLine() }
        val people = messages.filter { !it.isNotice }.associateBy { it.user.lowercase() }
        return ChatIndex(chunks + (index to lines), totalChunks, samples + people)
    }

    /**
     * Lines whose text or name contains [query] (case-insensitive), sorted chronologically,
     * at most [limit] of those allowed by [accept]; [checkActive] may cancel a stale search. Queries shorter than [MIN_QUERY] characters return nothing.
     */
    fun search(
        query: String,
        limit: Int = SEARCH_LIMIT,
        checkActive: () -> Unit = {},
        accept: (ChatLine) -> Boolean = { true },
    ): List<ChatLine> {
        val q = query.trim()
        if (q.length < MIN_QUERY || limit <= 0) return emptyList()
        val results = ArrayList<ChatLine>()
        for (key in chunks.keys.sorted()) {
            checkActive()
            for (line in chunks.getValue(key)) {
                if ((line.text.contains(q, ignoreCase = true) || line.user.contains(q, ignoreCase = true)) && accept(line)) {
                    results += line
                    if (results.size >= limit) return results
                }
            }
        }
        return results
    }

    /** All loaded lines from [user] (case-insensitive), sorted chronologically. */
    fun byUser(user: String): List<ChatLine> =
        chunks.keys.sorted().flatMap { key -> chunks.getValue(key).filter { it.user.equals(user, ignoreCase = true) } }

    /** One message from [user] (name color, badges); null until one is loaded. */
    fun sampleOf(user: String): ChatMessage? = samples[user.lowercase()]

    /** Messages per time bucket across [durationSec], normalized to 0..1 (busiest bucket = 1). */
    fun density(durationSec: Double, buckets: Int, accept: (ChatLine) -> Boolean = { true }): FloatArray {
        val out = FloatArray(buckets.coerceAtLeast(0))
        if (durationSec <= 0 || out.isEmpty()) return out
        for (lines in chunks.values) {
            for (line in lines) {
                if (!accept(line)) continue
                val bucket = (line.relSec / durationSec * out.size).toInt().coerceIn(0, out.lastIndex)
                out[bucket] += 1f
            }
        }
        val max = out.max()
        if (max > 0f) for (i in out.indices) out[i] /= max
        return out
    }

    companion object {
        const val MIN_QUERY = 2
        const val SEARCH_LIMIT = 2000
    }
}
