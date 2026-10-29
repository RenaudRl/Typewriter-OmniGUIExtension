package btcrenaud.gui.editor.web

import btcrenaud.gui.GuiConstants
import btcrenaud.gui.editor.pack.PackHostServer
import org.bukkit.configuration.file.YamlConfiguration
import java.net.Inet6Address
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFileAttributeView
import java.nio.file.attribute.PosixFilePermissions
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/**
 * The long editor token (`editor.auth-token`). Its text never leaves this class except to be written to
 * `gui_editor.yml`: [toString] is masked so that no log line, exception message or data-class print can carry it.
 */
internal class AuthToken(
    /** Read only to persist a generated token. */
    val secret: String,
) {
    /** Constant-time comparison: both sides are hashed first, so the time does not depend on a matching prefix. */
    fun matches(candidate: String): Boolean = MessageDigest.isEqual(sha256(secret), sha256(candidate))

    override fun toString(): String = "AuthToken(***)"

    companion object {
        private const val TOKEN_BYTES = 32

        fun generate(random: SecureRandom): AuthToken = AuthToken(randomText(random, TOKEN_BYTES))
    }
}

/**
 * What the editor host needs, read from `gui_editor.yml` (see [EditorNames] for the keys).
 *
 * The file is a deliberate exception to "everything is an entry" (plan § 1.4): an entry is editable from the
 * panel or the editor itself, which would let a session move the bind address, widen the allowed hosts or read
 * the token.
 */
internal data class EditorSettings(
    /** Literal IP address the host binds to; never a name, so nothing is resolved at startup. */
    val bind: String,
    val port: Int,
    val token: AuthToken,
    /** The editor's own origin, base of the one-time link: `scheme://host[:port]`, never a path. */
    val publicBase: URI,
    /** Host names (no port) accepted in `Host` and `Origin`, lowercase; IPv6 literals in brackets. */
    val allowedHostNames: Set<String>,
) {
    /** The session cookie is marked `Secure` when the browser reaches the editor over https. */
    val secureCookie: Boolean get() = publicBase.scheme == "https"

    /** The one name the host sets and reads: `__Host-` prefixed exactly when the cookie is `Secure`. */
    val sessionCookieName: String
        get() = if (secureCookie) EditorNames.HOST_COOKIE_PREFIX + EditorNames.SESSION_COOKIE else EditorNames.SESSION_COOKIE

    companion object {
        const val DEFAULT_BIND = "127.0.0.1"
        const val DEFAULT_PORT = GuiConstants.DEFAULT_HTTP_PORT

        /** An admin-chosen token shorter than this is refused: the rate limit alone would not make it safe. */
        const val MIN_TOKEN_LENGTH = 32
        private const val REFUSED_TOKEN = "disabled"
        private val LOOPBACK_NAMES = setOf("localhost", "127.0.0.1", "[::1]")
        private val HOST_NAME = Regex("""^([a-z0-9-]+\.)*[a-z0-9-]+$|^\[[0-9a-f:.]+]$""")
        private const val OWNER_ONLY = "rw-------"

        /**
         * Reads [file], writing the defaults first when it does not exist, and generating the token when the editor is
         * enabled with an empty one. Returns null when the editor must stay off: disabled, a token that cannot be
         * trusted (`disabled`, too short), or a `public-url` that is not a plain http(s) origin (a path included: the
         * editor needs an origin of its own). Any other bad value is replaced by its default with a [warn]; the token
         * itself is never part of a message.
         */
        fun load(file: Path, warn: (String) -> Unit, random: SecureRandom = SecureRandom()): EditorSettings? {
            val yaml = YamlConfiguration()
            if (Files.exists(file)) yaml.load(file.toFile()) else writeDefaults(yaml, file)
            if (!yaml.getBoolean(EditorNames.KEY_ENABLED, false)) return null

            val token = token(yaml, file, warn, random) ?: return null
            val bind = bind(yaml.getString(EditorNames.KEY_BIND, DEFAULT_BIND).orEmpty(), warn)
            val port = yaml.getInt(EditorNames.KEY_PORT, DEFAULT_PORT).takeIf { it in 1..65535 } ?: run {
                warn("[OmniGUI] ${EditorNames.KEY_PORT} is not a TCP port (1 to 65535): using $DEFAULT_PORT.")
                DEFAULT_PORT
            }
            val publicUrl = yaml.getString(EditorNames.KEY_PUBLIC_URL, "").orEmpty().trim()
            val publicBase = if (publicUrl.isEmpty()) URI("http://${linkHost(bind)}:$port") else publicOrigin(publicUrl, warn) ?: return null
            val allowedHosts = yaml.getStringList(EditorNames.KEY_ALLOWED_HOSTS).mapNotNull { allowedHost(it, warn) }

            val plainHttp = publicBase.scheme != "https"
            if (plainHttp && !isLoopback(bind)) {
                warn(
                    "[OmniGUI] The editor binds to $bind without an https ${EditorNames.KEY_PUBLIC_URL}: the session cookie " +
                        "crosses the network in clear. Keep 127.0.0.1 behind a TLS reverse proxy.",
                )
            } else if (plainHttp && !isLoopbackHost(publicBase.host)) {
                warn(
                    "[OmniGUI] ${EditorNames.KEY_PUBLIC_URL} is plain http to ${publicBase.host}: the token and the session " +
                        "cookie cross the network in clear. Use an https address.",
                )
            }

            val names = LOOPBACK_NAMES + listOfNotNull(hostName(bind), publicBase.host?.lowercase()) + allowedHosts
            return EditorSettings(bind, port, token, publicBase, names)
        }

        private fun writeDefaults(yaml: YamlConfiguration, file: Path) {
            yaml.options().setHeader(
                listOf(
                    "OmniGUI web editor host. Off by default: it opens a port.",
                    "SECURITY: the permission ${EditorNames.PERMISSION_EDITOR} (and the token) amounts to CONSOLE ACCESS: a menu",
                    "button can run console commands. Give it to trusted administrators only. A link session is bound to the",
                    "player who asked for it and ends at their next request once they lose the permission; a token session names",
                    "nobody, so it cannot test a menu in game. Every save, deletion, publish, upload and test is logged (info).",
                    "${EditorNames.KEY_AUTH_TOKEN}: left empty, a random token is generated when the editor is enabled.",
                    "Never share it; prefer the one-time link of /tw ${EditorNames.COMMAND} ${EditorNames.SUBCOMMAND_EDITOR}.",
                    "${EditorNames.KEY_PUBLIC_URL}: the editor's own origin, scheme://host[:port] (https behind a proxy), never a path;",
                    "a path or any other malformed value keeps the editor off. Left empty, links use the bind address.",
                    "${EditorNames.KEY_ALLOWED_HOSTS}: extra host names accepted in Host. Only the origin of ${EditorNames.KEY_PUBLIC_URL} is accepted",
                    "as an https Origin: an https origin of another listed host is refused for sign-in, saves and the WebSocket.",
                    "Public exposure: put a reverse proxy in front (nginx limit_conn, for example). The embedded server has no cap on",
                    "TCP connections of its own; it only limits the requests in flight (8 body-reading requests per address, 64 in all).",
                    "Behind a proxy every client shares the proxy's address, so those limits are shared too.",
                    "Token sign-in: 10 failed attempts in a minute from one address (30 from all addresses together) block token",
                    "sign-in until the minute slides; the one-time link from /tw ${EditorNames.COMMAND} ${EditorNames.SUBCOMMAND_EDITOR} keeps working meanwhile.",
                ),
            )
            yaml.set(EditorNames.KEY_ENABLED, false)
            yaml.set(EditorNames.KEY_BIND, DEFAULT_BIND)
            yaml.set(EditorNames.KEY_PORT, DEFAULT_PORT)
            yaml.set(EditorNames.KEY_AUTH_TOKEN, "")
            yaml.set(EditorNames.KEY_PUBLIC_URL, "")
            yaml.set(EditorNames.KEY_ALLOWED_HOSTS, emptyList<String>())
            save(yaml, file)
        }

        private fun token(yaml: YamlConfiguration, file: Path, warn: (String) -> Unit, random: SecureRandom): AuthToken? {
            val text = yaml.getString(EditorNames.KEY_AUTH_TOKEN, "").orEmpty().trim()
            if (text.equals(REFUSED_TOKEN, ignoreCase = true)) {
                warn("[OmniGUI] ${EditorNames.KEY_AUTH_TOKEN} '$REFUSED_TOKEN' is not accepted: the editor stays off.")
                return null
            }
            if (text.isEmpty()) {
                val generated = AuthToken.generate(random)
                yaml.set(EditorNames.KEY_AUTH_TOKEN, generated.secret)
                save(yaml, file)
                return generated
            }
            if (text.length < MIN_TOKEN_LENGTH) {
                warn(
                    "[OmniGUI] ${EditorNames.KEY_AUTH_TOKEN} is shorter than $MIN_TOKEN_LENGTH characters: the editor stays off. " +
                        "Empty it to have a random one generated.",
                )
                return null
            }
            return AuthToken(text)
        }

        private fun save(yaml: YamlConfiguration, file: Path) {
            Files.createDirectories(file.toAbsolutePath().parent)
            yaml.save(file.toFile())
            // The file holds the token: owner only, where the file system knows owners.
            if (Files.getFileAttributeView(file, PosixFileAttributeView::class.java) != null) {
                Files.setPosixFilePermissions(file, PosixFilePermissions.fromString(OWNER_ONLY))
            }
        }

        private fun bind(text: String, warn: (String) -> Unit): String =
            runCatching { PackHostServer.literalAddress(text).hostAddress }.getOrElse {
                warn("[OmniGUI] ${EditorNames.KEY_BIND} '$text' is not an IP address: using $DEFAULT_BIND.")
                DEFAULT_BIND
            }

        /**
         * [text] as `scheme://host[:port]` (one trailing slash tolerated), or null with a [warn] for anything else. A path
         * is refused: under a shared origin, another application's page would be same-origin with the editor.
         */
        private fun publicOrigin(text: String, warn: (String) -> Unit): URI? {
            val uri = runCatching { URI(text) }.getOrNull()?.takeIf {
                it.scheme?.lowercase() in setOf("http", "https") && !it.host.isNullOrEmpty() &&
                    it.rawUserInfo == null && it.rawQuery == null && it.rawFragment == null
            }
            if (uri == null) {
                // Not echoed: an address may carry credentials.
                warn(
                    "[OmniGUI] ${EditorNames.KEY_PUBLIC_URL} is not a plain http(s) origin (no user:password, query or " +
                        "fragment): the editor stays off.",
                )
                return null
            }
            if (uri.rawPath.orEmpty() !in setOf("", "/")) {
                warn(
                    "[OmniGUI] ${EditorNames.KEY_PUBLIC_URL} has a path: the editor needs an origin of its own " +
                        "(scheme://host[:port], e.g. a dedicated subdomain), so it stays off.",
                )
                return null
            }
            return URI(uri.scheme.lowercase(), null, uri.host.lowercase(), uri.port, null, null, null)
        }

        private fun allowedHost(text: String, warn: (String) -> Unit): String? {
            val name = text.trim().lowercase()
            if (HOST_NAME.matches(name)) return name
            warn("[OmniGUI] ${EditorNames.KEY_ALLOWED_HOSTS} entry '$text' is not a host name (no scheme, port or path): ignored.")
            return null
        }

        private fun isWildcard(bind: String): Boolean = PackHostServer.literalAddress(bind).isAnyLocalAddress

        private fun isLoopback(bind: String): Boolean = PackHostServer.literalAddress(bind).isLoopbackAddress

        /** `localhost` or a loopback IP literal; any other name may resolve off this machine. */
        private fun isLoopbackHost(host: String): Boolean =
            host.equals("localhost", ignoreCase = true) || runCatching { isLoopback(host) }.getOrDefault(false)

        /** The bind address as a `Host` name, or null for a wildcard bind (it is never what a browser types). */
        private fun hostName(bind: String): String? {
            if (isWildcard(bind)) return null
            val address = PackHostServer.literalAddress(bind)
            return if (address is Inet6Address) "[${compressed(address)}]" else address.hostAddress
        }

        /**
         * RFC 5952 text of [address], the form a browser writes in `Host`: lowercase hex without leading zeros, the
         * longest run of two or more zero groups (the first on a tie) as `::`, no zone. Java's own text is uncompressed.
         */
        internal fun compressed(address: Inet6Address): String {
            val bytes = address.address
            val groups = List(IPV6_GROUPS) { ((bytes[2 * it].toInt() and 0xFF) shl 8) or (bytes[2 * it + 1].toInt() and 0xFF) }
            var runStart = -1
            var runLength = 1
            var index = 0
            while (index < IPV6_GROUPS) {
                if (groups[index] != 0) {
                    index++
                    continue
                }
                val start = index
                while (index < IPV6_GROUPS && groups[index] == 0) index++
                if (index - start > runLength) {
                    runStart = start
                    runLength = index - start
                }
            }
            fun hex(part: List<Int>) = part.joinToString(":") { it.toString(16) }
            if (runStart < 0) return hex(groups)
            return hex(groups.subList(0, runStart)) + "::" + hex(groups.subList(runStart + runLength, IPV6_GROUPS))
        }

        private const val IPV6_GROUPS = 8

        private fun linkHost(bind: String): String = hostName(bind) ?: "127.0.0.1"
    }
}

internal fun sha256(text: String): ByteArray = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))

/** [bytes] random bytes as unpadded base64url: safe in a URL fragment, a cookie and YAML without quoting. */
internal fun randomText(random: SecureRandom, bytes: Int): String =
    Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(bytes).also(random::nextBytes))
