package btcrenaud.gui.demo

import btcrenaud.gui.EngineLoggerStub
import btcrenaud.gui.editor.assets.GuiFontSet
import btcrenaud.gui.editor.assets.NinePatchAssetGenerator
import btcrenaud.gui.editor.assets.VanillaTheme
import btcrenaud.gui.editor.validation.MenuValidationService
import btcrenaud.gui.resourcepack.BitmapGlyphWidth
import btcrenaud.gui.resourcepack.font.GuiLineSpec
import btcrenaud.gui.resourcepack.font.VanillaAlphabet
import btcrenaud.gui.viewport.ViewportSpec
import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * What the shipped demo menus promise, checked without the generator that wrote them
 * (`tools/demo/build-demo-menus.mjs`): links, textures, compiled titles and viewports.
 */
class DemoPackContentTest {

    private val entries = DemoPackResources.load()

    /** The menus; the other entries (fact, storage, leaderboard) have no title, layout or link. */
    private val menus = entries.filter { it.get("type")?.asString == "open_gui" }
    private val ids = menus.map { it.get("id").asString }.toSet()

    private fun JsonObject.id() = get("id").asString

    /** Every object of [element], depth first. */
    private fun objects(element: JsonElement): Sequence<JsonObject> = sequence {
        when {
            element.isJsonObject -> {
                yield(element.asJsonObject)
                element.asJsonObject.entrySet().forEach { yieldAll(objects(it.value)) }
            }
            element.isJsonArray -> element.asJsonArray.forEach { yieldAll(objects(it)) }
        }
    }

    private fun commands(menu: JsonObject): List<String> = objects(menu)
        .mapNotNull { it.get("commands")?.takeIf(JsonElement::isJsonArray)?.asJsonArray }
        .flatMap { array -> array.map { it.asString } }
        .toList()

    /** The menu title and every view title. */
    private fun titles(menu: JsonObject): List<String> =
        listOf(menu.get("title").asString) +
            (menu.getAsJsonArray("views")?.map { it.asJsonObject.get("title").asString } ?: emptyList())

    private fun providers(menu: JsonObject): List<JsonObject> =
        menu.getAsJsonArray("_compiled_font_providers")?.map { it.asJsonObject } ?: emptyList()

    private fun ninePatchLayers(menu: JsonObject): List<JsonObject> =
        menu.get("_visual_layers")?.let { layers -> objects(layers).filter { it.get("type")?.asString == "ninepatch" }.toList() } ?: emptyList()

    private fun viewports(menu: JsonObject): List<JsonObject> =
        menu.getAsJsonArray(ViewportSpec.COMPILED_FIELD)?.map { it.asJsonObject } ?: emptyList()

    @Test
    fun `every gui open targets a shipped menu and every menu is reachable from the index`() {
        val links = menus.associate { menu ->
            menu.id() to commands(menu).filter { it.startsWith("gui:open ") }.map { it.removePrefix("gui:open ").trim() }
        }
        val dangling = links.flatMap { (from, targets) -> targets.filter { it !in ids }.map { "$from -> $it" } }
        assertEquals(emptyList(), dangling)

        val reached = mutableSetOf(DemoPackNames.INDEX_ENTRY)
        val queue = ArrayDeque(listOf(DemoPackNames.INDEX_ENTRY))
        while (queue.isNotEmpty()) {
            for (next in links[queue.removeFirst()].orEmpty()) if (reached.add(next)) queue += next
        }
        // A child menu reaches its template through baseMenuId as well.
        menus.mapNotNull { it.get("baseMenuId")?.asString?.takeIf(String::isNotBlank) }.forEach { reached += it }
        assertEquals(emptySet(), ids - reached)
    }

    @Test
    fun `every referenced texture is a texture of the Vanilla theme`() {
        val theme = VanillaTheme.NAMES.toSet()
        val missing = mutableListOf<String>()
        for (menu in menus) {
            for (provider in providers(menu)) {
                val file = provider.get("file").asString
                if (file.startsWith("gui/ninepatch/")) continue
                val name = file.removePrefix("minecraft:gui/").removeSuffix(".png")
                if (!file.startsWith("minecraft:gui/") || name !in theme) missing += "${menu.id()}: provider $file"
            }
            val sources = objects(menu).mapNotNull { it.get("src")?.asString ?: it.get("asset")?.asString }
            for (source in sources) {
                if (source.removePrefix("standalone:") !in theme) missing += "${menu.id()}: $source"
            }
        }
        assertEquals(emptyList(), missing)
    }

    @Test
    fun `every font provider is one the client accepts and every nine-patch glyph has its layer`() {
        val problems = mutableListOf<String>()
        for (menu in menus) {
            val keys = ninePatchLayers(menu).map(NinePatchAssetGenerator::key).toSet()
            for (provider in providers(menu)) {
                val file = provider.get("file").asString
                val char = compiled(provider).char
                GuiFontSet.rejectionOf(file, char, provider.get("ascent").asInt, provider.get("height").asInt)
                    ?.let { problems += "${menu.id()}: $file $it" }
                if (file.startsWith("gui/ninepatch/") && file.removePrefix("gui/ninepatch/").removeSuffix(".png") !in keys) {
                    problems += "${menu.id()}: $file has no nine-patch layer"
                }
            }
        }
        assertEquals(emptyList(), problems)
    }

    @Test
    fun `every compiled title brings the cursor back where the container expects it`() {
        val images = VanillaTheme.images()
        val wrong = mutableListOf<String>()
        for (menu in menus) {
            val advances = HashMap<Int, Int>()
            val widths = ninePatchLayers(menu).associate { NinePatchAssetGenerator.key(it) to it.get("width").asInt }
            for (provider in providers(menu)) {
                val glyph = compiled(provider)
                val file = provider.get("file").asString
                advances[glyph.char.codePointAt(0)] = if (file.startsWith("gui/ninepatch/")) {
                    widths.getValue(file.removePrefix("gui/ninepatch/").removeSuffix(".png")) + 1
                } else {
                    val image = images.getValue(file.removePrefix("minecraft:gui/").removeSuffix(".png"))
                    BitmapGlyphWidth.metrics(image, 1, 1, glyph.height).advance
                }
            }
            val expected = CENTERED_END[menu.get("containerType")?.asString] ?: 0
            for (title in titles(menu)) {
                if (!COMPILED.containsMatchIn(title)) continue
                var cursor = 0
                for (token in TOKEN.findAll(title)) {
                    val (shift, glyph) = token.destructured
                    cursor += if (shift.isNotEmpty()) shift.toInt() else advances[glyph.codePointAt(0)] ?: error("${menu.id()}: glyph without provider")
                }
                if (cursor != expected) wrong += "${menu.id()}: ends at $cursor, expected $expected"
            }
        }
        assertEquals(emptyList(), wrong)
    }

    @Test
    fun `every title line uses the vanilla alphabet below its highest ascent`() {
        val highest = GuiFontSet.maxLineAscent(VanillaAlphabet.alphabet.providers)!!
        val lines = menus.flatMap { menu -> titles(menu).flatMap { title -> GuiLineSpec.scan(title).map { menu.id() to it } } }
        assertTrue(lines.isNotEmpty())
        val wrong = lines.filter { (_, line) -> line.second == null || line.second!!.alphabet != VanillaAlphabet.KEY || line.second!!.ascent > highest }
        assertEquals(emptyList(), wrong.map { (id, line) -> "$id: ${line.first}" })
    }

    @Test
    fun `every viewport parses, keeps the editor key and is shown by a title`() {
        val problems = mutableListOf<String>()
        var count = 0
        for (menu in menus) {
            val shown = titles(menu).flatMap { title -> VIEWPORT.findAll(title).map { it.groupValues[1] } }.toSet()
            val compiled = viewports(menu)
            for (viewport in compiled) {
                count++
                val parsed = ViewportSpec.parse(viewport)
                if (parsed !is ViewportSpec.Parsed.Valid) problems += "${menu.id()}: $parsed"
                val spec = viewport.deepCopy().apply { remove("key") }
                val key = "%08x".format(fnv1a(Gson().toJson(spec)))
                if (key != viewport.get("key").asString) problems += "${menu.id()}: key ${viewport.get("key").asString}, content gives $key"
            }
            (shown - compiled.map { it.get("key").asString }.toSet()).forEach { problems += "${menu.id()}: <gui_viewport:$it> not compiled" }
        }
        assertTrue(count > 0)
        assertEquals(emptyList(), problems)
    }

    @Test
    fun `view titles differ in their text, not only in their fonts`() {
        // F7: the game does not resend a title whose legacy text is unchanged.
        val clashes = menus.flatMap { menu ->
            val texts = menu.getAsJsonArray("views")
                ?.map { it.asJsonObject.get("title").asString.replace(FONT_TAG, "").replace(LINE_ASCENT, "<gui_line:") } ?: emptyList()
            texts.groupBy { it }.filterValues { it.size > 1 }.keys.map { "${menu.id()}: $it" }
        }
        assertEquals(emptyList(), clashes)
    }

    @Test
    fun `no shipped menu raises a title warning`() {
        EngineLoggerStub.install()
        val byId = entries.associateBy { it.id() }
        val warnings = menus.flatMap { menu ->
            MenuValidationService.validate(menu, byId::get).issues
                .filter { it.code.startsWith("title.") }
                .map { "${menu.id()}: ${it.code} ${it.message}" }
        }
        assertEquals(emptyList(), warnings)
    }

    @Test
    fun `no shipped menu raises a text contrast warning on the Vanilla theme textures`() {
        EngineLoggerStub.install()
        val byId = entries.associateBy { it.id() }
        val textures = VanillaTheme.images().mapValues { (_, image) ->
            ByteArrayOutputStream().use { out -> ImageIO.write(image, "PNG", out); out.toByteArray() }
        }
        val previous = MenuValidationService.textureLoader
        MenuValidationService.textureLoader = { id -> textures[id.removePrefix("standalone:")] }
        try {
            val warnings = menus.flatMap { menu ->
                MenuValidationService.validate(menu, byId::get).issues
                    .filter { it.code == "text.contrast.low" }
                    .map { "${menu.id()}: ${it.message}" }
            }
            assertEquals(emptyList(), warnings)
        } finally {
            MenuValidationService.textureLoader = previous
        }
    }

    /** [provider] read the way the pack reads it (escaped character decoded). */
    private fun compiled(provider: JsonObject): GuiFontSet.CompiledProvider =
        GuiFontSet.compiledOf(JsonObject().apply { add("_compiled_font_providers", JsonArray().apply { add(provider) }) }).single()

    private fun fnv1a(value: String): Long {
        var hash = 0x811c9dc5L
        for (byte in value.toByteArray(Charsets.UTF_8)) hash = ((hash xor (byte.toLong() and 0xffL)) * 0x01000193L) and 0xffffffffL
        return hash
    }

    private companion object {
        /** Where a centered title must end: `widthPx - titleCenterStartX` (web/src/model/container.ts). */
        val CENTERED_END = mapOf("DISPENSER" to 176, "FURNACE" to 176, "BREWING_STAND" to 176, "MERCHANT" to 227)
        val COMPILED = Regex("<font:gui:ascent_|<gui_line:|<gui_viewport:")
        val TOKEN = Regex("<shift:(-?\\d+)>|<font:gui:ascent_(?:neg)?\\d+>([^<]+)</font>")
        val VIEWPORT = Regex("<gui_viewport:([0-9a-f]{8})>")
        val FONT_TAG = Regex("<font:[^>]*>|</font>")
        val LINE_ASCENT = Regex("<gui_line:-?\\d+:")
    }
}
