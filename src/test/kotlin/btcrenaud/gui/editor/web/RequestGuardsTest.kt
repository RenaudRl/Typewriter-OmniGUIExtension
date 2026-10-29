package btcrenaud.gui.editor.web

import java.net.URI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RequestGuardsTest {

    private val guards = RequestGuards(setOf("localhost", "127.0.0.1", "[::1]", "editor.example.com"), URI("https://editor.example.com"))

    @Test
    fun `origin - must match the Host it was sent to, port included`() {
        assertTrue(guards.isOriginAllowed("http://127.0.0.1:8082", "127.0.0.1:8082"))
        assertTrue(guards.isOriginAllowed("http://[::1]:8082", "[::1]:8082"))
        assertFalse(guards.isOriginAllowed("http://127.0.0.1:8083", "127.0.0.1:8082"), "other port of the same host")
        assertFalse(guards.isOriginAllowed("http://localhost:8082", "127.0.0.1:8082"), "other name")
        assertFalse(guards.isOriginAllowed("http://evil.com:8082", "evil.com:8082"), "Host not allowed")
    }

    @Test
    fun `origin - a Host without port means the default port of the origin scheme`() {
        assertTrue(guards.isOriginAllowed("https://editor.example.com", "editor.example.com"))
        assertTrue(guards.isOriginAllowed("http://localhost", "localhost"))
        assertFalse(guards.isOriginAllowed("http://localhost:8083", "localhost"), "a page on another port posting to port 80")
    }

    @Test
    fun `origin - the public url origin is accepted behind a proxy that rewrites Host`() {
        assertTrue(guards.isOriginAllowed("https://editor.example.com", "127.0.0.1:8082"))
        assertFalse(guards.isOriginAllowed("http://editor.example.com", "127.0.0.1:8082"), "scheme differs")
    }

    @Test
    fun `origin - absent, null, with a path or credentials, or another scheme is refused`() {
        listOf(null, "", "null", "http://127.0.0.1:8082/", "http://u@127.0.0.1:8082", "ws://127.0.0.1:8082", "file://").forEach {
            assertFalse(guards.isOriginAllowed(it, "127.0.0.1:8082"), "Origin '$it'")
        }
    }

    @Test
    fun `host - parses names, IPv6 literals and ports, refuses the rest`() {
        assertEquals(RequestGuards.Authority("[::1]", 8082), RequestGuards.parseAuthority("[::1]:8082"))
        assertEquals(RequestGuards.Authority("localhost", null), RequestGuards.parseAuthority("LocalHost"))
        listOf("", "a b", "host:0", "host:65536", "host:", "[::1", "evil.com/", "a@b").forEach {
            assertNull(RequestGuards.parseAuthority(it), "'$it'")
        }
    }

    @Test
    fun `brute force - 10 attempts per address group and 30 in all per minute`() {
        var now = 0L
        val limiter = SessionRateLimiter(clock = { now })
        repeat(10) { assertTrue(limiter.tryAcquire("a")) }
        assertFalse(limiter.tryAcquire("a"), "11th from the same group")
        repeat(20) { assertTrue(limiter.tryAcquire("group-$it")) }
        assertFalse(limiter.tryAcquire("fresh"), "31st in all")
        now += 60_000L
        assertTrue(limiter.tryAcquire("a"))
    }

    @Test
    fun `brute force - an IPv6 slash 64 is one group, an IPv4 address is its own`() {
        assertEquals(SessionRateLimiter.groupOf("2001:db8:1:2::1"), SessionRateLimiter.groupOf("2001:db8:1:2:ffff::9"))
        assertNotEquals(SessionRateLimiter.groupOf("2001:db8:1:2::1"), SessionRateLimiter.groupOf("2001:db8:1:3::1"))
        assertNotEquals(SessionRateLimiter.groupOf("192.0.2.1"), SessionRateLimiter.groupOf("192.0.2.2"))
    }

    @Test
    fun `sessions - codes expire, are single use, and sessions end at close or after 12 hours`() {
        var now = 0L
        val sessions = EditorSessions(clock = { now })
        val code = sessions.issueCode()
        val session = sessions.redeemCode(code)!!
        assertNull(sessions.redeemCode(code))
        assertTrue(sessions.isValid(session))
        now += EditorSessions.SESSION_LIFETIME_MILLIS
        assertFalse(sessions.isValid(session))

        val other = sessions.open()
        sessions.close(other)
        assertFalse(sessions.isValid(other))
        assertFalse(sessions.isValid(null))
        assertFalse(sessions.isValid("x".repeat(10_000)))
    }

    @Test
    fun `token - compared on its whole value`() {
        val token = AuthToken("a".repeat(40))
        assertTrue(token.matches("a".repeat(40)))
        assertFalse(token.matches("a".repeat(39)))
        assertFalse(token.matches("a".repeat(41)))
        assertEquals("AuthToken(***)", token.toString())
    }
}
