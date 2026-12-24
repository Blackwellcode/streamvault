package io.github.blackwellcode.streamvault.data

import okhttp3.HttpUrl
import org.json.JSONArray
import org.json.JSONObject

/**
 * Image lookup for chat badges: images from the server lists (channel and global)
 * as well as the built-in Twitch badges. Pure logic, no network.
 */
data class ChatBadges(val images: Map<String, String> = emptyMap()) {

    /** Server images take precedence over built-in Twitch images. */
    private val all: Map<String, String> = FixedBadges + images

    /**
     * Image for [badge]: exact `set_id/id`; otherwise the highest existing numeric id ≤ requested id
     * in the same set; otherwise `set_id/1`, then `set_id/0`; otherwise null.
     */
    fun imageFor(badge: ChatBadge): String? {
        all["${badge.setId}/${badge.id}"]?.let { return it }
        val wanted = badge.id.toLongOrNull()
        if (wanted != null) {
            val lower = all.keys.asSequence()
                .mapNotNull { key ->
                    val slash = key.indexOf('/')
                    if (slash <= 0 || key.substring(0, slash) != badge.setId) return@mapNotNull null
                    key.substring(slash + 1).toLongOrNull()?.takeIf { it <= wanted }?.let { it to key }
                }
                .maxByOrNull { it.first }
            if (lower != null) return all[lower.second]
        }
        all["${badge.setId}/1"]?.let { return it }
        return all["${badge.setId}/0"]
    }

    /** Merges two lists; images from [other] overwrite identical keys. */
    operator fun plus(other: ChatBadges): ChatBadges = ChatBadges(images + other.images)

    companion object {
        /** At most this many badges per message. */
        const val MAX_BADGES = 24

        private val badgePart = Regex("^[A-Za-z0-9_-]{1,64}$")
        private val assetPath = Regex("^/chat/badge-assets/[A-Za-z0-9_-]{1,64}/[A-Za-z0-9_-]{1,64}/[124]x\\.(png|webp|gif|jpg)$")
        private const val TWITCH_PREFIX = "https://static-cdn.jtvnw.net/badges/"

        /** Badge list from `{available, badges:[{set_id,id,title,image_url_*}]}`; invalid entries are dropped. */
        fun parse(base: HttpUrl, body: String): ChatBadges {
            val json = JSONObject(body)
            if (!json.optBoolean("available", true)) return Empty
            val arr = json.optJSONArray("badges") ?: return Empty
            val map = LinkedHashMap<String, String>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val setId = o.optText("set_id").orEmpty()
                val id = o.optText("id").orEmpty()
                if (!badgePart.matches(setId) || !badgePart.matches(id)) continue
                val url = listOf("image_url_2x", "image_url_1x", "image_url_4x")
                    .firstNotNullOfOrNull { key -> validUrl(base, o.optString(key)) }
                    ?: continue
                map["$setId/$id"] = url
            }
            return ChatBadges(map)
        }

        /** Badges of a chat message; at most [MAX_BADGES], invalid parts are discarded. */
        fun parseList(arr: JSONArray?): List<ChatBadge> {
            if (arr == null) return emptyList()
            val out = ArrayList<ChatBadge>(minOf(arr.length(), MAX_BADGES))
            for (i in 0 until arr.length()) {
                if (out.size >= MAX_BADGES) break
                val o = arr.optJSONObject(i) ?: continue
                val setId = o.optText("set_id").orEmpty()
                val id = o.optText("id").orEmpty()
                if (!badgePart.matches(setId) || !badgePart.matches(id)) continue
                val info = o.optText("info")
                out += ChatBadge(setId, id, info)
            }
            return out
        }

        /** Only server-relative badge images or Twitch CDN images are allowed. */
        private fun validUrl(base: HttpUrl, raw: String): String? = when {
            assetPath.matches(raw) -> base.resolve(raw)?.toString()
            raw.startsWith(TWITCH_PREFIX) && !raw.contains("..") -> raw
            else -> null
        }

        /** Fixed Twitch badges (base .../badges/v1/<uuid>/2). */
        private val FixedBadges: Map<String, String> = buildMap {
            fun add(setId: String, id: String, uuid: String) {
                put("$setId/$id", "https://static-cdn.jtvnw.net/badges/v1/$uuid/2")
            }
            add("moderator", "1", "3267646d-33f0-4b17-b3df-f923a41db1d0")
            add("broadcaster", "1", "5527c58c-fb7d-422d-b71b-f309dcb85cc1")
            add("vip", "1", "b817aba4-fad8-49e2-b88a-7cc744dfa6ec")
            add("founder", "0", "511b78a9-ab37-472f-9569-457753bbe7d3")
            add("premium", "1", "bbbe0db0-a598-423e-86d0-f9fb98ca1933")
            add("turbo", "1", "bd444ec6-8f34-4bf9-91f4-af1e3428d80f")
            add("partner", "1", "d12a2e27-16f6-41d0-ab77-b780518f00a3")
            add("staff", "1", "d97c37bd-a6f5-4c38-8f57-4e4bef88af34")
            add("admin", "1", "9ef7e029-4cdf-4d4d-a0d5-e2b3fb2583fe")
            add("subscriber", "0", "5d9f2208-5dd8-11e7-8513-2ff4adfae661")
            add("subscriber", "1", "5d9f2208-5dd8-11e7-8513-2ff4adfae661")
            add("subscriber", "2", "25a03e36-2bb2-4625-bd37-d6d9d406238d")
            add("subscriber", "3", "e8984705-d091-4e54-8241-e53b30a84b0e")
            add("subscriber", "4", "2d2485f6-d19b-4daa-8393-9493b019156b")
            add("subscriber", "5", "b4e6b13a-a76f-4c56-87e1-9375a7aaa610")
            add("subscriber", "6", "ed51a614-2c44-4a60-80b6-62908436b43a")
            add("bits", "1", "73b5c3fb-24f9-4a82-a852-2f475b59411c")
            add("bits", "100", "09d93036-e7ce-431c-9a9e-7044297133f2")
            add("bits", "1000", "0d85a29e-79ad-4c63-a285-3acd2c66f2ba")
            add("bits", "5000", "57cd97fc-3e9e-4c6d-9d41-60147137234e")
            add("bits", "10000", "68af213b-a771-4124-b6e3-9bb6d98aa732")
            add("sub-gifter", "1", "a5ef6c17-2e5b-4d8f-9b80-2779fd722414")
            add("sub-gifter", "5", "ee113e59-c839-4472-969a-1e16d20f3962")
            add("sub-gifter", "10", "d333288c-65d7-4c7b-b691-cdd7b3484bf8")
            add("sub-gifter", "25", "052a5d41-f1cc-455c-bc7b-fe841ffaf17f")
            add("sub-gifter", "50", "c4a29737-e8a5-4420-917a-314a447f083e")
            add("sub-gifter", "100", "8343ada7-3451-434e-91c4-e82bdcf54460")
        }

        val Empty = ChatBadges()
    }
}
