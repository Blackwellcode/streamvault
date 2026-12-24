package io.github.blackwellcode.streamvault.data

import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl

/** Storage for the serialised cookies, one per line. */
interface CookieStorage {
    fun load(): String?
    fun save(value: String?)
}

class InMemoryCookieStorage : CookieStorage {
    @Volatile private var value: String? = null
    override fun load(): String? = value
    override fun save(value: String?) { this.value = value }
}

/**
 * Cookie jar that accepts and returns cookies of the StreamVault server only and keeps them in [storage].
 * Other hosts (for example the Twitch CDN for emotes) and other services on the same machine never see
 * the session cookie.
 */
class SessionCookieJar(
    private var host: String,
    private val storage: CookieStorage,
    private val clock: () -> Long = System::currentTimeMillis,
    /** False only for a server in the home network that is reached over plain http. */
    private var requireHttps: Boolean = true,
) : CookieJar {
    private val lock = Any()

    /** Counts sign-outs and server switches: answers to older requests must not store anything afterwards. */
    private var generation = 0

    /** Generation at send time. OkHttp calls [loadForRequest] and [saveFromResponse] of a request on the same thread. */
    private val sentIn = ThreadLocal<Int>()

    /** Port of the server; null accepts any port of [host]. */
    private var port: Int? = null

    constructor(server: HttpUrl, storage: CookieStorage) : this(server.host, storage, requireHttps = server.isHttps) {
        port = server.port
    }

    /** Switches to [server]. The session of a different server is dropped. */
    fun useServer(server: HttpUrl) = synchronized(lock) {
        val same = host == server.host && port == server.port && requireHttps == server.isHttps
        if (!same) {
            clear()
            host = server.host
            port = server.port
            requireHttps = server.isHttps
        }
    }

    private fun accepts(url: HttpUrl): Boolean = url.host == host && (port == null || url.port == port) && (url.isHttps || !requireHttps)

    private var cookies: MutableList<Cookie>? = null

    private fun current(): MutableList<Cookie> {
        cookies?.let { return it }
        val base = HttpUrl.Builder().scheme("https").host(host).build()
        val loaded = storage.load()
            ?.lineSequence()
            ?.filter { it.isNotBlank() }
            ?.mapNotNull { Cookie.parse(base, it) }
            ?.toMutableList()
            ?: mutableListOf()
        cookies = loaded
        return loaded
    }

    private fun persist(list: List<Cookie>) {
        val now = clock()
        val keep = list.filter { it.persistent && it.expiresAt > now }
        storage.save(if (keep.isEmpty()) null else keep.joinToString("\n") { it.toString() })
    }

    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        synchronized(lock) {
            if (!accepts(url)) return
            // The server renews the cookie with every answer; a late one would sign the user in again after signing out.
            if ((sentIn.get() ?: generation) != generation) return
            val list = current()
            for (c in cookies) {
                list.removeAll { it.name == c.name && it.domain == c.domain && it.path == c.path }
                if (c.expiresAt > clock()) list.add(c)
            }
            persist(list)
        }
    }

    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        synchronized(lock) {
            sentIn.set(generation)
            if (!accepts(url)) return emptyList()
            val now = clock()
            val list = current()
            if (list.removeAll { it.expiresAt <= now }) persist(list)
            return list.filter { it.matches(url) }
        }
    }

    fun hasSession(): Boolean = synchronized(lock) {
        val now = clock()
        current().any { it.name == SESSION_COOKIE && it.expiresAt > now }
    }

    /** Identifies the current sign-in for [clearIfStill]. */
    fun stamp(): Int = synchronized(lock) { generation }

    /** Clears only if nobody signed out or in again since [stamp]; otherwise the rejection belongs to the old session. */
    fun clearIfStill(stamp: Int) = synchronized(lock) { if (stamp == generation) clear() }

    fun clear() = synchronized(lock) {
        generation++
        current().clear()
        storage.save(null)
    }

    companion object {
        const val SESSION_COOKIE = "session"
    }
}
