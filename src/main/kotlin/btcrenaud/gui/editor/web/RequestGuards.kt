package btcrenaud.gui.editor.web

import btcrenaud.gui.editor.pack.PackHostServer
import java.net.URI

/**
 * Checks every request of the editor host runs before any route (plan § 2):
 * - `Host` must name this host ([allowedHostNames]), or a DNS-rebound name could read the API as same-origin;
 * - `Origin` of a state-changing request or a WebSocket opening must be the page's own origin: a cookie is not
 *   isolated by port, and SameSite ignores the port, so a page served from another port of the same host would
 *   otherwise send the session cookie along.
 *
 * Pure functions of the request headers: no state, safe on any thread.
 */
internal class RequestGuards(
    private val allowedHostNames: Set<String>,
    publicBase: URI,
) {
    private val publicOrigin: Origin? = parseOrigin("${publicBase.scheme}://${publicBase.rawAuthority}")

    fun isHostAllowed(hostHeader: String?): Boolean = parseAuthority(hostHeader)?.name in allowedHostNames

    /**
     * True when [origin] is the origin the browser reached this host by: the host and port of the `Host` header (a
     * `Host` without port means the origin scheme's default port), that host being allowed; or exactly the configured
     * public URL's origin. Absent, `null` or malformed origins are refused.
     */
    fun isOriginAllowed(origin: String?, hostHeader: String?): Boolean {
        val parsed = parseOrigin(origin) ?: return false
        if (parsed == publicOrigin) return true
        val host = parseAuthority(hostHeader) ?: return false
        if (host.name !in allowedHostNames) return false
        return parsed.name == host.name && parsed.port == (host.port ?: parsed.defaultPort)
    }

    /** Host name and port; [port] is null when the text names none. */
    internal data class Authority(val name: String, val port: Int?)

    /** An `Origin` with its port always explicit. */
    internal data class Origin(val scheme: String, val name: String, val port: Int) {
        val defaultPort: Int get() = defaultPort(scheme)
    }

    companion object {
        /** `default-src 'self'` with the exceptions the front needs (plan § 2, "Front servi"). */
        const val CONTENT_SECURITY_POLICY =
            "default-src 'self'; img-src 'self' blob: data:; style-src 'self' 'unsafe-inline'; connect-src 'self'; " +
                "frame-ancestors 'none'; object-src 'none'; base-uri 'none'"

        /** Sent on every answer, rejections included. */
        val SECURITY_HEADERS: Map<String, String> = linkedMapOf(
            "Content-Security-Policy" to CONTENT_SECURITY_POLICY,
            "X-Content-Type-Options" to "nosniff",
            "Referrer-Policy" to "no-referrer",
            "X-Frame-Options" to "DENY",
        )

        private val NAME = Regex("""^([a-z0-9-]+\.)*[a-z0-9-]+$""")
        private val IPV6 = Regex("""^\[[0-9a-f:.]+]$""")
        private val ORIGIN = Regex("""^(https?)://([^/?#@\s]+)$""")
        private const val MAX_PORT = 65535

        private fun defaultPort(scheme: String): Int = if (scheme == "https") 443 else 80

        /** `name`, `name:port`, `[v6]` or `[v6]:port`, lowercased; null for anything else. */
        internal fun parseAuthority(text: String?): Authority? {
            val value = text?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
            val portSeparator = if (value.startsWith("[")) value.indexOf("]:").let { if (it < 0) -1 else it + 1 } else value.lastIndexOf(':')
            val name = if (portSeparator < 0) value else value.substring(0, portSeparator)
            val port = if (portSeparator < 0) null else value.substring(portSeparator + 1).toIntOrNull()?.takeIf { it in 1..MAX_PORT } ?: return null
            if (!NAME.matches(name) && !IPV6.matches(name)) return null
            return Authority(name, port)
        }

        /** An `Origin` value with its default port made explicit; null when absent, `null` or not plain http(s). */
        internal fun parseOrigin(text: String?): Origin? {
            val match = ORIGIN.matchEntire(text?.trim()?.lowercase() ?: return null) ?: return null
            val authority = parseAuthority(match.groupValues[2]) ?: return null
            val scheme = match.groupValues[1]
            return Origin(scheme, authority.name, authority.port ?: defaultPort(scheme))
        }
    }
}

/**
 * Attempts to open a session (code or token) in a sliding window: at most [perGroup] per address group (an IPv4
 * address, or an IPv6 /64, see [PackHostServer.addressGroup]) and [total] for everyone. Only accepted attempts are
 * recorded, so the memory held never exceeds [total] entries whatever the number of addresses.
 */
internal class SessionRateLimiter(
    private val clock: () -> Long = System::currentTimeMillis,
    private val perGroup: Int = 10,
    private val total: Int = 30,
    private val windowMillis: Long = 60_000L,
) {
    private val attempts = ArrayDeque<Pair<String, Long>>()

    @Synchronized
    fun tryAcquire(group: String): Boolean {
        val now = clock()
        while (attempts.isNotEmpty() && attempts.first().second <= now - windowMillis) attempts.removeFirst()
        if (attempts.size >= total) return false
        if (attempts.count { it.first == group } >= perGroup) return false
        attempts.addLast(group to now)
        return true
    }

    companion object {
        /** The group of a remote address as Ktor reports it; an address that does not parse is its own group. */
        fun groupOf(remoteAddress: String): String =
            runCatching { PackHostServer.addressGroup(PackHostServer.literalAddress(remoteAddress)) }.getOrDefault(remoteAddress)
    }
}
