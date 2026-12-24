package io.github.blackwellcode.streamvault

import io.github.blackwellcode.streamvault.platform.Prefs
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Remembers which server the app belongs to. */
class ServerStore(private val prefs: Prefs = Prefs.named("server")) {
    fun load(): HttpUrl? = prefs.getString(KEY_SERVER, null)?.toHttpUrlOrNull()

    fun save(url: HttpUrl) {
        prefs.edit().putString(KEY_SERVER, url.toString()).apply()
    }

    companion object {
        private const val KEY_SERVER = "server"

        /** Stands in until the first sign-in; `.invalid` never resolves, so nothing leaves the device. */
        val UNSET: HttpUrl = "https://streamvault.invalid/".toHttpUrl()
    }
}
