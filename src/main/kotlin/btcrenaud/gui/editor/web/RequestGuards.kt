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
     * True when [origin] is exactly the configured public URL's origin, or `http://<Host>` (port 80 when `Host` names
     * none), that host being allowed. The scheme is never taken from the request: an attacker-chosen `https://` must not
     * turn a port-less `Host` into port 443. Absent, `null` or malformed origins are refused.
     */
    fun isOriginAllowed(origin: String?, hostHeader: String?): Boolean {
        val parsed = parseOrigin(origin) ?: return false
        if (parsed == publicOrigin) return true
        val host = parseAuthority(hostHeader) ?: return false
        if (host.name !in allowedHostNames) return false
        return parsed == Origin(HTTP, host.name, host.port ?: defaultPort(HTTP))
    }

    /** Host name and port; [port] is null when the text names none. */
    internal data class Authority(val name: String, val port: Int?)

    /** An `Origin` with its port always explicit. */
    internal data class Origin(val scheme: String, val name: String, val port: Int)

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
            // Another site cannot embed an authenticated image or answer (no-cors <img>, <script>) into its own page.
            "Cross-Origin-Resource-Policy" to "same-origin",
        )

        private val NAME = Regex("""^([a-z0-9-]+\.)*[a-z0-9-]+$""")
        private val IPV6 = Regex("""^\[[0-9a-f:.]+]$""")
        private val ORIGIN = Regex("""^(https?)://([^/?#@\s]+)$""")
        private const val MAX_PORT = 65535
        private const val HTTP = "http"

        private fun defaultPort(scheme: String): Int = if (scheme == "https") 443 else 80

        /**
         * True for a request path the router reads exactly as written: `/`, or `/`-separated segments that are not
         * empty, `.` or `..`, with no `%` and no trailing slash. Ktor's router skips empty segments and decodes `%xx`,
         * so `//ws` or `/%77s` would reach the `/ws` handler while a check on the raw path saw something else.
         */
        internal fun isCanonicalPath(path: String): Boolean {
            if (path == "/") return true
            if (!path.startsWith('/') || path.endsWith('/') || '%' in path) return false
            return path.substring(1).split('/').none { it.isEmpty() || it == "." || it == ".." }
        }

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
 * Failed long-token attempts in a sliding window: once an address group (an IPv4 address, or an IPv6 /64, see
 * [PackHostServer.addressGroup]) has [perGroup] failures, or everyone together [total], further token attempts are
 * refused until the window slides. Only failures count, so a legitimate login never spends the budget; one-time codes
 * are not limited at all (256 bits, 16 pending at most: guessing is hopeless, and a limit would only let anyone lock
 * the admin out). The memory held never exceeds [total] entries whatever the number of addresses.
 */
internal class SessionRateLimiter(
    private val clock: () -> Long = System::currentTimeMillis,
    private val perGroup: Int = 10,
    private val total: Int = 30,
    private val windowMillis: Long = 60_000L,
) {
    private val failures = ArrayDeque<Pair<String, Long>>()

    enum class Outcome { ACCEPTED, REFUSED, LIMITED }

    /** Runs [check] unless [group] is limited, and records a failure when it returns false. */
    @Synchronized
    fun attempt(group: String, check: () -> Boolean): Outcome {
        val now = clock()
        while (failures.isNotEmpty() && failures.first().second <= now - windowMillis) failures.removeFirst()
        if (failures.size >= total || failures.count { it.first == group } >= perGroup) return Outcome.LIMITED
        if (check()) return Outcome.ACCEPTED
        failures.addLast(group to now)
        return Outcome.REFUSED
    }

    companion object {
        /** The group of a remote address as Ktor reports it; an address that does not parse is its own group. */
        fun groupOf(remoteAddress: String): String =
            runCatching { PackHostServer.addressGroup(PackHostServer.literalAddress(remoteAddress)) }.getOrDefault(remoteAddress)
    }
}
