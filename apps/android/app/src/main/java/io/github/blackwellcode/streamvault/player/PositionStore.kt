package io.github.blackwellcode.streamvault.player

import android.content.Context
import android.content.SharedPreferences
import io.github.blackwellcode.streamvault.data.WatchProgress

/**
 * Remembers the last playback position per VOD. Stored as `position|timestamp` in ms;
 * the timestamp decides which side is newer when syncing with the account.
 * A finished VOD is stored as `d|timestamp` ("watched" marker).
 * At most [MAX_ENTRIES] entries; the oldest are dropped.
 */
class PositionStore(private val prefs: SharedPreferences) {

    constructor(context: Context) : this(
        context.applicationContext.getSharedPreferences("positions", Context.MODE_PRIVATE),
    )

    private fun key(channel: String, name: String) = "$channel/$name"

    /** Position in ms, or 0 if nothing is stored. */
    fun get(channel: String, name: String): Long =
        prefs.getString(key(channel, name), null)?.substringBefore('|')?.toLongOrNull() ?: 0L

    /** Timestamp of the local entry in ms, or 0 if nothing is stored. */
    fun savedAt(channel: String, name: String): Long =
        prefs.getString(key(channel, name), null)?.substringAfter('|')?.toLongOrNull() ?: 0L

    /** true = this VOD is marked as watched. */
    fun isDone(channel: String, name: String): Boolean =
        prefs.getString(key(channel, name), null)?.startsWith("$DONE|") == true

    fun markDone(channel: String, name: String, timeMs: Long = System.currentTimeMillis()) =
        write(key(channel, name), DONE, timeMs)

    fun clear(channel: String, name: String) = prefs.edit().remove(key(channel, name)).apply()

    /** Forgets all positions (signed out or another account on this device). */
    fun clearAll() = prefs.edit().clear().apply()

    /**
     * Saves the position; near the end the VOD counts as watched, near the start a stored
     * position is removed (the "watched" marker stays when merely starting playback).
     */
    fun put(channel: String, name: String, positionMs: Long, durationMs: Long) {
        val nearStart = positionMs < MIN_RESUME_MS
        val nearEnd = durationMs > 0 && durationMs - positionMs < END_MARGIN_MS
        when {
            // Check start before end: otherwise a very short video would already count as "watched" on start.
            nearStart -> if (!isDone(channel, name)) clear(channel, name)
            nearEnd -> markDone(channel, name)
            else -> write(key(channel, name), positionMs.toString(), System.currentTimeMillis())
        }
    }

    /**
     * Merges server entries: a server entry wins only if it is newer than the
     * local timestamp. `done = true` sets the "watched" marker.
     * Pure logic without networking so it can be tested with a fake SharedPreferences.
     */
    fun merge(items: List<WatchProgress>) {
        for (item in items) {
            val k = key(item.channel, item.filename)
            val serverTimeMs = item.updatedTs * 1_000L
            // Local is newer (e.g. just rewatched here): keep the local position, even over "done".
            if (serverTimeMs <= savedAt(item.channel, item.filename)) continue
            if (item.done) {
                write(k, DONE, serverTimeMs)
                continue
            }
            val positionMs = (item.positionSec * 1_000.0).toLong()
            if (positionMs < MIN_RESUME_MS) {
                // Exact 0 is only written by "mark as unwatched" (another device); merely starting playback leaves the position untouched.
                if (item.positionSec <= 0.0) clear(item.channel, item.filename)
                continue
            }
            write(k, positionMs.toString(), serverTimeMs)
        }
    }

    /**
     * After a successful upload, stores the server time as the local entry's timestamp so only
     * the server clock counts during sync. Position or marker stays unchanged; does nothing if there is no entry.
     */
    fun restamp(channel: String, name: String, serverTimeMs: Long) {
        if (serverTimeMs <= 0L) return
        val k = key(channel, name)
        val value = prefs.getString(k, null)?.substringBefore('|') ?: return
        if (value != DONE && value.toLongOrNull() == null) return
        prefs.edit().putString(k, "$value|$serverTimeMs").apply()
    }

    /** Writes an entry with its timestamp and enforces the entry limit. */
    private fun write(k: String, value: String, stampMs: Long) {
        val editor = prefs.edit().putString(k, "$value|$stampMs")
        val all = prefs.all
        if (all.size >= MAX_ENTRIES && !all.containsKey(k)) {
            all.entries
                .sortedBy { (it.value as? String)?.substringAfter('|')?.toLongOrNull() ?: 0L }
                .take(all.size - MAX_ENTRIES + 1)
                .forEach { editor.remove(it.key) }
        }
        editor.apply()
    }

    companion object {
        const val MAX_ENTRIES = 1000
        private const val DONE = "d"
        const val MIN_RESUME_MS = 30_000L
        const val END_MARGIN_MS = 60_000L
    }
}
