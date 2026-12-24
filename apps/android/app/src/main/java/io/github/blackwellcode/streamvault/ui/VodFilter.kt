package io.github.blackwellcode.streamvault.ui

import io.github.blackwellcode.streamvault.data.Vod

enum class VodStatus(val label: String) {
    All("All"),
    Unwatched("Unwatched"),
    InProgress("In progress"),
    Watched("Watched"),
}

internal fun isVodFilterActive(query: String, status: VodStatus): Boolean =
    query.isNotBlank() || status != VodStatus.All

fun filterVods(
    vods: List<Vod>,
    query: String,
    status: VodStatus,
    progressOf: (Vod) -> Float?,
    watchedOf: (Vod) -> Boolean,
): List<Vod> {
    val trimmed = query.trim()
    if (trimmed.isEmpty() && status == VodStatus.All) return vods
    val words = if (trimmed.isEmpty()) emptyList() else trimmed.split(WHITESPACE)
    return vods.filter { vod ->
        val matchesStatus = when (status) {
            VodStatus.All -> true
            VodStatus.Watched -> watchedOf(vod)
            VodStatus.InProgress -> !watchedOf(vod) && progressOf(vod) != null
            VodStatus.Unwatched -> !watchedOf(vod) && progressOf(vod) == null
        }
        if (!matchesStatus) {
            false
        } else if (words.isEmpty()) {
            true
        } else {
            val haystack = "${vod.title} ${vod.category}"
            words.all { word -> haystack.contains(word, ignoreCase = true) }
        }
    }
}

private val WHITESPACE = Regex("\\s+")
