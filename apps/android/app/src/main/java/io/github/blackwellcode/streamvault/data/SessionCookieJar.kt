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

    /** Port of the server; null accepts any port of [host]. */
    private var port: Int? = null

    /** Counts up whenever the session ends or the server changes; every request belongs to exactly one generation. */
    private var generation = 0L

    /** Generation in which the call running on this thread was sent (OkHttp uses the same thread for its response). */
    private val sentIn = ThreadLocal<Long>()

    constructor(server: HttpUrl, storage: CookieStorage) : this(server.host, storage, requireHttps = server.isHttps) {
        port = server.port
    }

    /** Switches to [server]. The session of a different server is dropped, including cookies still on their way. */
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
            // A late response of an ended session must not touch the current one.
            if ((sentIn.get() ?: generation) != generation || !accepts(url)) return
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

    /** Current session generation; belongs to [clearIfStill]. */
    fun stamp(): Long = synchronized(lock) { generation }

    /** Drops the session only if it is still the one [stamp] was taken in. */
    fun clearIfStill(stamp: Long) = synchronized(lock) {
        if (stamp == generation) clear()
    }

    fun clear() = synchronized(lock) {
        generation++
        current().clear()
        storage.save(null)
    }

    companion object {
        const val SESSION_COOKIE = "session"
    }
}
