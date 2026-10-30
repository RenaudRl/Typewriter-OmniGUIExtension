package btcrenaud.gui.api

import kotlin.test.Test
import kotlin.test.assertEquals

/** How a placeholder value enters a button command, without a server. */
class CommandPlaceholdersTest {

    private fun resolve(template: String, console: Boolean, vararg values: Pair<String, String>) =
        CommandPlaceholders.resolve(template, console) { values.toMap()[it] ?: it }

    private fun resolved(command: String) = CommandPlaceholders.Result.Resolved(command)

    @Test
    fun `a console command with a plain name runs`() {
        assertEquals(resolved("give Notch_01 diamond"), resolve("give %player_name% diamond", true, "%player_name%" to "Notch_01"))
    }

    @Test
    fun `a console command is refused when a value holds a space or a command character`() {
        for (bad in listOf("a b", "@a", "x;op y", "a\"b", "a'b", "a\\b", "{x}", "[x]", "§cX", "&cX")) {
            assertEquals(
                CommandPlaceholders.Result.Refused("%guild%"),
                resolve("say %guild%", true, "%guild%" to bad),
                "value '$bad'",
            )
        }
    }

    @Test
    fun `the refusal names the placeholder, not the value`() {
        val result = resolve("say %a% %b%", true, "%a%" to "ok", "%b%" to "bad value") as CommandPlaceholders.Result.Refused

        assertEquals("%b%", result.placeholder)
    }

    @Test
    fun `a player command takes a value with a space as is`() {
        assertEquals(resolved("tell Eve hello big world"), resolve("tell Eve %msg%", false, "%msg%" to "hello big world"))
        assertEquals(resolved("x @a;y"), resolve("x %v%", false, "%v%" to "@a;y"))
    }

    @Test
    fun `line breaks and control characters are removed, for the console and for the player`() {
        assertEquals(resolved("say Eve"), resolve("say %n%", true, "%n%" to "E\r\nv\u0000e\u007F"))
        // The break goes, the space the player typed stays.
        assertEquals(resolved("say hi there"), resolve("say %n%", false, "%n%" to "hi \nthere"))
    }

    @Test
    fun `the template of the author is left as written`() {
        val template = "msg Eve \"a b\" ; {x} & [y] %unknown%"

        assertEquals(resolved(template), resolve(template, true))
    }

    @Test
    fun `a typed word fills every input token of a console command`() {
        assertEquals(resolved("lp user Eve meta set home abc abc"), CommandPlaceholders.resolveInput("lp user Eve meta set home {input} {input}", "abc"))
    }

    @Test
    fun `typed text with a space or a command character refuses the input command`() {
        for (bad in listOf("a b", "@a", "x;op Eve", "a\"b", "{x}", "&cX")) {
            assertEquals(CommandPlaceholders.Result.Refused("{input}"), CommandPlaceholders.resolveInput("say {input}", bad), "typed '$bad'")
        }
    }

    @Test
    fun `a line break typed in an input is removed`() {
        assertEquals(resolved("say abc"), CommandPlaceholders.resolveInput("say {input}", "a\nb\r\nc"))
    }

    @Test
    fun `an input command reads only its input token, not placeholders`() {
        assertEquals(resolved("say %x% abc"), CommandPlaceholders.resolveInput("say %x% {input}", "abc"))
    }

    @Test
    fun `a token the provider leaves unchanged stays and is never judged`() {
        assertEquals(resolved("say %some thing%"), resolve("say %some thing%", true))
    }
}
