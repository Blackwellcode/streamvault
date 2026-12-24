package io.github.blackwellcode.streamvault.data

import org.json.JSONException
import org.json.JSONObject

/** A live stream from `/api/app/twitch/streams`. */
data class TwitchStream(
    val login: String,
    val displayName: String,
    val title: String,
    val gameName: String,
    val viewers: Int?,
    val thumbnailUrl: String?,
)

/** A channel from search or watchlist; may be offline and is then only displayed. */
data class TwitchChannel(
    val login: String,
    val displayName: String,
    val live: Boolean,
    val title: String,
    val gameName: String,
    val viewers: Int?,
    val avatarUrl: String? = null,
    val thumbnailUrl: String? = null,
    /** False: Twitch was unreachable, so “not live” is not confirmed. */
    val statusKnown: Boolean = true,
)

data class TwitchCategory(
    val id: String,
    val name: String,
    val boxArtUrl: String?,
)

/** One page of the response; [cursor] is null when there are no more results. */
data class TwitchPage<T>(val items: List<T>, val cursor: String?)

data class TwitchSearch(val channels: List<TwitchChannel>, val categories: List<TwitchCategory>)

/** Reasons a call can fail; the corresponding text is built in the UI. */
enum class TwitchError {
    LoggedOut,
    TermsRequired,

    /** Only admins can use the browser. */
    Forbidden,

    /** The server does not support this endpoint (yet). */
    NotFound,
    RateLimited,
    TooManyPins,

    /** No Twitch credentials are configured on the server. */
    NotConfigured,
    Unavailable,
    Network,
}

/** Alert toggles for the signed-in account [user]. */
data class AccountAlerts(val user: String, val values: Map<String, Boolean>)

sealed interface TwitchResult<out T> {
    data class Ok<T>(val value: T) : TwitchResult<T>
    data class Failed(val error: TwitchError) : TwitchResult<Nothing>
}

/** The server's Twitch calls; the real client is [StreamVaultClient]. */
interface TwitchApi {
    suspend fun twitchStreams(gameId: String? = null, language: String? = null, after: String? = null): TwitchResult<TwitchPage<TwitchStream>>

    /** The most popular categories when [query] is empty. */
    suspend fun twitchCategories(query: String? = null, after: String? = null): TwitchResult<TwitchPage<TwitchCategory>>
    suspend fun twitchSearch(query: String): TwitchResult<TwitchSearch>
    suspend fun twitchPins(): TwitchResult<List<TwitchChannel>>
    suspend fun setTwitchPin(login: String, pinned: Boolean): TwitchResult<Unit>
}

/** Parses responses from the Twitch endpoint; invalid individual entries are skipped. */
object TwitchParsing {
    private val loginRe = Regex("^[a-z0-9_]{1,25}$")
    private val idRe = Regex("^[0-9]{1,20}$")

    fun isLogin(value: String): Boolean = loginRe.matches(value)

    /** Error code `error` from the body; null if none can be read. */
    fun errorCode(body: String): String? = try {
        JSONObject(body).optText("error")
    } catch (_: JSONException) {
        null // Not JSON (e.g. a proxy error page): the HTTP status alone decides.
    }

    fun streams(body: String): TwitchPage<TwitchStream> {
        val json = JSONObject(body)
        return TwitchPage(
            json.items("items") { o ->
                val login = o.login() ?: return@items null
                TwitchStream(
                    login = login,
                    displayName = o.optText("display_name") ?: login,
                    title = o.optText("title").orEmpty(),
                    gameName = o.optText("game_name").orEmpty(),
                    viewers = o.viewers(),
                    thumbnailUrl = o.https("thumbnail_url"),
                )
            }.distinctBy { it.login },
            json.optText("cursor"),
        )
    }

    fun categories(body: String): TwitchPage<TwitchCategory> {
        val json = JSONObject(body)
        return TwitchPage(json.categories("items"), json.optText("cursor"))
    }

    fun search(base: okhttp3.HttpUrl, body: String): TwitchSearch {
        val json = JSONObject(body)
        return TwitchSearch(json.channels(base, "channels"), json.categories("categories"))
    }

    fun pins(base: okhttp3.HttpUrl, body: String): List<TwitchChannel> {
        val json = JSONObject(body)
        val known = json.optBoolean("status_ok", true)
        return json.channels(base, "items").map { it.copy(statusKnown = known) }
    }

    /** Explicitly set alert toggles; invalid entries are skipped. */
    fun alerts(body: String): AccountAlerts {
        val root = JSONObject(body)
        val json = root.getJSONObject("alerts")
        val values = buildMap { json.keys().forEach { login -> (json.opt(login) as? Boolean)?.let { if (isLogin(login)) put(login, it) } } }
        return AccountAlerts(root.getString("user"), values)
    }

    private fun JSONObject.categories(key: String): List<TwitchCategory> = items(key) { o ->
        val id = o.optText("id")?.takeIf(idRe::matches) ?: return@items null
        val name = o.optText("name") ?: return@items null
        TwitchCategory(id, name, o.https("box_art_url"))
    }.distinctBy { it.id }

    private fun JSONObject.channels(base: okhttp3.HttpUrl, key: String): List<TwitchChannel> = items(key) { o ->
        val login = o.login() ?: return@items null
        TwitchChannel(
            login = login,
            displayName = o.optText("display_name") ?: login,
            live = o.optBoolean("is_live", false),
            title = o.optText("title").orEmpty(),
            gameName = o.optText("game_name").orEmpty(),
            viewers = o.viewers(),
            // Avatars go through the server's image proxy and can be relative.
            avatarUrl = o.optText("avatar_url")?.let { base.resolve(it)?.toString() },
            thumbnailUrl = o.https("thumbnail_url"),
        )
    }.distinctBy { it.login }

    private fun <T : Any> JSONObject.items(key: String, map: (JSONObject) -> T?): List<T> {
        val arr = optJSONArray(key) ?: return emptyList()
        return buildList { for (i in 0 until arr.length()) arr.optJSONObject(i)?.let(map)?.let(::add) }
    }

    private fun JSONObject.login(): String? = optText("login")?.lowercase()?.takeIf(::isLogin)

    private fun JSONObject.viewers(): Int? =
        if (isNull("viewer_count")) null else optInt("viewer_count", -1).takeIf { it >= 0 }

    private fun JSONObject.https(key: String): String? = optText(key)?.takeIf { it.startsWith("https://") }
}

/** Stream or channel for the player; [own] is the configured channel with the same name, if any. */
fun twitchPlayerChannel(login: String, displayName: String, title: String, game: String, viewers: Int?, own: Channel?): Channel =
    own ?: Channel(
        name = login,
        displayName = displayName,
        avatarUrl = null,
        live = true,
        vodCount = 0,
        latestTs = 0L,
        twitchLogin = login,
        twitchLive = true,
        viewers = viewers,
        twitchTitle = title.ifBlank { null },
        twitchGame = game.ifBlank { null },
        foreign = true,
    )
