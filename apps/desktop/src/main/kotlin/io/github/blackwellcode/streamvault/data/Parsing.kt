package io.github.blackwellcode.streamvault.data

import okhttp3.HttpUrl
import org.json.JSONException
import org.json.JSONObject

/** optString returns the text "null" for JSON null; that counts as missing, like empty. */
/** Like [optText], but does not discard the text "null": for chat content that may read exactly like that. */
internal fun JSONObject.optRaw(key: String): String? =
    if (isNull(key)) null else optString(key).takeUnless { it.isBlank() }

internal fun JSONObject.optText(key: String): String? =
    if (isNull(key)) null else optString(key).takeUnless { it.isBlank() || it == "null" }

/** Pure helper functions without network access, so they can be tested with unit tests. */
internal object Parsing {

    private val hiddenCsrf = Regex(
        """<input[^>]*name=["']csrf_token["'][^>]*>""",
        RegexOption.IGNORE_CASE,
    )
    private val metaCsrf = Regex(
        """<meta[^>]*name=["']csrf-token["'][^>]*>""",
        RegexOption.IGNORE_CASE,
    )
    private val valueAttr = Regex("""\bvalue=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
    private val contentAttr = Regex("""\bcontent=["']([^"']+)["']""", RegexOption.IGNORE_CASE)

    /** CSRF token from the hidden field of the login form. */
    fun loginCsrf(html: String): String? =
        hiddenCsrf.find(html)?.value?.let { valueAttr.find(it)?.groupValues?.get(1) }

    /** CSRF token from `<meta name="csrf-token">` on normal pages (for POST /logout). */
    fun metaCsrf(html: String): String? =
        metaCsrf.find(html)?.value?.let { contentAttr.find(it)?.groupValues?.get(1) }

    /** Path of a redirect target (absolute or relative). */
    fun redirectPath(base: HttpUrl, location: String?): String? =
        location?.let { base.resolve(it)?.encodedPath }

    fun isTermsError(body: String): Boolean = try {
        JSONObject(body).optString("error") == "terms_acceptance_required"
    } catch (e: JSONException) {
        false
    }

    /** Builds `/<prefix...>/<channel>/<file>` with correctly encoded path segments. */
    private fun mediaPath(base: HttpUrl, prefix: String, channel: String, name: String): String {
        val b = base.newBuilder().encodedPath("/")
        prefix.split('/').forEach { b.addPathSegment(it) }
        return b.addPathSegment(channel).addPathSegment(name).build().toString()
    }

    private fun absolute(base: HttpUrl, path: String?): String? =
        path?.takeIf { it.isNotBlank() }?.let { base.resolve(it)?.toString() }

    private fun vodFrom(base: HttpUrl, o: JSONObject, channelFallback: String?): Vod {
        val channel = o.optText("streamer_name") ?: channelFallback.orEmpty()
        val name = o.getString("name")
        return Vod(
            channel = channel,
            name = name,
            title = o.optText("title") ?: name,
            category = o.optText("category").orEmpty(),
            durationSec = o.optLong("duration_sec"),
            recordedTs = o.optLong("recorded_ts"),
            sizeBytes = if (o.has("size_bytes") && !o.isNull("size_bytes")) o.optLong("size_bytes") else null,
            thumbUrl = absolute(base, o.optText("thumb_url"))
                ?: mediaPath(base, "thumb", channel, name),
            mediaUrl = absolute(base, o.optText("media_url"))
                ?: mediaPath(base, "media", channel, name),
            chatUrl = absolute(base, o.optText("chat_url"))
                ?: mediaPath(base, "chat/vod", channel, name),
        )
    }

    private fun vodPage(base: HttpUrl, json: JSONObject, channel: String?): VodPage {
        val arr = json.optJSONArray("vods")
        val vods = buildList {
            if (arr != null) for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                if (o.optText("name") == null) continue
                add(vodFrom(base, o, channel))
            }
        }
        return VodPage(
            page = json.optInt("page", 1),
            totalPages = json.optInt("total_pages", 1),
            totalCount = json.optInt("total_count", vods.size),
            vods = vods,
        )
    }

    /** `/api/dashboard/recent_vods` */
    fun recentVods(base: HttpUrl, body: String): VodPage = vodPage(base, JSONObject(body), null)

    /** `/api/app/channels/<channel>/vods` */
    fun channelVods(base: HttpUrl, body: String): VodPage {
        val json = JSONObject(body)
        return vodPage(base, json, json.optText("channel"))
    }

    /** `/api/app/channels` */
    fun channels(base: HttpUrl, body: String): ChannelList {
        val json = JSONObject(body)
        val arr = json.optJSONArray("channels")
        val list = buildList {
            if (arr != null) for (i in 0 until arr.length()) {
                val c = arr.optJSONObject(i) ?: continue
                val name = c.optText("name") ?: continue
                add(
                    Channel(
                        name = name,
                        displayName = c.optText("display_name") ?: name,
                        avatarUrl = absolute(base, c.optText("avatar_url")),
                        bannerUrl = absolute(base, c.optText("banner_url")),
                        live = c.optBoolean("live"),
                        vodCount = c.optInt("vod_count"),
                        latestTs = c.optLong("latest_ts"),
                        twitchLogin = c.optText("twitch_login"),
                        twitchLive = c.optBoolean("twitch_live"),
                        viewers = if (c.isNull("viewers")) null else c.optInt("viewers", -1).takeIf { it >= 0 },
                        twitchTitle = c.optText("twitch_title"),
                        twitchGame = c.optText("twitch_game"),
                    ),
                )
            }
        }
        return ChannelList(
            role = json.optText("role").orEmpty(),
            vodsAllowed = json.optBoolean("vods_allowed", true),
            channels = list,
            twitchBrowser = json.optBoolean("twitch_browser", false),
        )
    }

    /**
     * `items` from `/api/app/progress`. Entries without a channel/file or with unusable
     * numbers are skipped, so that a single defective entry does not block the rest.
     */
    fun progressItems(body: String): List<WatchProgress> {
        val arr = JSONObject(body).optJSONArray("items") ?: return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                if (o.isNull("channel") || o.isNull("filename")) continue
                val channel = o.optString("channel").trim()
                val filename = o.optString("filename").trim()
                if (channel.isEmpty() || filename.isEmpty()) continue
                val position = if (o.isNull("position_sec")) 0.0 else o.optDouble("position_sec", 0.0)
                if (!position.isFinite() || position < 0.0) continue
                val duration = o.optDouble("duration_sec", 0.0)
                add(
                    WatchProgress(
                        channel = channel,
                        filename = filename,
                        positionSec = position,
                        durationSec = if (duration.isFinite() && duration >= 0.0) duration else 0.0,
                        done = o.optBoolean("done", false),
                        updatedTs = o.optLong("updated_ts", 0L),
                    ),
                )
            }
        }
    }

    /**
     * `updated_ts` from the response to `POST /api/app/progress`; 0 if it is missing.
     * Throws [JSONException] on a broken response (the client logs it and uses 0).
     */
    fun progressSaved(body: String): Long = JSONObject(body).optLong("updated_ts", 0L).coerceAtLeast(0L)

    /** Response from `/api/vod/slot*`. */
    fun slot(httpCode: Int, body: String, retryAfterHeader: String?): SlotResult {
        val busyDefault = "All viewer slots are taken."
        val o = try {
            JSONObject(body)
        } catch (e: JSONException) {
            null
        }
        val retry = (retryAfterHeader?.toIntOrNull() ?: o?.optInt("retry_after", 90) ?: 90).coerceIn(5, 600)
        return when {
            // The server only responds with 429 when no slot is free.
            httpCode == 429 -> SlotResult.Busy(retry, o?.optString("message")?.ifBlank { null } ?: busyDefault)
            o == null -> SlotResult.Failed("invalid response (HTTP $httpCode)")
            httpCode == 200 && o.optBoolean("ok") ->
                SlotResult.Granted(heartbeatSec = o.optInt("heartbeat_sec", 15).coerceIn(5, 60))
            else -> SlotResult.Failed(o.optString("message").ifBlank { "HTTP $httpCode" })
        }
    }
}
