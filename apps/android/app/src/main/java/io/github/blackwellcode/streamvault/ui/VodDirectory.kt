package io.github.blackwellcode.streamvault.ui

import java.util.Locale
import io.github.blackwellcode.streamvault.data.Channel
import io.github.blackwellcode.streamvault.data.Vod
import io.github.blackwellcode.streamvault.search.SearchIndex

/** Streamer filter above the list of all recordings. */
internal data class VodStreamer(val key: String, val label: String, val count: Int)

/** Same streamer across two sources: YouTube recordings are stored on the server under `<name>_youtube`. */
internal fun streamerKey(name: String): String =
    name.lowercase(Locale.ROOT).removeSuffix("_youtube").trim('_').ifEmpty { name.lowercase(Locale.ROOT) }

/**
 * All known recordings, newest first. Home screen “Latest” items are included so something
 * is shown immediately while the directory is still loading.
 */
internal fun allVods(index: List<SearchIndex.Entry>, recent: List<Vod>): List<SearchIndex.Entry> {
    val known = index.mapTo(HashSet()) { it.vod.channel to it.vod.name }
    return (index + recent.filter { known.add(it.channel to it.name) }.map(SearchIndex::Entry))
        .sortedByDescending { it.vod.recordedTs }
}

/** Streamers with recordings: channels in the usual order first, then the rest by count. */
internal fun vodStreamers(vods: List<SearchIndex.Entry>, channels: List<Channel>): List<VodStreamer> {
    val names = LinkedHashMap<String, String>()
    // When a streamer has both a Twitch and a YouTube source, use the Twitch source name.
    channels.forEach { c ->
        val key = streamerKey(c.name)
        if (key !in names || !c.name.endsWith("_youtube", ignoreCase = true)) names[key] = c.displayName
    }
    val counts = vods.groupingBy { streamerKey(it.vod.channel) }.eachCount()
    val known = names.mapNotNull { (key, label) -> counts[key]?.let { VodStreamer(key, label, it) } }
    val rest = counts.filterKeys { it !in names }.map { (key, count) -> VodStreamer(key, key, count) }
        .sortedWith(compareByDescending<VodStreamer> { it.count }.thenBy { it.label })
    return known + rest
}

/** Filters by streamer and search terms; ignores umlauts, underscores, and case. */
internal fun searchVods(vods: List<SearchIndex.Entry>, streamer: String?, query: String): List<Vod> {
    val words = SearchIndex.tokens(query)
    return vods.filter { entry ->
        (streamer == null || streamerKey(entry.vod.channel) == streamer) &&
            (words.isEmpty() || SearchIndex.containsAll(entry.text, words))
    }.map { it.vod }
}

/** Line below the heading: count and whether the directory is complete. */
internal fun directoryStatus(shown: Int, total: Int, filtered: Boolean, indexing: Boolean, partial: Boolean): String =
    listOfNotNull(
        if (filtered) "$shown of $total recordings" else if (total == 1) "1 recording" else "$total recordings",
        when {
            indexing -> "loading…"
            partial -> "incomplete"
            else -> null
        },
    ).joinToString(" · ")
