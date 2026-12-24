package io.github.blackwellcode.streamvault

import android.content.Context
import android.content.SharedPreferences
import okhttp3.HttpUrl

/**
 * Remembers which account was signed in last, to notice a change of account after an expired session.
 * An account is a user name on one particular server: the same name elsewhere is somebody else.
 */
class LastAccount(private val prefs: SharedPreferences) {

    constructor(context: Context) : this(
        context.applicationContext.getSharedPreferences("last_account", Context.MODE_PRIVATE),
    )

    /** false while only the server or nothing at all is known. */
    val known: Boolean get() = prefs.getString(NAME, null) != null

    /** Takes over the account; true = a different one was definitely signed in before. */
    fun switchTo(server: HttpUrl, username: String): Boolean {
        val name = normalized(username)
        val serverBefore = prefs.getString(SERVER, null)
        val nameBefore = prefs.getString(NAME, null)
        prefs.edit().putString(SERVER, server.toString()).putString(NAME, name).apply()
        return serverBefore != null && (serverBefore != server.toString() || (nameBefore != null && nameBefore != name))
    }

    /**
     * Fills in the account of a session from before the app remembered accounts.
     * Without [username] only the server is known. A known account is never replaced.
     */
    fun rememberIfUnknown(server: HttpUrl, username: String? = null) {
        if (known) return
        val editor = prefs.edit().putString(SERVER, server.toString())
        username?.let(::normalized)?.takeIf { it.isNotEmpty() }?.let { editor.putString(NAME, it) }
        editor.apply()
    }

    private fun normalized(username: String) = username.trim().lowercase()

    private companion object {
        const val SERVER = "server"
        const val NAME = "name"
    }
}
