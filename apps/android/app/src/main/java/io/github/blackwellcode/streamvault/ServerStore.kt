package io.github.blackwellcode.streamvault

import android.content.Context
import android.content.SharedPreferences
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Remembers which server the app belongs to. */
class ServerStore(private val prefs: SharedPreferences) {
    constructor(context: Context) : this(context.getSharedPreferences("streamvault_server", Context.MODE_PRIVATE))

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
