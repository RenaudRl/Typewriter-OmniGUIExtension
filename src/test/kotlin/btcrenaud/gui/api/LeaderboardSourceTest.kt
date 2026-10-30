package btcrenaud.gui.api

import btcrenaud.gui.entries.LeaderboardSourceRow
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.minimessage.MiniMessage
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LeaderboardSourceTest {
    private val alice = UUID.fromString("00000000-0000-0000-0000-00000000000a")

    private fun row(
        key: String,
        name: String = key,
        score: Long = 0,
        scoreText: String = score.toString(),
        values: Map<String, String> = emptyMap(),
        playerId: UUID? = null,
    ) = LeaderboardSourceRow(key, name, playerId, score, scoreText, values)

    private fun rank(rows: List<LeaderboardSourceRow>, order: LeaderboardOrder, includeZero: Boolean = false, limit: Int = 100) =
        LeaderboardRanking.order(LeaderboardService.rowsFromSource("test") { rows }, order, includeZero, limit)

    @Test
    fun `source rows are ranked by score, then name, then key, with scores beyond Int`() {
        val big = Int.MAX_VALUE.toLong() + 5
        val ranked = rank(
            listOf(row("b", "Beta", 10), row("a", "Alpha", 10), row("c", "Gamma", big), row("d", "Delta", 3)),
            LeaderboardOrder.DESCENDING,
        )

        assertEquals(listOf("Gamma", "Alpha", "Beta", "Delta"), ranked.map { it.name })
    }

    @Test
    fun `ascending order, zero filter and limit apply to source rows`() {
        val rows = listOf(row("a", "A", 0), row("b", "B", 30), row("c", "C", 20), row("d", "D", 10))

        assertEquals(listOf("D", "C"), rank(rows, LeaderboardOrder.ASCENDING, limit = 2).map { it.name })
        assertEquals(listOf("A", "D", "C", "B"), rank(rows, LeaderboardOrder.ASCENDING, includeZero = true).map { it.name })
    }

    @Test
    fun `equal names are told apart by the row key`() {
        val ranked = rank(listOf(row("k2", "Same", 5), row("k1", "Same", 5)), LeaderboardOrder.DESCENDING)

        assertEquals(listOf("source:k1", "source:k2"), ranked.map { it.key.stableKey })
    }

    @Test
    fun `tokens show scoreText, raw score and values`() {
        val tokens = LeaderboardService.rowsFromSource("test") {
            listOf(row("a", "Alice", 83_000, scoreText = "01:23", values = mapOf("runs" to "12", "best" to "01:23")))
        }.single().tokens(4)

        assertEquals("4", tokens["{rank}"])
        assertEquals("Alice", tokens["{name}"])
        assertEquals("01:23", tokens["{score}"])
        assertEquals("83000", tokens["{score_raw}"])
        assertEquals("12", tokens["{value_runs}"])
        assertEquals("01:23", tokens["{value_best}"])
    }

    /** The path of a row text: tokens as literals, then the GuiText render (OmniGUI tags registered). */
    private fun rendered(template: String, tokens: Map<String, String>): Component {
        val (body, extra) = rowTemplate(template, tokens)
        return GuiText.parse(body, null) { text, resolvers -> MiniMessage.miniMessage().deserialize(text, *(resolvers.toList() + extra).toTypedArray()) }
    }

    private fun fonts(component: Component): Int =
        (if (component.font() != null) 1 else 0) + component.children().sumOf(::fonts)

    private fun styled(component: Component): Boolean =
        component.color() != null || component.decorations().values.any { it == TextDecoration.State.TRUE } ||
            component.children().any(::styled)

    @Test
    fun `a name, a score text and values are literal text in a row, whatever tags they carry`() {
        val tokens = LeaderboardService.rowsFromSource("test") {
            listOf(row("a", "<shift:-300>Eve", 1, scoreText = "<red>9", values = mapOf("label" to "<font:x>big</font>")))
        }.single().tokens(1)

        val component = rendered("{name} {score} {value_label}", tokens)

        assertEquals("<shift:-300>Eve <red>9 <font:x>big</font>", PlainTextComponentSerializer.plainText().serialize(component))
        assertEquals(0, fonts(component), "no shift, no font")
        assertEquals(false, styled(component))
    }

    @Test
    fun `a token that holds a click tag runs nothing`() {
        val component = rendered("{world}", mapOf("{world}" to "<click:run_command:'/op x'>w"))

        assertEquals(null, component.clickEvent())
        assertEquals("<click:run_command:'/op x'>w", PlainTextComponentSerializer.plainText().serialize(component))
    }

    @Test
    fun `the tags the author wrote in a row template stay interpreted`() {
        val component = rendered("<red>{name}</red><shift:-300>{rank}", mapOf("{name}" to "Eve", "{rank}" to "3"))

        assertEquals(true, styled(component), "the author's <red> colours the name")
        assertEquals(true, fonts(component) > 0, "the author's <shift> still shifts")
        assertEquals(true, PlainTextComponentSerializer.plainText().serialize(component).let { "Eve" in it && "3" in it })
    }

    @Test
    fun `equal scores are ordered by the raw name, not by its escaped form`() {
        // Escaped, "<red>" becomes "\<red>" and sorts after "[z" ('\' follows '['); raw, '<' sorts before '['.
        val ranked = rank(listOf(row("a", "[z", 5), row("b", "<red>", 5)), LeaderboardOrder.DESCENDING)

        assertEquals(listOf("<red>", "[z"), ranked.map { it.name })
    }

    @Test
    fun `the ranking and the tokens both work on the plain text`() {
        val ranked = rank(listOf(row("a", "<red>a", 3), row("b", "<red>b", 2)), LeaderboardOrder.DESCENDING, limit = 1)

        assertEquals(listOf("<red>a"), ranked.map { it.name })
        assertEquals("<red>a", ranked.single().tokens(1)["{name}"], "escaping is the render's job, not the token's")
    }

    @Test
    fun `a source row speaks about its player when it has one`() {
        val rows = LeaderboardService.rowsFromSource("test") { listOf(row("a", playerId = alice), row("b")) }

        assertEquals(alice, rows[0].subjectUuid())
        assertNull(rows[1].subjectUuid())
    }

    @Test
    fun `a failing source shows no rows instead of breaking the menu`() {
        repeat(2) {
            assertEquals(emptyList(), LeaderboardService.rowsFromSource("broken") { error("boom") })
        }
    }

    @Test
    fun `fact rows keep their tokens and gain only the raw score`() {
        val fact = LeaderboardRow(LeaderboardRowKey.Player(alice), "Alice", 7)

        assertEquals("7", fact.scoreText)
        assertEquals(
            mapOf(
                "{rank}" to "2", "{name}" to "Alice", "{score}" to "7", "{score_raw}" to "7",
                "{group}" to "", "{world}" to "",
            ),
            fact.tokens(2),
        )
        assertEquals(alice, fact.subjectUuid())
    }
}
