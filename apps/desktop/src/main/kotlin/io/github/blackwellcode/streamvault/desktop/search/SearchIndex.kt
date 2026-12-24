package io.github.blackwellcode.streamvault.desktop.search

import io.github.blackwellcode.streamvault.data.Channel
import io.github.blackwellcode.streamvault.data.Vod
import java.text.Normalizer
import java.util.Locale

object SearchIndex {
    /** [totalVods] counts all matches; [vods] may be truncated to the first ones. */
    data class SearchResults(val channels: List<Channel>, val vods: List<Vod>, val totalVods: Int = vods.size)

    /** VOD with prepared search text: normalization runs once when loading instead of on each keystroke. */
    class Entry(val vod: Vod) {
        internal val text = normalize("${vod.title} ${vod.name} ${vod.category} ${vod.channel}")
        internal val title = normalize(vod.title)
    }

    fun normalize(s: String): String {
        val expanded = s.lowercase(Locale.ROOT)
            .replace("ä", "ae")
            .replace("ö", "oe")
            .replace("ü", "ue")
            .replace("ß", "ss")
        return Normalizer.normalize(expanded, Normalizer.Form.NFD)
            .replace(MARKS, "")
            .replace(SEPARATORS, " ")
            .replace(SPACES, " ")
            .trim()
    }

    // Compiled once: normalize() runs when loading each VOD.
    private val MARKS = Regex("\\p{M}+")
    private val SEPARATORS = Regex("[_\\-.]")
    private val SPACES = Regex("\\s+")

    fun tokens(query: String): List<String> = normalize(query).split(' ').filter { it.isNotEmpty() }.take(8)

    fun matches(haystack: String, tokens: List<String>): Boolean {
        if (tokens.isEmpty()) return false
        return containsAll(normalize(haystack), tokens)
    }

    internal fun containsAll(normalized: String, tokens: List<String>): Boolean =
        tokens.isNotEmpty() && tokens.all { normalized.contains(it) }

    fun search(query: String, channels: List<Channel>, vods: List<Vod>, maxVods: Int = 200): SearchResults =
        searchEntries(query, channels, vods.map(::Entry), maxVods)

    fun searchEntries(query: String, channels: List<Channel>, entries: List<Entry>, maxVods: Int = 200): SearchResults {
        val queryTokens = tokens(query)
        if (normalize(query).length < 2) return SearchResults(emptyList(), emptyList())

        val matchingChannels = channels
            .filter { matches("${it.name} ${it.displayName}", queryTokens) }
            .sortedWith(compareByDescending<Channel> { it.live }.thenBy { it.displayName })
        val matchingVods = entries
            .filter { containsAll(it.text, queryTokens) }
            .sortedWith(
                compareByDescending<Entry> { containsAll(it.title, queryTokens) }
                    .thenByDescending { it.vod.recordedTs },
            )
        return SearchResults(
            matchingChannels,
            matchingVods.take(maxVods.coerceAtLeast(0)).map { it.vod },
            matchingVods.size,
        )
    }
}
