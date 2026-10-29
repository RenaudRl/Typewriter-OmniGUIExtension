package btcrenaud.gui.editor.web

import java.security.SecureRandom
import java.util.HexFormat
import java.util.UUID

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
    /**
     * A pending code or an open session: when it expires, and the player whose `/tw omnigui editor` issued the link
     * (null for a session opened with the long token, which names nobody).
     */
    private class Grant(val expiry: Long, val playerId: UUID?) {
        /** The last access verdict worth remembering and when it stops being; dies with the grant. Guarded by the instance lock. */
        var verdict: EditorAccess.Verdict? = null
        var verdictExpiry = 0L
    }

    private val codes = LinkedHashMap<String, Grant>()
    private val sessions = LinkedHashMap<String, Grant>()

    /**
     * A fresh code for the one-time link, bound to [playerId]: the session it opens acts for that player only. The
     * oldest pending code is dropped beyond [MAX_PENDING_CODES].
     */
    @Synchronized
    fun issueCode(playerId: UUID? = null): String {
        purge()
        val code = randomText(random, SECRET_BYTES)
        codes[digest(code)] = Grant(clock() + CODE_LIFETIME_MILLIS, playerId)
        dropOldest(codes, MAX_PENDING_CODES)
        return code
    }

    /** Consumes [code] and opens a session bound to its player; null when the code is unknown, expired or already used. */
    @Synchronized
    fun redeemCode(code: String): String? {
        if (code.length > MAX_SECRET_LENGTH) return null
        val grant = codes.remove(digest(code)) ?: return null
        return if (grant.expiry > clock()) openFor(grant.playerId) else null
    }

    /** Opens a session after the long token was checked by the caller: bound to no player. */
    @Synchronized
    fun open(): String = openFor(null)

    private fun openFor(playerId: UUID?): String {
        purge()
        val id = randomText(random, SECRET_BYTES)
        sessions[digest(id)] = Grant(clock() + SESSION_LIFETIME_MILLIS, playerId)
        dropOldest(sessions, MAX_SESSIONS)
        return id
    }

    @Synchronized
    fun isValid(sessionId: String?): Boolean = grantOf(sessionId) != null

    /**
     * Who a valid session acts for (a [EditorCaller] without player for the long token), or null when the session is
     * invalid. One lookup: validity and player cannot disagree.
     */
    @Synchronized
    fun callerOf(sessionId: String?): EditorCaller? = grantOf(sessionId)?.let { EditorCaller(it.playerId) }

    /**
     * The access verdict kept for this session, or null when none was kept or it ran out. Kept with the session, so it
     * is bounded by the session count and forgotten when the session is closed, expires or is dropped.
     */
    @Synchronized
    fun rememberedVerdict(sessionId: String?): EditorAccess.Verdict? =
        grantOf(sessionId)?.takeIf { clock() < it.verdictExpiry }?.verdict

    /** Keeps [verdict] for [lifetimeMillis] on a valid session; does nothing for a session that is gone. */
    @Synchronized
    fun rememberVerdict(sessionId: String?, verdict: EditorAccess.Verdict, lifetimeMillis: Long) {
        val grant = grantOf(sessionId) ?: return
        grant.verdict = verdict
        grant.verdictExpiry = clock() + lifetimeMillis
    }

    private fun grantOf(sessionId: String?): Grant? {
        if (sessionId == null || sessionId.length > MAX_SECRET_LENGTH) return null
        return sessions[digest(sessionId)]?.takeIf { it.expiry > clock() }
    }

    @Synchronized
    fun close(sessionId: String?) {
        if (sessionId == null || sessionId.length > MAX_SECRET_LENGTH) return
        sessions.remove(digest(sessionId))
    }

    private fun purge() {
        val now = clock()
        codes.values.removeIf { it.expiry <= now }
        sessions.values.removeIf { it.expiry <= now }
    }

    private fun dropOldest(map: LinkedHashMap<String, Grant>, max: Int) {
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
