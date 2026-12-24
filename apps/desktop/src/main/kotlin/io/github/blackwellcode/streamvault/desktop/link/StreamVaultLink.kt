package io.github.blackwellcode.streamvault.desktop.link

/**
 * Custom URL protocol `streamvault://live/<login>`: the browser extension uses it to open a
 * Twitch channel in the app's live player. Windows passes the whole address as a launch argument.
 */
object StreamVaultLink {
    const val SCHEME = "streamvault"

    /** Twitch logins: letters, digits, underscore, at most 25 characters. */
    private val loginRe = Regex("^[a-z0-9_]{1,25}$")

    // Browsers like to append a slash; the case of the scheme does not matter.
    private val liveRe = Regex("^streamvault://live/([A-Za-z0-9_]{1,25})/?$", RegexOption.IGNORE_CASE)

    /** Login from `streamvault://live/<login>` (lowercase); null for any other input. */
    fun parseLive(raw: String): String? {
        val match = liveRe.matchEntire(raw.trim()) ?: return null
        return match.groupValues[1].lowercase()
    }

    /** First launch argument that is a valid live link. */
    fun liveLoginFromArgs(args: Array<String>): String? = args.firstNotNullOfOrNull(::parseLive)

    fun isValidLogin(login: String): Boolean = loginRe.matches(login)

    fun liveUrl(login: String): String {
        require(isValidLogin(login)) { "Invalid Twitch login" }
        return "$SCHEME://live/$login"
    }
}
