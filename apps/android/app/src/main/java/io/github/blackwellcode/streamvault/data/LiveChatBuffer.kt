package io.github.blackwellcode.streamvault.data

/**
 * Ring buffer for live chat lines: removes duplicates via `(t, user, msg)`,
 * keeps at most [maxLines] lines (the oldest are dropped) and remembers the largest `t`.
 */
class LiveChatBuffer(private val maxLines: Int = MAX_LINES) {

    init {
        require(maxLines > 0) { "maxLines must be positive" }
    }

    private data class Key(val t: Double, val user: String, val msg: String)

    private val entries = ArrayList<LiveChatLine>(minOf(maxLines, MAX_LINES))
    private val keys = HashSet<Key>(minOf(maxLines, MAX_LINES))
    private var maxT: Double = 0.0

    fun add(line: LiveChatLine): List<LiveChatLine> = add(listOf(line))

    fun add(incoming: List<LiveChatLine>): List<LiveChatLine> {
        var changed = false
        for (line in incoming) {
            if (!line.t.isFinite() || line.t < 0.0) continue
            val normT = if (line.t == 0.0) 0.0 else line.t
            val key = Key(normT, line.user, line.msg)
            if (!keys.add(key)) continue
            entries.add(if (line.t == normT) line else line.copy(t = normT))
            if (normT > maxT) maxT = normT
            changed = true
        }
        if (changed) {
            entries.sortBy { it.t }
            if (entries.size > maxLines) {
                val dropCount = entries.size - maxLines
                for (i in 0 until dropCount) {
                    val old = entries[i]
                    keys.remove(Key(old.t, old.user, old.msg))
                }
                entries.subList(0, dropCount).clear()
            }
        }
        return entries.toList()
    }

    fun lines(): List<LiveChatLine> = entries.toList()

    val size: Int get() = entries.size

    /** Largest accepted `t` (Unix seconds), or `0.0` as long as no line has been present yet. */
    fun since(): Double = maxT

    fun clear() {
        entries.clear()
        keys.clear()
        maxT = 0.0
    }

    companion object {
        const val MAX_LINES = 200
    }
}
