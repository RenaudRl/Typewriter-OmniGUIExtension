package btcrenaud.gui.api

import btcrenaud.gui.api.SummaryLine.Row
import btcrenaud.gui.api.SummaryLine.Text
import kotlin.test.Test
import kotlin.test.assertEquals

class LeaderboardSummaryTest {
    @Test
    fun `the rows line becomes one line per ranked row, between the header and the footer`() {
        val plan = summaryLore(listOf("<gold>Top", "  {rows}  ", "<gray>Updated live"), rowCount = 3)

        assertEquals(listOf(Text("<gold>Top"), Row(0), Row(1), Row(2), Text("<gray>Updated live")), plan)
    }

    @Test
    fun `without a rows line the ranking is appended after the lore`() {
        assertEquals(listOf(Text("<gold>Top"), Row(0), Row(1)), summaryLore(listOf("<gold>Top"), rowCount = 2))
    }

    @Test
    fun `an empty ranking leaves only the authored lines`() {
        assertEquals(listOf(Text("Header"), Text("Footer")), summaryLore(listOf("Header", "{rows}", "Footer"), rowCount = 0))
    }

    @Test
    fun `rows embedded in a longer line are not expanded`() {
        assertEquals(listOf(Text("Top: {rows}"), Row(0)), summaryLore(listOf("Top: {rows}"), rowCount = 1))
    }
}
