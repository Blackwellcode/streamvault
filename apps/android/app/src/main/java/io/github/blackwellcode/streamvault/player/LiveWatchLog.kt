package io.github.blackwellcode.streamvault.player

import android.content.Context
import android.content.SharedPreferences
import io.github.blackwellcode.streamvault.data.Vod

/** What a section watched live means for a VOD. */
data class LiveWatched(val positionMs: Long, val done: Boolean, val watchedUntilMs: Long)

/**
 * Remembers per channel which time ranges played in the live player and maps them onto the
 * VOD created later (its start time is in its file name, the server provides it as `recordedTs`).
 */
class LiveWatchLog(
    private val prefs: SharedPreferences,
    private val now: () -> Long = System::currentTimeMillis,
) {

    constructor(context: Context) : this(
        context.applicationContext.getSharedPreferences("live_watch", Context.MODE_PRIVATE),
    )

    /** Records that for [channel] the frame from time [contentMs] (wall-clock time in ms) is currently playing. */
    fun record(channel: String, contentMs: Long) {
        val oldest = now() - KEEP_MS
        val segments = segments(channel).filter { it.last >= oldest }.toMutableList()
        val last = segments.lastOrNull()
        when {
            last == null || contentMs > last.last + MAX_GAP_MS || contentMs < last.first ->
                segments += contentMs..contentMs
            contentMs > last.last -> segments[segments.lastIndex] = last.first..contentMs
        }
        val text = segments.takeLast(MAX_SEGMENTS).joinToString(";") { "${it.first}-${it.last}" }
        prefs.edit().putString(SEGMENTS + key(channel), text).apply()
    }

    /**
     * Position that what was watched live results in for [vod]; null if none of it is in the VOD or it
     * was already adopted. Watched to the end only counts as "watched" if at least half
     * played live: someone who only joins at the end should not lose the VOD.
     */
    fun watchedIn(vod: Vod): LiveWatched? {
        // Without a time of day in the name, the server only provides the date or file time: cannot be matched.
        if (vod.recordedTs <= 0L || vod.durationSec <= 0L || !START_TIME.containsMatchIn(vod.name)) return null
        val startMs = vod.recordedTs * 1_000L
        val endMs = startMs + vod.durationSec * 1_000L
        // If it just ended, the recording may still grow: try again later.
        if (now() - endMs < SETTLE_MS) return null
        val parts = segments(vod.channel).mapNotNull { s ->
            val from = maxOf(s.first, startMs)
            val to = minOf(s.last, endMs)
            if (to > from) from..to else null
        }
        val until = parts.maxOfOrNull { it.last } ?: return null
        // Rewound parts overlap: each position counts only once.
        var watched = 0L
        var countedTo = startMs
        for (p in parts.sortedBy { it.first }) {
            watched += maxOf(0L, p.last - maxOf(p.first, countedTo))
            countedTo = maxOf(countedTo, p.last)
        }
        if (watched < PositionStore.MIN_RESUME_MS || until <= appliedUntil(vod)) return null
        val atEnd = endMs - until < PositionStore.END_MARGIN_MS
        if (atEnd && watched * 2 < endMs - startMs) return null
        return LiveWatched(positionMs = until - startMs, done = atEnd, watchedUntilMs = until)
    }

    /** [vod] has been given this position; only again after live viewing continued afterwards. */
    fun markApplied(vod: Vod, watched: LiveWatched) {
        val editor = prefs.edit().putString(APPLIED + key(vod), watched.watchedUntilMs.toString())
        val oldest = now() - KEEP_MS
        prefs.all.forEach { (k, v) ->
            if (k.startsWith(APPLIED) && ((v as? String)?.toLongOrNull() ?: 0L) < oldest) editor.remove(k)
        }
        editor.apply()
    }

    fun clear() = prefs.edit().clear().apply()

    private fun appliedUntil(vod: Vod): Long = prefs.getString(APPLIED + key(vod), null)?.toLongOrNull() ?: 0L

    private fun segments(channel: String): List<LongRange> =
        prefs.getString(SEGMENTS + key(channel), null).orEmpty().split(';').mapNotNull { part ->
            val from = part.substringBefore('-').toLongOrNull()
            val to = part.substringAfter('-', "").toLongOrNull()
            if (from != null && to != null) from..to else null
        }

    private fun key(channel: String) = channel.lowercase()

    private fun key(vod: Vod) = "${key(vod.channel)}/${vod.name}"

    companion object {
        /** Interval of reports during playback. */
        const val TICK_MS = 10_000L

        /** Shorter gaps (buffering, reconnecting) count as watched continuously. */
        private const val MAX_GAP_MS = 45_000L
        private const val SETTLE_MS = 120_000L
        private const val KEEP_MS = 30L * 24 * 60 * 60 * 1_000
        private const val MAX_SEGMENTS = 200
        private const val SEGMENTS = "s|"
        private const val APPLIED = "a|"
        private val START_TIME = Regex("""\d{4}[-_]?\d{2}[-_]?\d{2}_\d{2}-?\d{2}-?\d{2}""")
    }
}
