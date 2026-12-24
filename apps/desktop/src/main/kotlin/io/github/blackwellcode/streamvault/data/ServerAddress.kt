package io.github.blackwellcode.streamvault.data

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Outcome of reading the address typed on the sign-in screen. */
sealed interface ServerAddress {
    data class Valid(val url: HttpUrl) : ServerAddress
    data object Invalid : ServerAddress

    /** Plain http to a public host would send the password in clear text. */
    data object NeedsHttps : ServerAddress

    companion object {
        /**
         * Accepts `vault.example.com`, `https://vault.example.com:8443` or `192.168.1.20:8000`.
         * Without a scheme, hosts in the home network get http and everything else https.
         * Plain http is refused outside the home network.
         */
        fun parse(input: String): ServerAddress {
            val text = input.trim()
            if (text.isEmpty() || text.any { it.isWhitespace() }) return Invalid
            val hasScheme = "://" in text
            val parsed = (if (hasScheme) text else "https://$text").toHttpUrlOrNull() ?: return Invalid
            if (parsed.username.isNotEmpty() || parsed.password.isNotEmpty()) return Invalid
            val local = isLocalHost(parsed.host)
            val url = if (!hasScheme && local) {
                "http://$text".toHttpUrlOrNull() ?: return Invalid
            } else {
                parsed
            }
            if (!url.isHttps && !local) return NeedsHttps
            return Valid(url.newBuilder().encodedPath("/").query(null).fragment(null).build())
        }

        /** Loopback, private IPv4/IPv6 ranges, Tailscale's 100.64.0.0/10 and names that only resolve at home. */
        fun isLocalHost(host: String): Boolean {
            if (':' in host) {
                val h = host.lowercase()
                return h == "::1" || Regex("^f[cd][0-9a-f]{2}:").containsMatchIn(h) || Regex("^fe[89ab][0-9a-f]:").containsMatchIn(h)
            }
            val octets = host.split('.').map { it.toIntOrNull() }
            if (octets.size == 4 && octets.all { it != null && it in 0..255 }) {
                val (a, b) = octets.map { it!! }
                return a == 127 || a == 10 || (a == 172 && b in 16..31) || (a == 192 && b == 168) ||
                    (a == 169 && b == 254) || (a == 100 && b in 64..127)
            }
            return '.' !in host || LOCAL_SUFFIXES.any { host.endsWith(it, ignoreCase = true) }
        }

        private val LOCAL_SUFFIXES = listOf(".local", ".lan", ".home.arpa", ".internal", ".localhost")
    }
}

/** What the address field shows: the scheme only when it is not the one [ServerAddress.parse] would pick. */
fun HttpUrl.displayAddress(): String {
    val full = toString().trimEnd('/')
    val short = full.substringAfter("://")
    return if ((ServerAddress.parse(short) as? ServerAddress.Valid)?.url == this) short else full
}
