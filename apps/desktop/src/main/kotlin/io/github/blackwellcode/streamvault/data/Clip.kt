package io.github.blackwellcode.streamvault.data

import org.json.JSONException
import org.json.JSONObject

enum class ClipStatus { QUEUED, WAITING, RUNNING, DONE, ERROR }

data class ClipJob(
    val id: String,
    val status: ClipStatus,
    val message: String,
    val streamer: String,
    val clipFilename: String?,
    val mediaUrl: String?,
    val durationSec: Double?
)

sealed interface ClipResult { 
    data class Ok(val job: ClipJob) : ClipResult
    data object LoggedOut : ClipResult
    data object Forbidden : ClipResult
    data class Failed(val message: String) : ClipResult
}

object ClipParsing {
    fun job(body: String): ClipJob {
        val json = JSONObject(body)

        // id: from "job_id", otherwise "id"; missing -> JSONException
        val id = if (json.has("job_id") && !json.isNull("job_id")) json.getString("job_id")
            else if (json.has("id") && !json.isNull("id")) json.getString("id")
            else throw JSONException("Missing id")

        // status: "queued","waiting","running","done","error"
        val statusStr = if (json.has("status") && !json.isNull("status")) json.getString("status") else "error"
        val status = when (statusStr) {
            "queued" -> ClipStatus.QUEUED
            "waiting" -> ClipStatus.WAITING
            "running" -> ClipStatus.RUNNING
            "done" -> ClipStatus.DONE
            "error" -> ClipStatus.ERROR
            else -> ClipStatus.RUNNING
        }

        // message: missing -> ""
        val message = if (json.has("message") && !json.isNull("message")) json.getString("message") else ""

        // streamer: missing -> ""
        val streamer = if (json.has("streamer") && !json.isNull("streamer")) json.getString("streamer") else ""

        // clipFilename: empty or null -> null
        val clipFilename = if (json.has("clip_filename") && !json.isNull("clip_filename")) {
            val cf = json.getString("clip_filename")
            if (cf.isEmpty()) null else cf
        } else null

        // mediaUrl: only relative paths that start with "/", not with "//"
        val mediaUrl = if (json.has("media_url") && !json.isNull("media_url")) {
            val mu = json.getString("media_url")
            if (mu.startsWith("/") && !mu.startsWith("//")) mu else null
        } else null

        // duration_sec: number or null
        val durationSec = if (json.has("duration_sec") && !json.isNull("duration_sec")) json.getDouble("duration_sec") else null

        return ClipJob(id = id, status = status, message = message, streamer = streamer,
            clipFilename = clipFilename, mediaUrl = mediaUrl, durationSec = durationSec)
    }

    fun errorMessage(body: String): String? {
        try {
            val json = JSONObject(body)
            val msg = if (json.has("message") && !json.isNull("message")) json.getString("message") else null
            if (msg != null) return msg
            return if (json.has("error") && !json.isNull("error")) json.getString("error") else null
        } catch (e: JSONException) {
            return null
        }
    }
}

object ClipPolling {
    const val INTERVAL_MS = 1_000L
    const val TIMEOUT_MS = 180_000L

    fun isFinal(status: ClipStatus): Boolean {
        return status == ClipStatus.DONE || status == ClipStatus.ERROR
    }
}

object ClipFiles {
    const val RELATIVE_DIR = "Movies/StreamVault"

    fun safeDisplayName(clipFilename: String?, nowMs: Long): String {
        // empty/null -> default name
        val name = clipFilename?.takeUnless { it.isBlank() } ?: ""
        if (name.isEmpty()) {
            return "StreamVault_Clip_$nowMs.mp4"
        }

        // only the file name part (after the last / or \)
        val namePart = name.substringAfterLast('/').substringAfterLast('\\')

        // allowed characters [A-Za-z0-9._-], others -> "_"
        // must not start with "." -> remove leading dots
        val cleaned = namePart.replace(Regex("[^A-Za-z0-9._-]"), "_").trimStart('.')
        if (cleaned.removeSuffix(".mp4").isEmpty()) {
            return "StreamVault_Clip_$nowMs.mp4"
        }

        // must end with ".mp4", otherwise append it
        val withExtension = if (cleaned.endsWith(".mp4")) cleaned else "$cleaned.mp4"

        // at most 120 characters including the extension (keep the extension)
        return if (withExtension.length > 120) withExtension.substring(0, 116) + ".mp4" else withExtension
    }
}
