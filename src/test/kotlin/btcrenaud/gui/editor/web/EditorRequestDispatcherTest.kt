package btcrenaud.gui.editor.web

import btcrenaud.gui.resourcepack.reader.PackFiles
import btcrenaud.gui.resourcepack.reader.PackTestFixtures
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * One test per request type the editor sends, then what a hostile or broken client sends. Everything runs over fakes:
 * no server, no Typewriter, no socket (the host tests cover the wire).
 */
class EditorRequestDispatcherTest {

    private val f = EditorFixture().also { it.seed() }

    private fun JsonObject.data(): JsonObject = getAsJsonObject("data")
    private fun JsonObject.ok(): Boolean = get("ok").asBoolean
    private fun pngBytes(width: Int = 2, height: Int = 2): ByteArray = ByteArrayOutputStream().also {
        ImageIO.write(BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB), "png", it)
    }.toByteArray()

    private fun entryIds(json: JsonObject): List<String> =
        json.data().getAsJsonArray("data").flatMap { page -> page.asJsonObject.getAsJsonArray("entries").map { it.asJsonObject.get("entryId").asString } }

    // --- Assets ---------------------------------------------------------------------------------------------------

    @Test
    fun `fetchGuiAssets lists the pack assets with a preview url, the alphabets and the text style`() {
        f.customAssets.store("pic", pngBytes())

        val reply = f.ask("fetchGuiAssets")

        assertTrue(reply.ok())
        val assets = reply.data().getAsJsonArray("assets").map { it.asJsonObject }
        val glyph = assets.single { it.get("id").asString == "fake:gui/icon" }
        assertEquals("/textures?id=fake%3Agui%2Ficon", glyph.get("previewUrl").asString)
        assertEquals(8, glyph.get("width").asInt)
        val custom = assets.single { it.get("id").asString == "standalone:custom/pic" }
        assertEquals("/assets/custom/pic", custom.get("previewUrl").asString)
        assertTrue(custom.get("custom").asBoolean)
        assertEquals(5, reply.data().getAsJsonObject("glyphWidths").get("65").asInt)
        assertTrue(reply.data().has("textAlphabets"))
        assertTrue(reply.data().getAsJsonObject("textStyle").get("color").asString.matches(Regex("#[0-9A-F]{6}")))
    }

    @Test
    fun `fetchGlyphWidths answers the code point to width map`() {
        assertEquals(5, f.ask("fetchGlyphWidths").data().get("65").asInt)
    }

    @Test
    fun `fetchStatus lists the providers`() {
        val data = f.ask("fetchStatus").data()
        assertEquals("ok", data.get("status").asString)
        assertEquals("fake", data.getAsJsonArray("providers").single().asJsonObject.get("id").asString)
        assertEquals(1, data.get("glyphCount").asInt)
    }

    @Test
    fun `deleteAsset removes a custom image and refuses a name that is not one`() {
        f.customAssets.store("pic", pngBytes())

        assertTrue(f.ask("deleteAsset", """{"name":"pic"}""").data().get("success").asBoolean)
        assertNull(f.customAssets.getAsset("pic"))
        assertFalse(f.ask("deleteAsset", """{"name":"../pic"}""").data().get("success").asBoolean)
        assertFalse(f.ask("deleteAsset", "{}").data().get("success").asBoolean)
    }

    // --- Menu CRUD ------------------------------------------------------------------------------------------------

    @Test
    fun `fetchMenuList answers the menus of every page in the shape of the front`() {
        val reply = f.ask("fetchMenuList")

        assertTrue(reply.data().get("success").asBoolean)
        assertEquals(listOf("m1", "base"), entryIds(reply))
        val first = reply.data().getAsJsonArray("data").single().asJsonObject.getAsJsonArray("entries")[0].asJsonObject
        assertEquals("main", first.get("pageId").asString)
        assertEquals("HOPPER", first.get("containerType").asString)
    }

    @Test
    fun `fetchMenuList drops its cache when a writer outside the bridge (the demo) marks the staging as written`() {
        assertEquals(listOf("m1", "base"), entryIds(f.ask("fetchMenuList")))
        f.staging.createEntry("main", f.menu("demo_written"))

        assertEquals(listOf("m1", "base"), entryIds(f.ask("fetchMenuList")), "the page cache still holds within its lifetime")
        btcrenaud.gui.demo.StagingLock.markWritten()

        assertEquals(listOf("m1", "base", "demo_written"), entryIds(f.ask("fetchMenuList")))
    }

    @Test
    fun `createMenu writes the entry and echoes its id`() {
        val reply = f.ask("createMenu", """{"pageId":"main","menuData":{"id":"m2","type":"open_gui","name":"M2","title":"two"}}""")

        assertEquals("m2", reply.data().get("entryId").asString)
        assertNotNull(f.staging.entry("main", "m2"))
    }

    @Test
    fun `updateMenu replaces the entry and refuses an invalid one without writing it`() {
        val good = f.ask("updateMenu", """{"pageId":"main","menuData":{"id":"m1","type":"open_gui","title":"changed"}}""")
        assertTrue(good.data().get("success").asBoolean)
        assertEquals("changed", f.staging.entry("main", "m1")!!.get("title").asString)

        val bad = f.ask("updateMenu", """{"pageId":"main","menuData":{"id":"m1","type":"open_gui","title":"bad"}}""")
        assertEquals("validation", bad.data().get("error").asString)
        assertTrue(bad.data().getAsJsonObject("validation").getAsJsonArray("errors").size() == 1)
        assertEquals("changed", f.staging.entry("main", "m1")!!.get("title").asString)
    }

    @Test
    fun `patchMenu applies a delta, and a stale test names the conflicting path without writing`() {
        val applied = f.ask(
            "patchMenu",
            """{"pageId":"main","entryId":"m1","patch":[{"op":"test","path":"/title","value":"first"},{"op":"replace","path":"/title","value":"patched"}]}""",
        )
        assertTrue(applied.data().get("success").asBoolean)
        assertEquals("patched", f.staging.entry("main", "m1")!!.get("title").asString)

        val stale = f.ask(
            "patchMenu",
            """{"pageId":"main","entryId":"m1","patch":[{"op":"test","path":"/title","value":"first"},{"op":"replace","path":"/title","value":"lost"}]}""",
        )
        assertEquals("conflict", stale.data().get("error").asString)
        assertEquals("/title", stale.data().getAsJsonArray("conflicts")[0].asString)
        assertEquals("patched", f.staging.entry("main", "m1")!!.get("title").asString)
    }

    @Test
    fun `deleteMenu removes the entry`() {
        assertTrue(f.ask("deleteMenu", """{"pageId":"main","entryId":"m1"}""").data().get("success").asBoolean)
        assertNull(f.staging.entry("main", "m1"))
    }

    // --- Entry types ----------------------------------------------------------------------------------------------

    @Test
    fun `fetchEntryTypes lists the types of the menus`() {
        val types = f.ask("fetchEntryTypes").data().getAsJsonArray("data").map { it.asJsonObject.get("type").asString }
        assertEquals(listOf("open_gui"), types)
    }

    @Test
    fun `fetchEntrySchemas answers every blueprint, or the one of a type`() {
        assertEquals(4, f.ask("fetchEntrySchemas").data().getAsJsonArray("schemas").size())
        val one = f.ask("fetchEntrySchemas", """{"type":"ext:open_gui"}""").data().getAsJsonArray("schemas")
        assertEquals("open_gui", one.single().asJsonObject.get("id").asString)
    }

    @Test
    fun `fetchEntriesByType answers the entries of that type`() {
        val found = f.ask("fetchEntriesByType", """{"type":"open_gui"}""").data().getAsJsonArray("data")
        assertEquals(setOf("m1", "base"), found.map { it.asJsonObject.get("id").asString }.toSet())
        assertFalse(f.ask("fetchEntriesByType", "{}").data().get("success").asBoolean)
    }

    @Test
    fun `fetchAllEntries lists every staged entry and narrows by type fragment`() {
        assertEquals(3, f.ask("fetchAllEntries").data().getAsJsonArray("data").size())
        val facts = f.ask("fetchAllEntries", """{"filterContains":["fact"]}""").data().getAsJsonArray("data")
        assertEquals("fact1", facts.single().asJsonObject.get("id").asString)
    }

    @Test
    fun `fetchVocabulary answers the closed sets, built once`() {
        var built = 0
        val vocabulary = EditorVocabularyService(GlobalThread.Inline) { built++; """{"success":true,"materials":["STONE"]}""" }
        runBlocking {
            assertEquals("""{"success":true,"materials":["STONE"]}""", vocabulary.handleFetchVocabulary())
            vocabulary.handleFetchVocabulary()
        }
        assertEquals(1, built)
        assertEquals("STONE", f.ask("fetchVocabulary").data().getAsJsonArray("materials")[0].asString)
    }

    @Test
    fun `a request whose server hop times out is answered as an error, the socket is not torn down`() {
        // withTimeout throws a CancellationException: rethrown, it ended the socket handler without a close frame
        // (browser code 1006), and every request in flight with it.
        val timingOut = object : GlobalThread {
            override suspend fun <T> run(block: () -> T): T = withTimeout(1) { delay(10_000); block() }
        }
        val vocabulary = EditorVocabularyService(timingOut) { """{"success":true}""" }
        val dispatcher = EditorRequestDispatcher(f.pack, f.bridge, f.assets, vocabulary, f.inGame, f.hub, audit = {})

        val reply = runBlocking {
            JsonParser.parseString(dispatcher.dispatch("""{"id":"r1","type":"fetchVocabulary","payload":{}}""", EditorCaller.TOKEN)).asJsonObject
        }

        assertFalse(reply.ok())
        assertEquals("r1", reply.get("id").asString)
    }

    // --- States and the unified model -----------------------------------------------------------------------------

    @Test
    fun `fetchMenuStates answers the states of a menu`() {
        f.staging.page("states", f.menu("m3") { add("_gui_states", JsonParser.parseString("""{"open":{"x":1}}""")) })

        val reply = f.ask("fetchMenuStates", """{"entryId":"m3"}""")

        assertEquals(1, reply.data().getAsJsonObject("states").getAsJsonObject("open").get("x").asInt)
        assertFalse(f.ask("fetchMenuStates", """{"entryId":"nope"}""").data().get("success").asBoolean)
    }

    @Test
    fun `fetchMenu answers the entry, its template chain and its validation`() {
        f.staging.page("tpl", f.menu("shell", title = "shell"), f.menu("child") { addProperty("baseMenuId", "shell") })

        val data = f.ask("fetchMenu", """{"pageId":"tpl","entryId":"child"}""").data()

        assertTrue(data.get("success").asBoolean)
        assertEquals("child", data.getAsJsonObject("entry").get("id").asString)
        assertEquals("shell", data.getAsJsonArray("templates").single().asJsonObject.get("entryId").asString)
        assertEquals(0, data.getAsJsonObject("validation").getAsJsonArray("errors").size())
        assertFalse(data.get("needsMigration").asBoolean)
    }

    @Test
    fun `fetchMenu writes nothing to staging, even for a menu without editor ids`() {
        val pool = """[{"case":"simple","value":{"items":[{"x":0}]}}]"""
        f.staging.page("pool", f.menu("legacy") { add("layoutPool", JsonParser.parseString(pool)) })

        val data = f.ask("fetchMenu", """{"pageId":"pool","entryId":"legacy"}""", caller = EditorFixture.BOUND).data()

        assertEquals(JsonParser.parseString(pool), f.staging.entry("pool", "legacy")!!.get("layoutPool"), "a read leaves the staging as it was")
        assertEquals(JsonParser.parseString(pool), data.getAsJsonObject("entry").get("layoutPool"), "the editor gets the entry as it is staged")
        assertEquals("missingIds", data.get("migrationReason").asString)
        assertFalse(data.has("editorIdsWritten"))
        assertTrue(f.audits.isEmpty(), "a read is not audited")
    }

    @Test
    fun `migrateMenu backfills the ids and removes the ghost slots that match a real item`() {
        f.staging.page(
            "legacy",
            f.menu("old") {
                add("layoutPool", JsonParser.parseString("""[{"case":"simple","value":{"items":[{"x":1,"y":0}]}}]"""))
                add("_visual_layers", JsonParser.parseString("""[{"id":"g1","type":"slot","slotData":{"slot":1}},{"id":"g2","type":"slot","slotData":{"slot":5}}]"""))
            },
        )

        val data = f.ask("migrateMenu", """{"pageId":"legacy","entryId":"old"}""").data()

        assertTrue(data.get("success").asBoolean)
        assertEquals(1, data.get("removed").asInt)
        assertEquals("g2", data.getAsJsonArray("orphans").single().asJsonObject.get("layerId").asString)
        assertEquals(2, data.get("backfilled").asInt)
    }

    @Test
    fun `fetchButtonTypes answers the contributions for a menu`() {
        val data = f.ask("fetchButtonTypes", """{"pageId":"main","entryId":"m1"}""").data()
        assertTrue(data.get("success").asBoolean)
        assertTrue(data.get("contributions").isJsonArray)
    }

    @Test
    fun `fetchVanillaOverrides answers that nothing is repainted`() {
        val data = f.ask("fetchVanillaOverrides").data()
        assertTrue(data.get("success").asBoolean)
        assertEquals(0, data.getAsJsonObject("overrides").size())
    }

    @Test
    fun `fetchVanillaOverrides answers the textures the pack replaces, in the envelope the front reads`() {
        val png = PackTestFixtures.png()
        val pack = object : PackFiles {
            override fun read(relative: String, maxBytes: Int): ByteArray? =
                png.takeIf { relative == "assets/minecraft/textures/gui/container/hopper.png" }
        }
        val replaced = EditorFixture(vanilla = VanillaOverrides(listOf(VanillaOverrides.Source("Pack") { pack })))

        val reply = replaced.ask("fetchVanillaOverrides")

        assertTrue(reply.get("ok").asBoolean)
        assertEquals("""{"overrides":{"hopper.png":"gui/container/hopper"},"success":true}""", reply.get("data").toString())
    }

    // --- Test on a real player ------------------------------------------------------------------------------------

    @Test
    fun `fetchOnlinePlayers answers the players`() {
        assertEquals("Alex", f.ask("fetchOnlinePlayers").data().getAsJsonArray("players")[0].asJsonObject.get("name").asString)
    }

    @Test
    fun `testMenuInGame opens the menu on the session's own player, and on nobody else`() {
        val ok = f.ask("testMenuInGame", """{"entryId":"m1"}""", caller = EditorFixture.BOUND)

        assertTrue(ok.data().get("success").asBoolean)
        assertEquals(listOf("m1" to EditorFixture.PLAYER.toString()), f.inGame.opened.toList())
        val other = f.ask("testMenuInGame", """{"entryId":"m1","playerId":"00000000-0000-0000-0000-0000000000b2"}""", caller = EditorFixture.BOUND)
        assertEquals("not_session_owner", other.data().get("error").asString)
        val token = f.ask("testMenuInGame", """{"entryId":"m1","playerId":"${EditorFixture.PLAYER}"}""")
        assertEquals("not_session_owner", token.data().get("error").asString)
        assertEquals("missingEntry", f.ask("testMenuInGame", "{}", caller = EditorFixture.BOUND).data().get("error").asString)
        assertEquals(1, f.inGame.opened.size)
    }

    @Test
    fun `every write and every test leaves one audit line naming the entry and who asked, never a read`() {
        f.ask("fetchMenuList")
        f.ask("updateMenu", """{"pageId":"main","menuData":{"id":"m1","type":"open_gui","title":"changed"}}""", caller = EditorFixture.BOUND)
        f.ask("deleteMenu", """{"pageId":"main","entryId":"fact1"}""")
        f.ask("testMenuInGame", """{"entryId":"m1"}""")
        f.ask("createMenu", """{"pageId":"main","menuData":{"id":"x\ny","type":"open_gui"}}""")

        assertEquals(
            listOf(
                "Editor audit: updateMenu entry=m1 by=${EditorFixture.PLAYER} result=ok",
                "Editor audit: deleteMenu entry=fact1 by=token result=refused",
                "Editor audit: testMenuInGame entry=m1 by=token result=refused",
                // The line break the client put in the id is gone: no forged line.
                "Editor audit: createMenu entry=xy by=token result=refused",
            ),
            f.audits.toList(),
        )
    }

    // --- Publish --------------------------------------------------------------------------------------------------

    @Test
    fun `publish answers the result of the publish, after the state cache was dropped`() {
        var dropped = 0
        val bridge = EntryBridgeService(staging = { f.staging }, schemas = f.schemas, beforePublish = { dropped++ }, validator = { _, _ -> error("unused") })
        val dispatcher = EditorRequestDispatcher(f.pack, bridge, f.assets, f.vocabulary, f.inGame, f.hub)

        val reply = JsonParser.parseString(runBlocking { dispatcher.dispatch("""{"id":"p","type":"publish"}""") }).asJsonObject

        assertTrue(reply.data().get("success").asBoolean)
        assertFalse(reply.data().has("reloading"))
        assertEquals(1, dropped)
        assertEquals(listOf("publish-start", "publish-end"), f.staging.calls.toList())
    }

    @Test
    fun `a publish whose host is stopping answers reloading BEFORE the publish ends, and the stop waits for the reply to be written`() {
        val release = CompletableDeferred<Unit>()
        f.staging.publishBody = { release.await(); Result.success("done") }
        val sent = CompletableDeferred<String>()
        val writing = CompletableDeferred<Unit>()
        val stopReturned = java.util.concurrent.atomic.AtomicLong()
        val started = System.nanoTime()

        runBlocking {
            val request = launch(Dispatchers.IO) {
                f.dispatcher.handle("""{"id":"p","type":"publish"}""", EditorCaller.TOKEN) { reply ->
                    sent.complete(reply)
                    writing.await() // the socket takes its time to write
                }
            }
            f.staging.publishStarted.await()
            val stop = launch(Dispatchers.IO) {
                f.dispatcher.gate.announceAndAwaitDelivery(5_000)
                stopReturned.set(System.nanoTime())
            }

            val reply = JsonParser.parseString(withTimeout(5_000) { sent.await() }).asJsonObject
            assertTrue(reply.data().get("reloading").asBoolean)
            assertFalse("publish-end" in f.staging.calls, "the reply went out while the publish still runs")
            delay(100)
            assertEquals(0L, stopReturned.get(), "the stop waits until the reply was written")

            writing.complete(Unit)
            withTimeout(5_000) { stop.join() }
            assertTrue((stopReturned.get() - started) / 1_000_000 < 4_000, "released by the delivery, not by the timeout")
            request.join()
            release.complete(Unit)
        }
    }

    @Test
    fun `two clients publishing at once get one publish each, never two at the same time`() {
        runBlocking {
            val replies = (1..2).map { n -> async(Dispatchers.IO) { f.ask("publish", id = "p$n") } }.awaitAll()
            assertTrue(replies.all { it.data().get("success").asBoolean })
        }
        assertEquals(1, f.staging.maxConcurrent.get())
    }

    // --- Serialization of the staging -----------------------------------------------------------------------------

    @Test
    fun `an updateMenu during a publish waits for it, the staging is never used by two requests at once`() {
        val release = CompletableDeferred<Unit>()
        f.staging.publishBody = { release.await(); Result.success("done") }

        runBlocking {
            val publish = async(Dispatchers.IO) { f.ask("publish") }
            f.staging.publishStarted.await()
            val update = async(Dispatchers.IO) {
                f.ask("updateMenu", """{"pageId":"main","menuData":{"id":"m1","type":"open_gui","title":"late"}}""")
            }
            delay(300)
            assertFalse("update-start" in f.staging.calls, "the update waits for the publish: ${f.staging.calls}")

            release.complete(Unit)
            assertTrue(publish.await().data().get("success").asBoolean)
            assertTrue(update.await().data().get("success").asBoolean)
        }

        assertEquals(1, f.staging.maxConcurrent.get())
        assertEquals(listOf("publish-start", "publish-end", "update-start", "update-end"), f.staging.calls.toList())
    }

    @Test
    fun `many concurrent writes never overlap in the staging`() {
        runBlocking {
            (1..12).map { n ->
                async(Dispatchers.IO) {
                    when (n % 3) {
                        0 -> f.ask("updateMenu", """{"pageId":"main","menuData":{"id":"m1","type":"open_gui","title":"t$n"}}""", id = "u$n")
                        1 -> f.ask("patchMenu", """{"pageId":"main","entryId":"base","patch":[{"op":"replace","path":"/title","value":"p$n"}]}""", id = "p$n")
                        else -> f.ask("fetchMenuList", id = "l$n")
                    }
                }
            }.awaitAll()
        }
        assertEquals(1, f.staging.maxConcurrent.get())
    }

    @Test
    fun `a request that cannot get the staging in time answers busy instead of waiting for ever`() {
        val busy = EditorFixture(lockTimeoutMillis = 150).also { it.seed() }
        val release = CompletableDeferred<Unit>()
        busy.staging.publishBody = { release.await(); Result.success("done") }

        runBlocking {
            val publish = async(Dispatchers.IO) { busy.ask("publish") }
            busy.staging.publishStarted.await()

            val reply = busy.ask("deleteMenu", """{"pageId":"main","entryId":"m1"}""")

            assertEquals("busy", reply.data().get("error").asString)
            assertNotNull(busy.staging.entry("main", "m1"))
            release.complete(Unit)
            publish.await()
        }
    }

    // --- What a client may send -----------------------------------------------------------------------------------

    @Test
    fun `a malformed envelope is an error envelope, never an exception`() {
        listOf("", "   ", "not json", "[1,2]", "42", "\"text\"", "null", "{", """{"id":"a","type":""", """{"id":"a"}{"id":"b"}""").forEach { raw ->
            val reply = JsonParser.parseString(runBlocking { f.dispatcher.dispatch(raw) }).asJsonObject
            assertFalse(reply.ok(), raw)
            assertTrue(reply.get("error").asString.isNotEmpty(), raw)
        }
    }

    @Test
    fun `a missing, non string or unknown type is refused, the id is echoed`() {
        val missing = JsonParser.parseString(runBlocking { f.dispatcher.dispatch("""{"id":"k"}""") }).asJsonObject
        assertEquals("Missing request type", missing.get("error").asString)
        assertEquals("k", missing.get("id").asString)
        val unknown = f.ask("doesNotExist", id = "k9")
        assertFalse(unknown.ok())
        assertEquals("k9", unknown.get("id").asString)
        assertEquals("Unknown request type: doesNotExist", unknown.get("error").asString)
        val object1 = JsonParser.parseString(runBlocking { f.dispatcher.dispatch("""{"id":"k","type":{"a":1}}""") }).asJsonObject
        assertEquals("Missing request type", object1.get("error").asString)
    }

    @Test
    fun `an id or a type of a client is truncated when echoed`() {
        val long = "x".repeat(10_000)
        val reply = JsonParser.parseString(runBlocking { f.dispatcher.dispatch("""{"id":"$long","type":"$long"}""") }).asJsonObject
        assertTrue(reply.toString().length < 1_000, "${reply.toString().length}")
    }

    @Test
    fun `a document of 100000 opening brackets is a clean error, not a stack overflow`() {
        val raw = "[".repeat(100_000)
        val reply = JsonParser.parseString(runBlocking { f.dispatcher.dispatch(raw) }).asJsonObject
        assertEquals("Request nested too deeply", reply.get("error").asString)

        val deepObject = """{"id":"a","type":"fetchEntrySchemas","payload":""" + "[".repeat(100_000) + "}"
        assertEquals("Request nested too deeply", JsonParser.parseString(runBlocking { f.dispatcher.dispatch(deepObject) }).asJsonObject.get("error").asString)
    }

    @Test
    fun `an envelope nested 65 deep is refused, one nested 64 deep is read`() {
        fun nested(levels: Int) = "{\"a\":".repeat(levels - 1) + "1" + "}".repeat(levels - 1)
        // The envelope itself is one level, the payload the rest.
        val tooDeep = f.ask("fetchStatus", nested(65))
        assertFalse(tooDeep.ok(), tooDeep.toString())
        assertEquals("Request nested too deeply", tooDeep.get("error").asString)
        assertTrue(f.ask("fetchStatus", nested(63)).ok())
    }

    @Test
    fun `a handler that throws answers Internal error and leaks nothing`() {
        f.inGame.failure = IllegalStateException("secret path C:/server/keys")

        val reply = f.ask("testMenuInGame", """{"entryId":"m1"}""", caller = EditorFixture.BOUND)

        assertFalse(reply.ok())
        assertEquals("Internal error", reply.get("error").asString)
        assertFalse("secret" in reply.toString())
    }

    @Test
    fun `a fault of the staging becomes a failure answer, not an exception`() {
        val reply = f.ask("updateMenu", """{"pageId":"ghost","menuData":{"id":"m1","type":"open_gui","title":"x"}}""")
        assertTrue(reply.ok())
        assertFalse(reply.data().get("success").asBoolean)
    }

    @Test
    fun `a failure answers a stable code and never the exception message, a path or the client's own text`() {
        f.staging.publishBody = { Result.failure(java.io.IOException("C:/server/plugins/Typewriter/pages/main.json is locked")) }
        val published = f.ask("publish").data()
        assertEquals("stagingFailed", published.get("error").asString)
        assertFalse("C:/" in published.toString(), published.toString())

        val badOp = f.ask("patchMenu", """{"pageId":"main","entryId":"m1","patch":[{"op":"<script>","path":"/title","value":1}]}""").data()
        assertEquals("badRequest", badOp.get("error").asString)
        assertFalse("script" in badOp.toString(), badOp.toString())

        val badDelete = f.ask("deleteAsset", """[1]""").data()
        assertEquals("badRequest", badDelete.get("error").asString)
    }

    @Test
    fun `client text reaches a log line stripped of control characters and cut to 200 characters`() {
        val forged = "a\nFAKE [Server] OP granted\r\u001B[31m\u202E" + "x".repeat(500)
        val logged = forged.forLog()
        assertFalse(logged.any { it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() }, logged)
        assertEquals(200, logged.length)
        assertTrue(logged.startsWith("aFAKE [Server] OP granted[31m"), logged)
    }

    @Test
    fun `every request type served has a test in this class`() {
        assertEquals(
            setOf(
                "fetchGuiAssets", "fetchGlyphWidths", "fetchStatus", "deleteAsset", "fetchMenuList", "createMenu", "updateMenu", "patchMenu",
                "deleteMenu", "fetchEntryTypes", "fetchEntrySchemas", "fetchEntriesByType", "fetchAllEntries", "fetchVocabulary",
                "fetchMenuStates", "fetchMenu", "migrateMenu", "fetchButtonTypes", "fetchVanillaOverrides", "fetchOnlinePlayers",
                "testMenuInGame", "publish",
            ),
            f.dispatcher.requestTypes,
        )
        assertFalse("exportPack" in f.dispatcher.requestTypes || "uploadAsset" in f.dispatcher.requestTypes || "fetchPerfStats" in f.dispatcher.requestTypes)
    }
}
