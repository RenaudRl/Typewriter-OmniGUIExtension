package btcrenaud.gui.editor.web

import btcrenaud.gui.EngineLoggerStub
import btcrenaud.gui.editor.api.EntrySchemaRegistry
import btcrenaud.gui.editor.assets.CustomAssetStore
import btcrenaud.gui.resourcepack.AssetInfo
import btcrenaud.gui.resourcepack.GlyphInfo
import btcrenaud.gui.resourcepack.ResourcePackProvider
import btcrenaud.gui.resourcepack.ResourcePackRegistry
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.typewritermc.engine.paper.entry.StagingManager
import com.typewritermc.engine.paper.entry.StagingState
import kotlinx.coroutines.CompletableDeferred
import java.nio.file.Files
import java.nio.file.Path
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/** A [StagingManager] in memory that records what is called and how many calls overlap. */
internal class FakeStaging : StagingManager {
    private val store = ConcurrentHashMap<String, JsonObject>()
    val calls: MutableList<String> = Collections.synchronizedList(mutableListOf())

    /** Largest number of staging calls that were running at the same time. */
    val maxConcurrent = AtomicInteger()
    private val running = AtomicInteger()

    val publishStarted = CompletableDeferred<Unit>()
    var publishBody: suspend () -> Result<String> = { Result.success("published") }

    @Volatile
    override var stagingState: StagingState = StagingState.STAGING
    override val pages: Map<String, JsonObject> get() = store

    fun page(id: String, vararg entries: JsonObject) {
        store[id] = JsonObject().apply {
            addProperty("id", id)
            add("entries", JsonArray().apply { entries.forEach(::add) })
        }
    }

    private fun entriesOf(pageId: String): JsonArray =
        store[pageId]?.getAsJsonArray("entries") ?: throw IllegalArgumentException("no page $pageId")

    private fun <T> tracked(name: String, body: () -> T): T {
        maxConcurrent.updateAndGet { maxOf(it, running.incrementAndGet()) }
        calls += "$name-start"
        try {
            Thread.sleep(10) // long enough for an overlapping call to show
            return body()
        } finally {
            calls += "$name-end"
            running.decrementAndGet()
        }
    }

    /** Runs after every created entry: how a test makes a publication start in the middle of a write. */
    var afterCreate: () -> Unit = {}

    override fun createEntry(pageId: String, data: JsonObject): Result<String> = tracked("create") {
        entriesOf(pageId).add(data.deepCopy())
        afterCreate()
        Result.success("created")
    }

    override fun updateEntry(pageId: String, data: JsonObject): Result<String> = tracked("update") {
        val entries = entriesOf(pageId)
        val id = data.get("id").asString
        val index = entries.indexOfFirst { it.asJsonObject.get("id")?.asString == id }
        if (index < 0) return@tracked Result.failure(IllegalArgumentException("no entry $id"))
        entries.set(index, data.deepCopy())
        Result.success("updated")
    }

    override fun deleteEntry(pageId: String, entryId: String): Result<String> = tracked("delete") {
        val entries = entriesOf(pageId)
        val index = entries.indexOfFirst { it.asJsonObject.get("id")?.asString == entryId }
        if (index < 0) Result.failure(IllegalArgumentException("no entry $entryId")) else { entries.remove(index); Result.success("deleted") }
    }

    override suspend fun publish(): Result<String> {
        maxConcurrent.updateAndGet { maxOf(it, running.incrementAndGet()) }
        calls += "publish-start"
        publishStarted.complete(Unit)
        try {
            return publishBody()
        } finally {
            calls += "publish-end"
            running.decrementAndGet()
        }
    }

    fun entry(pageId: String, entryId: String): JsonObject? =
        entriesOf(pageId).map { it.asJsonObject }.firstOrNull { it.get("id")?.asString == entryId }

    override fun loadState() = error("not used")
    override fun unload() = error("not used")
    override fun createPage(data: JsonObject): Result<String> {
        calls += "createPage"
        store[data.get("id").asString] = data.deepCopy()
        return Result.success("created")
    }
    override fun renamePage(pageId: String, newName: String): Result<String> = error("not used")
    override fun changePageValue(pageId: String, path: String, value: JsonElement): Result<String> = error("not used")
    override fun deletePage(pageId: String): Result<String> = error("not used")
    override fun moveEntry(entryId: String, fromPageId: String, toPageId: String): Result<String> = error("not used")
    override fun updateEntryField(pageId: String, entryId: String, path: String, value: JsonElement): Result<String> = error("not used")
    override fun reorderEntry(pageId: String, entryId: String, newIndex: Int): Result<String> = error("not used")
    override fun findEntryPage(entryId: String): Result<String> = error("not used")
    override fun shutdown() = error("not used")
}

/** A pack provider with one glyph, one asset and one texture. */
internal class FakeProvider(
    override val providerId: String = "fake",
    private val available: Boolean = true,
    private val textures: MutableMap<String, ByteArray> = mutableMapOf(),
) : ResourcePackProvider {
    override val displayName = "Fake pack"
    override val priority = 50
    val textureLookups = AtomicInteger()

    override fun isAvailable() = available
    override fun getGlyphs() = listOf(GlyphInfo("fake:gui/icon", "icon", "fake:gui/icon.png", 'A', 8, 9, advance = 9))
    override fun getGlyphTexture(glyphId: String): ByteArray? = textures[glyphId].also { textureLookups.incrementAndGet() }
    override fun getGlyphWidths() = mapOf(65 to 5)
    override fun getAssets() = listOf(AssetInfo("fake:gui/icon", "icon", "fake:gui/icon.png", "A"))
}

internal class FakeInGame : InGameTest {
    val opened = Collections.synchronizedList(mutableListOf<Pair<String, String>>())

    /** When set, `openMenu` throws it: how a test makes a handler fail. */
    @Volatile
    var failure: Throwable? = null
    override suspend fun listOnlinePlayers() = """{"success":true,"players":[{"uuid":"u1","name":"Alex"}]}"""
    override suspend fun openMenu(entryId: String, playerId: String): String {
        failure?.let { throw it }
        opened += entryId to playerId
        return """{"success":true,"entryId":"$entryId"}"""
    }
}

/** The editor's services over fakes, no Bukkit and no Typewriter: what [EditorHost] and the dispatcher tests use. */
internal class EditorFixture(
    val staging: FakeStaging = FakeStaging(),
    val provider: FakeProvider = FakeProvider(),
    val assetsDir: Path = Files.createTempDirectory("omnigui-assets"),
    val inGame: FakeInGame = FakeInGame(),
    lockTimeoutMillis: Long = EntryBridgeService.LOCK_TIMEOUT_MILLIS,
    icons: TypewriterIcons = TypewriterIcons.absent(),
    packItems: PackItemIcons = PackItemIcons.absent(),
    vanilla: VanillaOverrides = VanillaOverrides.absent(),
) {
    init {
        EngineLoggerStub.install()
    }

    val registry = ResourcePackRegistry().apply { register(provider) }
    val pack = PackView(registry, GlobalThread.Inline)
    val customAssets = CustomAssetStore(assetsDir)
    val hub = EditorSessionHub()
    val schemas = EntrySchemaRegistry { extensions }
    val bridge = EntryBridgeService(
        staging = { staging },
        schemas = schemas,
        beforePublish = {},
        validator = { entry, _ -> validation(entry) },
        lockTimeoutMillis = lockTimeoutMillis,
    )
    val assets = EditorAssetBridgeService(customAssets) { emptyList() }
    val vocabulary = EditorVocabularyService(GlobalThread.Inline) { """{"success":true,"materials":["STONE"]}""" }
    /** Every audit line written, socket and upload alike (the upload's store also logs here). */
    val audits: MutableList<String> = Collections.synchronizedList(mutableListOf())

    /** What the permission check answers for any bound player; a test flips it to revoke the editor. */
    @Volatile
    var access: EditorAccess.Verdict = EditorAccess.Verdict.GRANTED
    /** How many permission checks the host actually made. */
    val accessChecks = java.util.concurrent.atomic.AtomicInteger()
    val dispatcher = EditorRequestDispatcher(pack, bridge, assets, vocabulary, inGame, hub, audit = { audits += it }, vanilla = vanilla)
    val api = EditorApi(dispatcher, hub, assets, pack, log = { audits += it }, access = object : EditorAccess {
        override suspend fun check(playerId: java.util.UUID): EditorAccess.Verdict {
            accessChecks.incrementAndGet()
            return access
        }
    }, icons = icons, packItems = packItems, vanilla = vanilla)

    /**
     * What the engine's `extensionJson` would hold: OmniGUI's `open_gui`, a fact, an extension menu that declares the
     * layout contract in its blueprint (`shop_menu`), and a console command whose blueprint does not.
     */
    val extensions: JsonArray = JsonParser.parseString(
        """[{"entries":[
            {"id":"open_gui","name":"Open GUI","className":"OpenGuiActionEntry","tags":["gui","gui_menu"],"dataBlueprint":{"kind":"object"},
             "contextKeys":[{"name":"gui_page"},{"name":"gui_page"},{"name":"gui_slot"}]},
            {"id":"fact_x","name":"Fact X","extension":"X"}]},
           {"entries":[
            {"id":"shop_menu","name":"Shop menu","dataBlueprint":{"kind":"object","fields":{
              "layoutPool":{"kind":"list","type":{"kind":"algebraic","cases":{}}},
              "mainLayoutId":{"kind":"primitive","type":"string"}}}},
            {"id":"console_run_command","name":"Console command","dataBlueprint":{"kind":"object","fields":{
              "command":{"kind":"primitive","type":"string"}}}}]}]""",
    ).asJsonArray

    /** Entries whose title says "bad" fail the validation: how a test provokes the `validation` answer. */
    var validation: (JsonObject) -> btcrenaud.gui.editor.validation.MenuValidationService.Result = { entry ->
        val bad = entry.get("title")?.takeIf { it.isJsonPrimitive }?.asString == "bad"
        btcrenaud.gui.editor.validation.MenuValidationService.Result(
            if (bad) listOf(
                btcrenaud.gui.editor.validation.MenuValidationService.Issue(
                    btcrenaud.gui.editor.validation.MenuValidationService.Severity.ERROR, "test.bad", "title is bad",
                ),
            ) else emptyList(),
        )
    }

    /** A page `main` with a menu, a template, and a plain entry. */
    fun seed() {
        staging.page(
            "main",
            menu("m1", title = "first"),
            menu("base", title = "chassis"),
            JsonObject().apply { addProperty("id", "fact1"); addProperty("name", "Fact"); addProperty("type", "fact") },
        )
    }

    fun menu(id: String, title: String = "t", extra: JsonObject.() -> Unit = {}) = JsonObject().apply {
        addProperty("id", id)
        addProperty("name", "Menu $id")
        addProperty("type", "open_gui")
        addProperty("title", title)
        addProperty("guiType", "HOPPER")
        extra()
    }

    /** One request through the dispatcher for [caller] (a token session by default); the reply envelope. */
    fun ask(type: String, payload: String = "{}", id: String = "r1", caller: EditorCaller = EditorCaller.TOKEN): JsonObject =
        kotlinx.coroutines.runBlocking {
            JsonParser.parseString(dispatcher.dispatch("""{"id":"$id","type":"$type","payload":$payload}""", caller)).asJsonObject
        }

    companion object {
        /** The player a bound session acts for in the tests. */
        val PLAYER: java.util.UUID = java.util.UUID.fromString("00000000-0000-0000-0000-0000000000a1")
        val BOUND = EditorCaller(PLAYER)
    }
}
