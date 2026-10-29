package btcrenaud.gui.editor.web

import java.security.SecureRandom
import java.util.HexFormat

/**
 * One-time link codes and the sessions they open, in memory only: a reload of the extension forgets them, and the
 * editor has to be opened again.
 *
 * Codes and session ids are 256-bit random values. They are stored by their SHA-256, never in clear: a lookup by
 * digest leaks nothing about the value through timing, and a heap dump holds no usable secret. A code is valid
 * [CODE_LIFETIME_MILLIS] and consumed by its first redemption, whether that redemption is the legitimate one or not.
 *
 * Thread-safe: every operation holds the instance lock (calls come from Ktor threads and from the command).
 */
internal class EditorSessions(
    private val clock: () -> Long = System::currentTimeMillis,
    private val random: SecureRandom = SecureRandom(),
) {
    private val codes = LinkedHashMap<String, Long>()
    private val sessions = LinkedHashMap<String, Long>()

    /** A fresh code for the one-time link. The oldest pending code is dropped beyond [MAX_PENDING_CODES]. */
    @Synchronized
    fun issueCode(): String {
        purge()
        val code = randomText(random, SECRET_BYTES)
        codes[digest(code)] = clock() + CODE_LIFETIME_MILLIS
        dropOldest(codes, MAX_PENDING_CODES)
        return code
    }

    /** Consumes [code] and opens a session; null when the code is unknown, expired or already used. */
    @Synchronized
    fun redeemCode(code: String): String? {
        if (code.length > MAX_SECRET_LENGTH) return null
        val expiry = codes.remove(digest(code)) ?: return null
        return if (expiry > clock()) open() else null
    }

    /** Opens a session after the long token was checked by the caller. */
    @Synchronized
    fun open(): String {
        purge()
        val id = randomText(random, SECRET_BYTES)
        sessions[digest(id)] = clock() + SESSION_LIFETIME_MILLIS
        dropOldest(sessions, MAX_SESSIONS)
        return id
    }

    @Synchronized
    fun isValid(sessionId: String?): Boolean {
        if (sessionId == null || sessionId.length > MAX_SECRET_LENGTH) return false
        val expiry = sessions[digest(sessionId)] ?: return false
        return expiry > clock()
    }

    @Synchronized
    fun close(sessionId: String?) {
        if (sessionId == null || sessionId.length > MAX_SECRET_LENGTH) return
        sessions.remove(digest(sessionId))
    }

    private fun purge() {
        val now = clock()
        codes.values.removeIf { it <= now }
        sessions.values.removeIf { it <= now }
    }

    private fun dropOldest(map: LinkedHashMap<String, Long>, max: Int) {
        val iterator = map.keys.iterator()
        while (map.size > max && iterator.hasNext()) {
            iterator.next()
            iterator.remove()
        }
    }

    private fun digest(secret: String): String = HexFormat.of().formatHex(sha256(secret))

    companion object {
        const val CODE_LIFETIME_MILLIS = 60_000L
        const val SESSION_LIFETIME_MILLIS = 12 * 60 * 60 * 1000L
        const val SESSION_LIFETIME_SECONDS = SESSION_LIFETIME_MILLIS / 1000
        private const val SECRET_BYTES = 32
        /** Longer input is not a code or a session id: refused before hashing. */
        private const val MAX_SECRET_LENGTH = 128
        private const val MAX_PENDING_CODES = 16
        private const val MAX_SESSIONS = 32
    }
}
