package io.github.blackwellcode.streamvault.admin

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * Parses the JSON responses of the admin API.
 * Missing or server-failed sections (`null`) become empty values.
 * Throws [JSONException] if the response itself is not a JSON object.
 */
object AdminParsing {

    fun overview(body: String): AdminOverview {
        val o = JSONObject(body)
        val stats = o.optJSONObject("sys_stats")
        return AdminOverview(
            failed = strings(o.optJSONArray("failed")),
            load = doubles(o.optJSONArray("sys_load")),
            cpu = stats?.optString("cpu").orEmpty(),
            ramPct = stats?.optInt("ram") ?: 0,
            diskPct = stats?.optInt("disk") ?: 0,
            storage = o.optJSONObject("storage")?.let {
                StorageInfo(it.str("total_str"), it.str("free_str"), it.optDouble("pct", 0.0).toInt())
            },
            taskQueue = taskQueue(o.optJSONObject("task_queue")),
            recordingHealth = objects(o.optJSONArray("recording_health")).map {
                RecordingRow(
                    name = it.str("name"),
                    status = it.str("status"),
                    statusLabel = it.str("status_label"),
                    filename = it.str("filename"),
                    sizeStr = it.str("size_str"),
                    updatedAge = it.str("updated_age"),
                    fresh = it.flag("fresh"),
                    viewers = it.optInt("viewers"),
                    title = it.str("title"),
                    category = it.str("category"),
                    statusMessage = it.str("status_message"),
                )
            },
            recentErrors = objects(o.optJSONArray("recent_task_errors")).map {
                TaskErrorRow(it.str("type"), it.str("status"), it.str("error"), it.str("age"))
            },
            bans = strings(o.optJSONArray("bans")),
            loginLogs = objects(o.optJSONArray("login_logs")).map {
                LoginLogRow(it.str("ip"), it.str("username"), it.flag("success"), it.optDouble("ts", 0.0).toLong())
            },
            clipSettings = clipSettings(o.optJSONObject("clip_settings")),
            backups = objects(o.optJSONArray("backups")).map {
                BackupRow(it.str("filename"), it.str("size_str"), it.str("date_str"), it.flag("on_disk", true))
            },
            archives = objects(o.optJSONObject("channels")?.optJSONArray("archives")).map { a ->
                ArchiveRow(
                    archive = a.str("archive"),
                    sources = objects(a.optJSONArray("sources")).map {
                        SourceRow(
                            name = it.str("name"),
                            platform = it.str("platform").ifEmpty { "twitch" },
                            record = it.flag("record"),
                            live = it.flag("live"),
                            recording = it.flag("recording"),
                            sourceUrl = it.str("source_url"),
                        )
                    },
                )
            },
            vodAccessDefaults = strings(o.optJSONObject("vod_access")?.optJSONArray("defaults")),
            vodAccessCandidates = strings(o.optJSONObject("vod_access")?.optJSONArray("candidates")),
            // Without the "failed" field the server says nothing about failures: do not trust an empty list then.
            channelsMissing = o.optJSONArray("failed")?.let { "channels" in strings(it) }
                ?: ((o.optJSONObject("channels")?.optJSONArray("archives")?.length() ?: 0) == 0),
        )
    }

    /** CSRF token from the overview or `/api/app/channels`; null if missing. */
    fun csrfToken(body: String): String? = try {
        JSONObject(body).optString("csrf_token").takeIf { it.isNotBlank() }
    } catch (e: JSONException) {
        null
    }

    fun users(body: String): List<AdminUser> = objects(JSONObject(body).optJSONArray("users")).map {
        AdminUser(
            username = it.str("username"),
            email = it.str("email"),
            role = it.str("role").ifEmpty { "viewer" },
            active = it.flag("active"),
            groupId = if (it.isNull("group_id") || !it.has("group_id")) null else it.optLong("group_id"),
            groupName = it.str("group_name"),
            isSystemAdmin = it.flag("is_system_admin"),
            lastSeenAt = it.optDouble("last_seen_at", 0.0).toLong(),
            lastLoginAt = it.optDouble("last_login_at", 0.0).toLong(),
        )
    }

    fun groups(body: String): List<AdminGroup> = objects(JSONObject(body).optJSONArray("groups")).map {
        AdminGroup(it.optLong("id"), it.str("name"), it.str("description"), it.optInt("member_count"))
    }

    /**
     * Response of an action. Handles the app-mode format `{ok, msg, error}` and the JSON routes
     * (`{ok, error}` or `{ok, message}`). Non-JSON: ok based on HTTP status, with no message.
     */
    fun outcome(httpOk: Boolean, body: String): ActionOutcome {
        val o = try {
            JSONObject(body)
        } catch (e: JSONException) {
            return ActionOutcome(httpOk, null)
        }
        val error = o.str("error").takeIf { it.isNotBlank() }
        val msg = (o.str("msg").ifBlank { o.str("message") }).takeIf { it.isNotBlank() }
        // "success" is returned by the XHR branches of the VOD routes (/vod/delete, /vod/rename, /vod/info).
        val ok = when {
            o.has("ok") -> o.flag("ok")
            o.has("success") -> o.flag("success")
            else -> httpOk && error == null
        }
        return ActionOutcome(ok = ok, message = if (ok) msg ?: error else error ?: msg)
    }

    /**
     * true if a 400 is an application response from the route (its own error code or
     * `success` field of the VOD routes) and not a server-generated error page (`http_400`).
     */
    fun isActionReply(body: String): Boolean {
        val o = try {
            JSONObject(body)
        } catch (e: JSONException) {
            return false
        }
        val code = o.optString("error")
        return o.has("success") || (code.isNotBlank() && !code.startsWith("http_"))
    }

    /** Error code of a JSON error response (`error`), otherwise null. */
    fun errorCode(body: String): String? = try {
        JSONObject(body).optString("error").takeIf { it.isNotBlank() }
    } catch (e: JSONException) {
        null
    }

    private fun taskQueue(o: JSONObject?): TaskQueue {
        if (o == null) return TaskQueue(0, emptyList(), "")
        return TaskQueue(
            totalActive = o.optInt("total_active"),
            tasks = objects(o.optJSONArray("tasks")).map {
                TaskRow(
                    id = it.optLong("id"),
                    type = it.str("type"),
                    status = it.str("status"),
                    label = it.str("label"),
                    attempts = it.optInt("attempts"),
                    error = it.str("error"),
                    age = it.str("age"),
                )
            },
            error = o.str("error"),
        )
    }

    private fun clipSettings(o: JSONObject?): ClipSettings = ClipSettings(
        prerollSec = o?.optInt("preroll_sec", 30) ?: 30,
        postrollSec = o?.optInt("postroll_sec", 0) ?: 0,
        hotkey = o?.str("hotkey").orEmpty(),
        quality = o?.str("quality")?.ifEmpty { null } ?: "fast",
        includeAudio = o?.flag("include_audio", true) ?: true,
    )

    /** Text of a field; JSON null and missing fields become "". */
    private fun JSONObject.str(key: String): String = if (isNull(key)) "" else optString(key)

    private fun objects(a: JSONArray?): List<JSONObject> =
        if (a == null) emptyList() else (0 until a.length()).mapNotNull { a.optJSONObject(it) }

    private fun strings(a: JSONArray?): List<String> =
        if (a == null) emptyList() else (0 until a.length()).mapNotNull { i -> a.opt(i)?.takeIf { it != JSONObject.NULL }?.toString() }

    private fun doubles(a: JSONArray?): List<Double> =
        if (a == null) emptyList() else (0 until a.length()).map { a.optDouble(it, 0.0) }

    /** Boolean value that the server returns either as a boolean or as 0/1 (SQLite). */
    private fun JSONObject.flag(key: String, default: Boolean = false): Boolean = when (val v = opt(key)) {
        is Boolean -> v
        is Number -> v.toInt() != 0
        is String -> v.equals("true", ignoreCase = true) || v == "1"
        else -> default
    }
}
