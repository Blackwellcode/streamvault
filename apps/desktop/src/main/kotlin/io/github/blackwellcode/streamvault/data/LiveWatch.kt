package io.github.blackwellcode.streamvault.data

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.util.Locale

/** Part of a recording watched live; [ranges] are fractions (0..1) of its length. */
data class WatchedLive(val watchedSec: Long, val ranges: List<ClosedFloatingPointRange<Float>>)

/** What this account has watched live according to the server: time per channel and positions per recording. */
data class LiveWatchHistory(
    private val channels: Map<String, Long> = emptyMap(),
    private val recordings: Map<String, WatchedLive> = emptyMap(),
) {
    /** Total live time on the first known of [names] in seconds; 0 = nothing yet. */
    fun channelSec(vararg names: String?): Long =
        names.firstNotNullOfOrNull { it?.let { name -> channels[channelKey(name)] } } ?: 0L

    fun recording(channel: String, filename: String): WatchedLive? = recordings[recordingKey(channel, filename)]

    companion object {
        /** Channel and archive names differ only in spelling and underscores at the edges. */
        private fun channelKey(name: String) = name.trim('_').lowercase(Locale.ROOT)
        private fun recordingKey(channel: String, filename: String) = "${channelKey(channel)}/$filename"

        /** Reads the response from `/api/app/live-watch`; unusable entries are dropped. */
        fun parse(body: String): LiveWatchHistory {
            val root = JSONObject(body)
            if (!root.optBoolean("ok", false)) throw JSONException("ok missing")
            val channels = root.objects("channels").mapNotNull { item ->
                val sec = item.optDouble("watched_sec", 0.0)
                val name = item.optString("channel")
                if (name.isBlank() || !(sec > 0.0)) null else channelKey(name) to sec.toLong()
            }.toMap()
            val recordings = root.objects("items").mapNotNull { item ->
                val duration = item.optDouble("duration_sec", 0.0)
                val name = item.optString("filename")
                if (name.isBlank() || !(duration > 0.0)) return@mapNotNull null
                val ranges = item.optJSONArray("ranges").ranges(duration)
                if (ranges.isEmpty()) return@mapNotNull null
                recordingKey(item.optString("channel"), name) to
                    WatchedLive(item.optDouble("watched_sec", 0.0).toLong(), ranges)
            }.toMap()
            return LiveWatchHistory(channels, recordings)
        }

        private fun JSONObject.objects(name: String): List<JSONObject> {
            val array = optJSONArray(name) ?: return emptyList()
            return (0 until array.length()).mapNotNull(array::optJSONObject)
        }

        private fun JSONArray?.ranges(duration: Double): List<ClosedFloatingPointRange<Float>> {
            if (this == null) return emptyList()
            return (0 until length()).mapNotNull { index ->
                val pair = optJSONArray(index) ?: return@mapNotNull null
                val from = (pair.optDouble(0) / duration).coerceIn(0.0, 1.0)
                val to = (pair.optDouble(1) / duration).coerceIn(0.0, 1.0)
                if (to > from) from.toFloat()..to.toFloat() else null
            }
        }
    }
}
