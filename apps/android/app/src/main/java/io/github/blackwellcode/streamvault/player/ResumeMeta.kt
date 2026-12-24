package io.github.blackwellcode.streamvault.player

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import org.json.JSONException
import org.json.JSONObject
import io.github.blackwellcode.streamvault.data.Vod

/**
 * Stores metadata for started VODs so "Continue watching" still shows them even if they are not
 * in the loaded pages of "Latest". At most [MAX_ENTRIES]; the oldest are dropped.
 */
class ResumeMeta(
    private val prefs: SharedPreferences,
    private val logError: (String, Throwable) -> Unit = { msg, e -> Log.e(TAG, msg, e) },
) {

    constructor(context: Context) : this(
        context.applicationContext.getSharedPreferences("resume_meta", Context.MODE_PRIVATE),
    )

    fun put(vod: Vod, nowMs: Long = System.currentTimeMillis()) {
        val key = "${vod.channel}/${vod.name}"
        val json = JSONObject()
            .put("channel", vod.channel)
            .put("name", vod.name)
            .put("title", vod.title)
            .put("category", vod.category)
            .put("durationSec", vod.durationSec)
            .put("recordedTs", vod.recordedTs)
            .put("sizeBytes", vod.sizeBytes ?: JSONObject.NULL)
            .put("thumbUrl", vod.thumbUrl)
            .put("mediaUrl", vod.mediaUrl)
            .put("chatUrl", vod.chatUrl)
            .put(SAVED_AT, nowMs)
        val editor = prefs.edit().putString(key, json.toString())
        val others = prefs.all.filterKeys { it != key }
        if (others.size >= MAX_ENTRIES) {
            others.entries
                .sortedBy { parse(it.value)?.optLong(SAVED_AT) ?: 0L }
                .take(others.size - MAX_ENTRIES + 1)
                .forEach { editor.remove(it.key) }
        }
        editor.apply()
    }

    fun all(): List<Vod> = prefs.all.values.mapNotNull { parse(it) }.mapNotNull { toVod(it) }

    fun clear() = prefs.edit().clear().apply()

    private fun parse(value: Any?): JSONObject? = try {
        (value as? String)?.let { JSONObject(it) }
    } catch (e: JSONException) {
        logError("Saved VOD unreadable", e)
        null
    }

    private fun toVod(json: JSONObject): Vod? = try {
        Vod(
            channel = json.getString("channel"),
            name = json.getString("name"),
            title = json.getString("title"),
            category = json.getString("category"),
            durationSec = json.getLong("durationSec"),
            recordedTs = json.getLong("recordedTs"),
            sizeBytes = if (json.isNull("sizeBytes")) null else json.getLong("sizeBytes"),
            thumbUrl = json.getString("thumbUrl"),
            mediaUrl = json.getString("mediaUrl"),
            chatUrl = json.getString("chatUrl"),
        )
    } catch (e: JSONException) {
        logError("Saved VOD incomplete", e)
        null
    }

    companion object {
        const val MAX_ENTRIES = 50
        private const val SAVED_AT = "savedAt"
        private const val TAG = "StreamVaultResume"
    }
}

/** "Continue watching": started VODs from the list and from saved metadata, most recently watched first. */
internal fun resumeVods(
    recent: List<Vod>,
    remembered: List<Vod>,
    progressOf: (Vod) -> Float?,
    savedAt: (Vod) -> Long,
    limit: Int = 12,
): List<Vod> = (recent + remembered)
    .distinctBy { it.channel to it.name }
    .filter { vod -> progressOf(vod)?.let { it in 0.02f..0.97f } == true }
    .sortedByDescending(savedAt)
    .take(limit)
