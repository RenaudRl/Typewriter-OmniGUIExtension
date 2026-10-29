package btcrenaud.gui.services

import btcrenaud.gui.api.GuiText
import btcrenaud.gui.api.MenuDefinition
import btcrenaud.gui.api.Viewport
import btcrenaud.gui.resourcepack.font.GuiTitleTags
import btcrenaud.gui.viewport.ViewportFrames
import btcrenaud.gui.viewport.ViewportTitle
import com.typewritermc.engine.paper.utils.asMiniWithResolvers
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.minimessage.MiniMessage
import org.bukkit.entity.Player

/**
 * Compiles a GUI title Component from a [MenuDefinition].
 *
 * The title MiniMessage string may contain CraftEngine tags ([shift], [image]), our own
 * `<gui_line>` and `<gui_viewport:KEY>`, all resolved by [GuiTitleTags]. For scrollable menus, the
 * title is rebuilt with viewport-adjusted offsets so visual elements scroll correctly.
 */
object TitleCompiler {

    fun compile(definition: MenuDefinition, viewport: Viewport? = null): Component =
        compile(definition, viewport, null)

    /**
     * [compile] for [viewer]: the PlaceholderAPI placeholders of [MenuDefinition.rawTitle] are resolved for
     * that player and their RESULT is inserted as plain text, never read again as MiniMessage. A value a
     * player controls (guild name, nickname) such as `<shift:-400>` or `<font:x>` therefore cannot shift or
     * restyle the title; the tags of the template itself (`<shift>`, `<gui_line>`, `<gui_viewport>`) stay
     * interpreted. `null` viewer: same rendering as the two-argument [compile] (no placeholder resolved).
     *
     * Extensions must put the RAW template (placeholders unresolved) in [MenuDefinition.rawTitle] and must
     * not substitute PlaceholderAPI themselves beforehand: a value pre-substituted into the template is
     * parsed as MiniMessage and re-opens the injection.
     */
    fun compile(definition: MenuDefinition, viewport: Viewport?, viewer: Player?): Component {
        val rawTitle = definition.rawTitle ?: return definition.title ?: Component.empty()
        return compileRaw(rawTitle, viewport, parserFor(viewer))
    }

    /**
     * [compile] for an open session: every `<gui_viewport>` of the title receives the position of
     * its viewport ([MenuSessionService.ActiveSession.viewportPositions]), hence the frame it shows.
     */
    internal fun compileFor(session: MenuSessionService.ActiveSession): Component {
        val rawTitle = session.definition.rawTitle ?: return compile(session.definition, session.viewport, session.player)
        val positioned = ViewportTitle.withPositions(rawTitle) { key ->
            ViewportFrames[key]?.let { session.viewportPositions[it.name] }
        }
        return compileRaw(positioned, session.viewport, parserFor(session.player))
    }

    /** The engine parse; with a [viewer] the placeholders become text first ([GuiText.parse]). */
    private fun parserFor(viewer: Player?): (String) -> Component =
        if (viewer == null) ::parseTitle else { template -> GuiText.parse(template, viewer) }

    /** True when the title must be followed: the entry asks for it, or a scrolling viewport is in it. */
    internal fun followsTitle(definition: MenuDefinition): Boolean =
        definition.followsTitle || ViewportTitle.keysIn(definition.rawTitle.orEmpty()).isNotEmpty()

    /**
     * [compile] without the definition (whose [btcrenaud.gui.GuiType] needs a running server).
     * [parse] is the engine parse in game ([parseTitle]); the default is a plain MiniMessage (no engine,
     * no resolver), which the tests use.
     */
    internal fun compileRaw(
        rawTitle: String,
        viewport: Viewport? = null,
        parse: (String) -> Component = ::parsePlain,
    ): Component {
        val source = if (viewport != null && (viewport.x > 0 || viewport.y > 0)) {
            adjustTitleForViewport(rawTitle, viewport)
        } else {
            rawTitle
        }
        // Fallback: plain text if MiniMessage parsing fails.
        return runCatching { parse(source) }.getOrElse { Component.text(source) }
    }

    /**
     * True when [current] is not the title the client already shows ([last], `null` = unknown).
     *
     * Compares the FULL Components, never their legacy text: two titles differing only by font
     * (ascent variants) share the same legacy text and would never be resent.
     */
    internal fun differs(last: Component?, current: Component): Boolean = last != current

    /**
     * True when an open menu must resend its title: it follows it ([followsTitle]) and [current] is
     * not the one the client shows ([last]). A resend reopens the client window then resyncs its
     * content: never "just in case".
     */
    internal fun needsResend(followsTitle: Boolean, last: Component?, current: Component): Boolean =
        followsTitle && differs(last, current)

    /**
     * One resend decision of an open menu: runs [send] (which puts [current] on the open window and
     * says whether it left) only when [needsResend], and returns the title the client shows after it.
     * A resend that did not leave keeps [last], so the next render retries instead of trusting a screen
     * that is out of date.
     */
    internal fun resendIfChanged(
        followsTitle: Boolean,
        last: Component?,
        current: Component,
        send: (Component) -> Boolean,
    ): Component? {
        if (!needsResend(followsTitle, last, current)) return last
        return if (send(current)) current else last
    }

    /**
     * True when a resend must wait: the last one left [sinceLastSentNanos] ago (`null` = never) and
     * [minTicks] have not passed yet. Only the auto-refresh asks: a scroll is the player's own action and
     * is never delayed.
     */
    internal fun withinMinInterval(sinceLastSentNanos: Long?, minTicks: Long): Boolean =
        sinceLastSentNanos != null && sinceLastSentNanos < minTicks * NANOS_PER_TICK

    private const val NANOS_PER_TICK = 50_000_000L

    /** Re-parsing at render time ensures the tag resolvers are active. */
    private fun parseTitle(miniMessage: String): Component =
        miniMessage.asMiniWithResolvers(*GuiTitleTags.resolvers().toTypedArray())

    /** Plain MiniMessage parse, no engine and no resolver: for the tests. */
    private fun parsePlain(miniMessage: String): Component = MiniMessage.miniMessage().deserialize(miniMessage)

    /**
     * Adjusts the title MiniMessage for a scrolled viewport.
     *
     * Strategy: shift the initial cursor position to account for the viewport offset.
     * This causes elements that are now off-screen to shift left/up, and brings
     * scrolled-into-view elements into the visible area.
     */
    private fun adjustTitleForViewport(rawTitle: String, viewport: Viewport): String {
        // Each slot is 18 pixels wide/tall in the Minecraft GUI coordinate space.
        val scrollOffsetX = viewport.x * 18
        val scrollOffsetY = viewport.y * 18

        if (scrollOffsetX == 0 && scrollOffsetY == 0) return rawTitle

        // Shift tags are RELATIVE cursor moves, so adjusting every tag would compound
        // the offset (element k would drift by k×offset). Prefixing a single negative
        // shift moves the whole composition left while preserving relative positions.
        // Vertical scrolling cannot be expressed in the title string itself — it
        // requires per-offset ascent variants in the font providers.
        return if (scrollOffsetX != 0) {
            "<shift:${-scrollOffsetX}>$rawTitle"
        } else {
            rawTitle
        }
    }
}
