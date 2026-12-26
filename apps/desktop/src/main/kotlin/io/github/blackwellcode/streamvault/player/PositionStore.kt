package io.github.blackwellcode.streamvault.player

import io.github.blackwellcode.streamvault.platform.Prefs
import io.github.blackwellcode.streamvault.data.WatchProgress

/**
 * Remembers the last playback position per VOD. Stored as `position|timestamp` in ms;
 * the timestamp decides which side is newer when syncing with the account.
 * At most [MAX_ENTRIES] entries; the oldest are dropped.
 */
class PositionStore(private val prefs: Prefs) {

    constructor() : this(Prefs.named("positions"))

    private fun key(channel: String, name: String) = "$channel/$name"

    private fun entries(): Map<String, String> = prefs.all - OWNER

    /** Forgets every position; the server still has those of the account. */
    fun clear() {
        val editor = prefs.edit()
        prefs.all.keys.forEach(editor::remove)
        editor.apply()
    }

    /**
     * Assigns the positions to the account that just signed in. Positions of another or an unknown
     * account are dropped, so that nobody sees them or uploads them under the wrong name.
     */
    fun switchOwner(server: String, username: String) {
        val owner = "${username.trim().lowercase()}@$server"
        if (prefs.getString(OWNER, null) == owner) return
        clear()
        prefs.edit().putString(OWNER, owner).apply()
    }

    /** Position in ms, or 0 if nothing is stored. */
    fun get(channel: String, name: String): Long =
        prefs.getString(key(channel, name), null)?.substringBefore('|')?.toLongOrNull() ?: 0L

    /** Timestamp of the local entry in ms, or 0 if nothing is stored. */
    fun savedAt(channel: String, name: String): Long =
        prefs.getString(key(channel, name), null)?.substringAfter('|')?.toLongOrNull() ?: 0L

    /** Saves the position; near the start or end the entry is deleted. */
    fun put(channel: String, name: String, positionMs: Long, durationMs: Long) {
        val k = key(channel, name)
        val nearStart = positionMs < MIN_RESUME_MS
        val nearEnd = durationMs > 0 && durationMs - positionMs < END_MARGIN_MS
        if (nearStart || nearEnd) {
            prefs.edit().remove(k).apply()
            return
        }
        write(k, positionMs, System.currentTimeMillis())
    }

    /**
     * Merges server entries: a server entry takes over only if it is newer than the
     * local timestamp. `done = true` deletes the local entry (list shows “Watched”).
     * Pure logic without network so it can be tested with a fake SharedPreferences.
     */
    fun merge(items: List<WatchProgress>) {
        val all = entries().toMutableMap()
        val editor = prefs.edit()
        var changed = false
        for (item in items) {
            val k = key(item.channel, item.filename)
            val serverTimeMs = item.updatedTs * 1_000L
            val localTimeMs = all[k]?.substringAfter('|')?.toLongOrNull() ?: 0L
            // Local is newer (e.g. just rewatched here): keep the local position, even over "done".
            if (serverTimeMs <= localTimeMs) continue
            if (item.done) {
                if (all.remove(k) != null) {
                    editor.remove(k)
                    changed = true
                }
                continue
            }
            val positionMs = (item.positionSec * 1_000.0).toLong()
            if (positionMs < MIN_RESUME_MS) {
                // Newer server position near the start: stop offering the local entry.
                if (all.remove(k) != null) {
                    editor.remove(k)
                    changed = true
                }
                continue
            }
            all[k] = "$positionMs|$serverTimeMs"
            editor.putString(k, all.getValue(k))
            changed = true
        }
        if (all.size > MAX_ENTRIES) {
            all.entries
                .sortedBy { it.value.substringAfter('|').toLongOrNull() ?: 0L }
                .take(all.size - MAX_ENTRIES)
                .forEach {
                    all.remove(it.key)
                    editor.remove(it.key)
                    changed = true
                }
        }
        if (changed) editor.apply()
    }

    /**
     * After a successful upload, adopts the server time as the local entry's timestamp so that only
     * the server clock counts when syncing. The position stays unchanged; if there is no entry, nothing happens.
     */
    fun restamp(channel: String, name: String, serverTimeMs: Long) {
        if (serverTimeMs <= 0L) return
        val k = key(channel, name)
        val positionMs = prefs.getString(k, null)?.substringBefore('|')?.toLongOrNull() ?: return
        prefs.edit().putString(k, "$positionMs|$serverTimeMs").apply()
    }

    /** Writes an entry with its timestamp and enforces the entry limit. */
    private fun write(k: String, positionMs: Long, stampMs: Long) {
        val editor = prefs.edit().putString(k, "$positionMs|$stampMs")
        val all = entries()
        if (all.size >= MAX_ENTRIES && !all.containsKey(k)) {
            all.entries
                .sortedBy { it.value.substringAfter('|').toLongOrNull() ?: 0L }
                .take(all.size - MAX_ENTRIES + 1)
                .forEach { editor.remove(it.key) }
        }
        editor.apply()
    }

    companion object {
        /** No collision with positions: their keys always contain a slash. */
        private const val OWNER = "owner"
        const val MAX_ENTRIES = 300
        const val MIN_RESUME_MS = 30_000L
        const val END_MARGIN_MS = 60_000L
    }
}
