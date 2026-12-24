package io.github.blackwellcode.streamvault.ui

import io.github.blackwellcode.streamvault.platform.Prefs

/** Column by which the channel list is sorted. */
enum class ChannelSort { Status, Name, Windows, Record }

/** Sorting of the channel list; without [reversed], what is live, switched on or first in the alphabet comes first. */
data class ChannelOrder(val by: ChannelSort = ChannelSort.Status, val reversed: Boolean = false) {
    /** Click on a column header: the same column reverses, another one starts from the front. */
    fun clicked(column: ChannelSort): ChannelOrder = if (column == by) copy(reversed = !reversed) else ChannelOrder(column)
}

/** Remembered sorting; without a file ([Prefs] with null) only for this session. */
class ChannelListPrefs(private val prefs: Prefs = Prefs(null)) {
    var order: ChannelOrder
        get() {
            val parts = prefs.getString(KEY, null).orEmpty().split(' ')
            val by = ChannelSort.entries.firstOrNull { it.name == parts.first() } ?: return ChannelOrder()
            return ChannelOrder(by, reversed = parts.getOrNull(1) == "reversed")
        }
        set(value) = prefs.edit().putString(KEY, value.by.name + if (value.reversed) " reversed" else "").apply()

    private companion object {
        const val KEY = "order"
    }
}

/** Sorts by the chosen column; on a tie live first, then by name. */
internal fun sortChannels(
    entries: List<ChannelEntry>,
    order: ChannelOrder,
    switchesOf: (ChannelEntry) -> ChannelSwitches,
): List<ChannelEntry> {
    val column: Comparator<ChannelEntry> = when (order.by) {
        ChannelSort.Status -> compareByDescending { it.live }
        ChannelSort.Name -> compareBy { it.displayName.lowercase() }
        ChannelSort.Windows -> compareByDescending { switchesOf(it).windows }
        ChannelSort.Record -> compareByDescending { switchesOf(it).record }
    }
    return entries.sortedWith(
        (if (order.reversed) column.reversed() else column)
            .thenByDescending { it.live }.thenBy { it.displayName.lowercase() },
    )
}
