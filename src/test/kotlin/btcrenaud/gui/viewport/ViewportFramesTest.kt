package btcrenaud.gui.viewport

import btcrenaud.gui.GuiConfigEntry
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ViewportFramesTest {

    @AfterTest
    fun reset() {
        ViewportFrames.replace(emptyMap())
    }

    @Test
    fun `a report is given once, and re-armed when the frames are replaced`() {
        assertTrue(ViewportFrames.firstReport("key:0a1b2c3d"))
        assertFalse(ViewportFrames.firstReport("key:0a1b2c3d"))
        assertTrue(ViewportFrames.firstReport("name:map"), "another subject is reported on its own")

        ViewportFrames.replace(emptyMap())

        assertTrue(ViewportFrames.firstReport("key:0a1b2c3d"), "a later failure must be logged again")
        assertTrue(ViewportFrames.firstReport("name:map"))
    }

    @Test
    fun `off a server the adjustable guard rails equal the configuration defaults`() {
        val config = GuiConfigEntry()
        assertEquals(config.viewportMaxFrames, ViewportLimits.maxFrames)
        assertEquals(config.viewportMaxPixelsTotal.toLong(), ViewportLimits.maxPixelsTotal)
        assertEquals(128, config.viewportMaxFrames)
        assertEquals(4_194_304, config.viewportMaxPixelsTotal)
    }

    @Test
    fun `replace swaps the whole map`() {
        val frames = FrameSet("0a1b2c3d", "map", 1, 1, listOf(4))
        ViewportFrames.replace(mapOf(frames.key to frames))
        assertEquals(frames, ViewportFrames["0a1b2c3d"])
        ViewportFrames.replace(emptyMap())
        assertEquals(null, ViewportFrames["0a1b2c3d"])
    }
}
