package btcrenaud.gui.api

/**
 * Fills the PlaceholderAPI placeholders of a button command, and the `{input}` of an input dialog
 * command, one token at a time, so that a VALUE (a nickname, a guild name, a LuckPerms prefix, the
 * text a player typed) can never add arguments, a second command or a line break to what the author
 * wrote. The author's template is never touched.
 *
 * - Always: control characters and line breaks are removed from every value.
 * - A command run by the console (it has every permission): a value holding a space or one of
 *   [CONSOLE_UNSAFE] makes the command REFUSED, it is not run. A vanilla name (`[A-Za-z0-9_]`) always passes.
 * - A command run by the player: the value goes in as is (after the first rule), the player could type it.
 */
internal object CommandPlaceholders {

    sealed interface Result {
        data class Resolved(val command: String) : Result

        /** [placeholder] is the token whose value was refused (`%guild_name%`), never the value. */
        data class Refused(val placeholder: String) : Result
    }

    private val CONTROL = Regex("[\\u0000-\\u001F\\u007F]")

    /** Space, then what splits, quotes, escapes or targets in a command: `@ ; " ' \ { } [ ] § &`. */
    private val CONSOLE_UNSAFE = Regex("[ @;\"'\\\\{}\\[\\]§&]")

    /** Token of the text a player types in an input dialog; its `onInputCommands` are all run by the console. */
    const val INPUT_TOKEN = "{input}"

    private val INPUT = Regex.fromLiteral(INPUT_TOKEN)

    /** [valueOf] gives the text of a token (PlaceholderAPI in the game); a token it leaves unchanged stays as is. */
    fun resolve(template: String, console: Boolean, valueOf: (String) -> String): Result =
        fill(template, GuiText.PLACEHOLDER, console, valueOf)

    /**
     * [template] with every [INPUT_TOKEN] replaced by the [typed] text, under the console rule: the
     * player chooses that text, so a space or a command character refuses the whole command.
     */
    fun resolveInput(template: String, typed: String): Result = fill(template, INPUT, console = true) { typed }

    private fun fill(template: String, tokens: Regex, console: Boolean, valueOf: (String) -> String): Result {
        var refused: String? = null
        val command = tokens.replace(template) { match ->
            val value = valueOf(match.value)
            if (value == match.value) return@replace value
            val clean = CONTROL.replace(value, "")
            if (console && refused == null && CONSOLE_UNSAFE.containsMatchIn(clean)) refused = match.value
            clean
        }
        return refused?.let { Result.Refused(it) } ?: Result.Resolved(command)
    }
}
