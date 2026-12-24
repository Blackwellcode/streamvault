package io.github.blackwellcode.streamvault.ui

import io.github.blackwellcode.streamvault.data.Vod

/** Previous (directly above) and next (directly below) VOD in the source list. */
data class VodNeighbors(
    val previous: Vod?,
    val next: Vod?,
)

/**
 * Finds [current] in [vods] and returns its neighbors.
 *
 * Compares by [Vod.channel] and [Vod.name], not by object identity.
 * If the entry is missing (or the list is empty), both neighbors are `null`.
 * For duplicates, the first occurrence is used.
 */
fun vodNeighborsOf(vods: List<Vod>, current: Vod): VodNeighbors {
    val index = vods.indexOfFirst { it.channel == current.channel && it.name == current.name }
    if (index < 0) return VodNeighbors(previous = null, next = null)
    return VodNeighbors(
        previous = vods.getOrNull(index - 1),
        next = vods.getOrNull(index + 1),
    )
}

/** Next chronological VOD of the same channel (smallest `recordedTs` > current), otherwise null. */
fun nextPartOf(vods: List<Vod>, current: Vod): Vod? = vods
    .asSequence()
    .filter { it.channel == current.channel && it.name != current.name && it.recordedTs > current.recordedTs }
    .minByOrNull { it.recordedTs }
