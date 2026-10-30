package btcrenaud.gui.render

import btcrenaud.gui.demo.DemoPackNames
import btcrenaud.gui.demo.DemoPackResources
import btcrenaud.gui.editor.assets.GuiFonts
import btcrenaud.gui.editor.assets.GuiPackAssembler
import btcrenaud.gui.editor.assets.GuiPackContent
import btcrenaud.gui.editor.assets.StandalonePackGenerator
import btcrenaud.gui.resourcepack.font.GuiLineSpec
import btcrenaud.gui.resourcepack.font.GuiTagResolvers
import btcrenaud.gui.resourcepack.font.GuiTitleTags
import btcrenaud.gui.resourcepack.font.LineAlign
import btcrenaud.gui.resourcepack.font.VanillaAlphabet
import btcrenaud.gui.viewport.ViewportTitle
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import net.kyori.adventure.key.Key
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.minimessage.MiniMessage
import java.nio.file.Files
import java.nio.file.Path

/** One compiled title of a demo menu (the menu's, or one view's) with the layers it draws, in title order. */
data class TitleScope(val menuId: String, val viewId: String?, val title: String, val layers: List<JsonObject>, val containerType: String) {
    val name: String get() = if (viewId == null) menuId else "$menuId-$viewId"
}

/** A run of glyphs drawn between two cursor moves: one image, one viewport frame, or the text of one `<gui_line>`. */
data class DrawnElement(val font: Key, val x: Int, val width: Int)

/**
 * The demo as the server publishes it ([GuiPackAssembler] over the shipped entries and the theme textures)
 * and its titles laid out by [ClientTitleRenderer]: what a player would see, without a player.
 */
object DemoTitles {

    val entries: List<JsonObject> by lazy { DemoPackResources.load() }

    val menus: List<JsonObject> get() = entries.filter { it.get("type")?.asString == "open_gui" }

    /** The pack the server builds for the demo, in [dir] (theme textures, published page). */
    fun assemble(dir: Path): GuiPackContent {
        val assetsDir = dir.resolve("assets")
        StandalonePackGenerator.ensureDefaultAssets(assetsDir)
        val pages = Files.createDirectories(dir.resolve("pages"))
        val page = JsonObject().apply { add("entries", JsonArray().apply { entries.forEach(::add) }) }
        Files.writeString(pages.resolve("${DemoPackNames.PAGE_ID}.json"), page.toString())
        return GuiPackAssembler.assemble(
            assetsDir, pages, StandalonePackGenerator.standaloneRegistry(assetsDir),
            alphabetOf = { if (it == VanillaAlphabet.KEY) VanillaAlphabet.alphabet else null },
            warn = { error("demo pack warning: $it") },
        )
    }

    /** The titles of [menu]: one per view when it has views (the menu title is the first view's), else its own. */
    fun scopes(menu: JsonObject): List<TitleScope> {
        val id = menu.get("id").asString
        val container = menu.get("containerType")?.asString ?: "CHEST_6_ROW"
        val layers = menu.getAsJsonArray("_visual_layers")?.map { it.asJsonObject }.orEmpty()
        val views = menu.getAsJsonArray("views")?.map { it.asJsonObject }.orEmpty()
        if (views.isEmpty()) return listOf(TitleScope(id, null, menu.get("title").asString, layers.filter { !it.has("viewId") }, container))
        return views.map { view ->
            val viewId = view.get("id").asString
            TitleScope(id, viewId, view.get("title").asString, layers.filter { it.get("viewId")?.asString == viewId }, container)
        }
    }

    /** Title origin of the editor's container model (`web/src/model/container.ts`) for the containers the demo uses. */
    fun originX(containerType: String): Int = when (containerType) {
        "ANVIL" -> 60
        "CRAFTING_TABLE" -> 28
        "SMITHING_TABLE" -> 44
        "MERCHANT" -> 49
        "DISPENSER", "FURNACE", "BREWING_STAND" -> 0
        else -> 8
    }

    /** [title] parsed by the runtime path of every title ([GuiTitleTags]), the viewports drawn from [content]. */
    fun resolve(title: String, content: GuiPackContent): Component = MiniMessage.miniMessage().deserialize(
        title,
        GuiTagResolvers.shift(),
        GuiTagResolvers.line(GuiTitleTags.registry),
        ViewportTitle.resolver(frameSetOf = content.frames::get, onMissing = { error("viewport $it has no frames") }),
    )

    /** [placed] cut into drawn elements: a cursor move (`gui:space`) or a change of font ends one; images and frames stand alone. */
    fun elements(placed: List<PlacedGlyph>): List<DrawnElement> {
        val result = mutableListOf<DrawnElement>()
        var current: DrawnElement? = null
        for (glyph in placed) {
            val joins = current != null && current.font == glyph.font && isLine(glyph.font)
            when {
                glyph.font == GuiFonts.SPACE -> current = null
                joins -> current = current!!.copy(width = current.width + glyph.glyph.advance).also { result[result.lastIndex] = it }
                else -> current = DrawnElement(glyph.font, glyph.x, glyph.glyph.advance).also(result::add)
            }
        }
        return result
    }

    private fun isLine(font: Key) = font.value().startsWith("line/") || font == VanillaAlphabet.KEY

    /**
     * Where each layer of [scope] lands against where its author put it, tolerance 0: images, nine-patches and
     * viewport frames at their `x`; a text at its `x` plus the lead of its alignment over the width the CLIENT
     * draws. Empty when every layer is in place.
     */
    fun mismatches(scope: TitleScope, placed: List<PlacedGlyph>): List<String> {
        val problems = placed.filter { it.glyph is MissingGlyph }
            .map { "${scope.name}: U+%04X has no glyph in %s".format(it.codepoint, it.font.asString()) }.toMutableList()
        val drawn = elements(placed)
        val origin = originX(scope.containerType)
        scope.layers.forEachIndexed { index, layer ->
            val element = drawn.getOrNull(index)
            val type = layer.get("type").asString
            if (element == null || !kindMatches(type, element.font)) {
                problems += "${scope.name}: layer ${index + 1} ($type) is drawn as ${element?.font?.asString() ?: "nothing"}"
                return@forEachIndexed
            }
            val expected = layer.get("x").asInt - origin + if (type == "text") lead(layer, element.width) else 0
            val label = if (type == "text") "\"${layer.get("text").asString}\"" else layer.get("name").asString
            if (element.x != expected) {
                problems += "${scope.name}: $type $label at x=${element.x + origin}, author x=${expected + origin} (${element.x - expected} px)"
            }
            // The last glyph's advance holds 1 px of spacing; a placeholder is measured once resolved, not here.
            val ink = element.width - 1
            if (type == "text" && '%' !in layer.get("text").asString && ink > layer.get("width").asInt) {
                problems += "${scope.name}: text $label is $ink px wide, its box ${layer.get("width").asInt} px"
            }
            if (type == "text" && '%' !in layer.get("text").asString) {
                val left = element.x + origin
                frameInnersAround(scope, layer).filter { left < it.first || left + ink > it.second }.forEach {
                    problems += "${scope.name}: text $label spans x=$left..${left + ink}, past the inside of its nine-patch frame (x=${it.first}..${it.second})"
                }
            }
        }
        return problems
    }

    /** Horizontal inside (x range past the insets) of every nine-patch of [scope] whose box holds the box of [text]. */
    private fun frameInnersAround(scope: TitleScope, text: JsonObject): List<Pair<Int, Int>> =
        scope.layers.filter { it.get("type").asString == "ninepatch" && holds(it, text) }.map { frame ->
            val insets = frame.getAsJsonObject("ninePatchInsets")
            val x = frame.get("x").asInt
            (x + insets.get("left").asInt) to (x + frame.get("width").asInt - insets.get("right").asInt)
        }

    private fun holds(outer: JsonObject, inner: JsonObject): Boolean {
        fun edge(layer: JsonObject, name: String) = layer.get(name).asInt
        return edge(outer, "x") <= edge(inner, "x") && edge(inner, "x") + edge(inner, "width") <= edge(outer, "x") + edge(outer, "width") &&
            edge(outer, "y") <= edge(inner, "y") && edge(inner, "y") + edge(inner, "height") <= edge(outer, "y") + edge(outer, "height")
    }

    private fun kindMatches(type: String, font: Key) = when (type) {
        "text" -> font.value().startsWith("line/")
        "image", "ninepatch" -> font.value().startsWith("ascent_")
        "viewport" -> font.value().startsWith("viewport/")
        else -> false
    }

    private fun lead(layer: JsonObject, drawnWidth: Int): Int {
        val align = LineAlign.valueOf((layer.get("alignment")?.asString ?: "left").uppercase())
        return GuiLineSpec(0, align, layer.get("width").asInt, VanillaAlphabet.KEY).lead(drawnWidth)
    }
}
