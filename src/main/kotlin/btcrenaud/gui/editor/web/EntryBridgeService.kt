package btcrenaud.gui.editor.web

import btcrenaud.gui.api.SlotRepetition
import btcrenaud.gui.demo.StagingLock
import btcrenaud.gui.editor.api.ButtonTypeRegistry
import btcrenaud.gui.editor.api.EntrySchemaRegistry
import btcrenaud.gui.editor.validation.MenuValidationService
import btcrenaud.gui.services.MenuStateService
import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.typewritermc.engine.paper.entry.StagingManager
import com.typewritermc.engine.paper.logger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.koin.java.KoinJavaComponent
import java.util.UUID

/**
 * CRUD of the GUI entries for the web editor, over Typewriter's staging.
 *
 * Every [StagingManager] call of the editor goes through [staged]: ONE mutex, so two clients (or a save and a publish)
 * never interleave their reads and writes of the staged pages, and a `publish` holds the staging until it returns.
 * The engine is resolved on each call (it may not be up while the extension initializes).
 *
 * Answers are the JSON strings of the editor protocol (`{"success":true,...}`); a failure is `{"success":false,"message":...}`,
 * with a stable `error` code when the front reacts to it (`validation`, `conflict`, `busy`, and the [MenuScope.Refusal]
 * codes). The messages are protocol text for the editor's log and tooltips, in English; the front keys its own wording
 * on the code.
 *
 * Only menus are written or read in full, whatever the request says: see [MenuScope]. Other entries are seen only as
 * references (id, name, type, page) by the pickers.
 */
internal class EntryBridgeService(
    private val staging: () -> StagingManager = { KoinJavaComponent.get(StagingManager::class.java) },
    private val schemas: EntrySchemaRegistry = EntrySchemaRegistry(),
    /** Published states become the runtime source of truth: the state cache is dropped before a publish. */
    private val beforePublish: () -> Unit = { MenuStateService.invalidate() },
    /** Judges a menu entry (and the templates it inherits from); the engine's validation unless a test says otherwise. */
    private val validator: (JsonObject, (String) -> JsonObject?) -> MenuValidationService.Result = MenuValidationService::validate,
    private val lockTimeoutMillis: Long = LOCK_TIMEOUT_MILLIS,
    private val clock: () -> Long = System::currentTimeMillis,
    /** Production passes [btcrenaud.gui.demo.StagingLock.shared], so the demo command and the editor never write the staging together. */
    private val stagingLock: Mutex = Mutex(),
) {
    private val gson = Gson()

    /** Runs a publish to its end even when the request that asked for it is cancelled by the host stopping. */
    private val detached = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Filtered pages kept a few seconds, so a burst of list requests does not walk the staging each time. Guarded by [stagingLock]. */
    private var cachedPages: Map<String, List<JsonObject>>? = null
    private var cacheTimestamp = 0L

    /** [StagingLock.writeCount] when the cache was filled: a staging write that did not go through this bridge (the demo) voids it. */
    private var cacheWriteCount = 0L

    private class StagingBusy : RuntimeException("another editor request is using the staging")

    /**
     * Runs [block] holding the staging mutex, on an IO thread. A request that cannot get the mutex within
     * [lockTimeoutMillis] (a publish that does not end) fails with `busy` instead of waiting forever.
     */
    private suspend fun <T> staged(block: (StagingManager) -> T): T {
        try {
            withTimeout(lockTimeoutMillis) { stagingLock.lock() }
        } catch (_: TimeoutCancellationException) {
            throw StagingBusy()
        }
        try {
            return withContext(Dispatchers.IO) { block(staging()) }
        } finally {
            stagingLock.unlock()
        }
    }

    /** The common frame of a handler: parse [data], run [action] under the mutex, turn any failure into an error answer. */
    private suspend fun handle(what: String, data: String, action: (StagingManager, JsonObject) -> String): String =
        try {
            val json = BoundedJson.parseObject(data)
            staged { st -> action(st, json) }
        } catch (busy: StagingBusy) {
            busyJson()
        } catch (failure: Exception) {
            if (failure is kotlinx.coroutines.CancellationException) throw failure
            failedJson(what, failure)
        }

    private fun JsonObject.str(name: String): String? = get(name)?.takeIf { it.isJsonPrimitive }?.asString

    // --- Menu list ----------------------------------------------------------------------------------------------

    /** Every menu entry of every page, plus the entries that merely open a menu (`aliases`). */
    suspend fun handleFetchMenuList(): String = try {
        staged { st ->
            val pages = fetchAllPages(st)
            val dataArray = JsonArray()
            for ((pageId, entries) in pages) {
                dataArray.add(JsonObject().apply {
                    addProperty("pageId", pageId)
                    add("entries", JsonArray().apply { entries.forEach { add(transformEntryToGuiMenuInfo(it, pageId)) } })
                })
            }
            val menuIds = pages.values.flatten().mapNotNull { it.str("id") }.toSet()
            gson.toJson(JsonObject().apply {
                add("data", dataArray)
                add("aliases", JsonObject().apply {
                    MenuAliasResolver.resolve(menuIds, allStagingEntries(st)).forEach { (from, to) -> addProperty(from, to) }
                })
                addProperty("success", true)
            })
        }
    } catch (busy: StagingBusy) {
        busyJson()
    } catch (failure: Exception) {
        if (failure is kotlinx.coroutines.CancellationException) throw failure
        failedJson("fetchMenuList", failure)
    }

    /**
     * A raw staging entry in the GuiMenuInfo shape the web front expects: staging says `id` and `_visual_layers`,
     * the front `entryId` and `layers`.
     */
    private fun transformEntryToGuiMenuInfo(entry: JsonObject, pageId: String): JsonObject {
        val result = JsonObject()
        result.addProperty("entryId", entry.str("id") ?: entry.str("entryId") ?: "")
        result.addProperty("name", entry.str("name") ?: "Unnamed")
        result.addProperty("pageId", pageId)
        result.addProperty("type", entry.str("type") ?: "open_gui")
        result.addProperty("containerType", resolveContainerType(entry))

        // The list is also the lossless fallback when fetchMenu is unavailable: keep the whole source entry.
        result.add("rawEntry", entry.deepCopy())

        result.add("layers", (entry.get("_visual_layers") ?: entry.get("layers"))?.takeIf { it.isJsonArray } ?: JsonArray())
        result.add("layoutPool", entry.get("layoutPool")?.takeIf { it.isJsonArray } ?: JsonArray())

        for (field in COPIED_FIELDS) copyIfPresent(entry, result, field)
        return result
    }

    private fun resolveContainerType(entry: JsonObject): String = ContainerTypeResolver.resolve(
        explicitContainerType = entry.str("containerType"),
        guiType = entry.str("guiType"),
        size = entry.str("size"),
        inventoryRows = entry.get("inventoryRows")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asInt,
    )

    private fun copyIfPresent(source: JsonObject, dest: JsonObject, field: String) {
        source.get(field)?.let { dest.add(field, it) }
    }

    /** The menu perimeter as the loaded extensions declare it now (see [MenuScope]). */
    private fun menuScope(): MenuScope = MenuScope(schemas.menuTypes())

    /** Pages with their menu entries; each staging page is `{id, name, ..., entries: [...]}`. */
    private fun fetchAllPages(st: StagingManager): Map<String, List<JsonObject>> {
        val now = clock()
        val writes = StagingLock.writeCount
        cachedPages?.let { if (now - cacheTimestamp < CACHE_TTL_MILLIS && writes == cacheWriteCount) return it }
        val scope = menuScope()
        return runCatching {
            st.pages.mapValues { (_, page) -> pageEntries(page).filter(scope::isMenu) }.also {
                cachedPages = it
                cacheTimestamp = now
                cacheWriteCount = writes
            }
        }.getOrElse { e ->
            logger.warning("[OmniGUI] Failed to read the staging pages: ${e.message}")
            emptyMap()
        }
    }

    private fun pageEntries(page: JsonObject): List<JsonObject> =
        page.get("entries")?.takeIf { it.isJsonArray }?.asJsonArray?.mapNotNull { it as? JsonObject } ?: emptyList()

    /** Every staging entry, menus included: the source of the navigation aliases. */
    private fun allStagingEntries(st: StagingManager): List<JsonObject> = runCatching {
        st.pages.values.flatMap(::pageEntries)
    }.getOrElse { e ->
        logger.warning("[OmniGUI] Failed to read the staging entries: ${e.message}")
        emptyList()
    }

    private fun invalidateCache() {
        cachedPages = null
        cacheTimestamp = 0
    }

    // --- Menu CRUD ----------------------------------------------------------------------------------------------

    suspend fun handleCreateMenu(data: String): String = handle("createMenu", data) { st, json ->
        invalidateCache()
        val pageId = json.str("pageId") ?: return@handle errorResult("Missing pageId")
        val menuData = json.get("menuData")?.takeIf { it.isJsonObject }?.asJsonObject ?: return@handle errorResult("Missing menuData")
        menuScope().checkCreation(menuData) { id -> findAnyEntry(st, id) != null }?.let { return@handle refusalJson(it) }
        limitsJson(menuData)?.let { return@handle it }
        validateMenu(st, menuData)?.let { return@handle it }
        st.createEntry(pageId, menuData).toResponse(menuData.str("id"))
    }

    suspend fun handleUpdateMenu(data: String): String = handle("updateMenu", data) { st, json ->
        invalidateCache()
        val pageId = json.str("pageId") ?: return@handle errorResult("Missing pageId")
        val menuData = json.get("menuData")?.takeIf { it.isJsonObject }?.asJsonObject ?: return@handle errorResult("Missing menuData")
        val existing = menuData.str("id")?.let { findRawEntry(st, pageId, it) }
        menuScope().checkReplacement(existing, menuData)?.let { return@handle refusalJson(it) }
        duplicateIdJson(st, pageId, menuData.str("id")!!)?.let { return@handle it }
        limitsJson(menuData)?.let { return@handle it }
        validateMenu(st, menuData)?.let { return@handle it }
        st.updateEntry(pageId, menuData).toResponse()
    }

    suspend fun handleDeleteMenu(data: String): String = handle("deleteMenu", data) { st, json ->
        invalidateCache()
        val pageId = json.str("pageId") ?: return@handle errorResult("Missing pageId")
        val entryId = json.str("entryId") ?: return@handle errorResult("Missing entryId")
        menuScope().checkExisting(findRawEntry(st, pageId, entryId))?.let { return@handle refusalJson(it) }
        duplicateIdJson(st, pageId, entryId)?.let { return@handle it }
        st.deleteEntry(pageId, entryId).toResponse()
    }

    /**
     * Applies a JSON Patch (delta encoding) to an entry instead of replacing the full tree. Payload:
     * `{pageId, entryId, patch: [{op, path, value}]}`; paths are relative to the entry root (`/_visual_layers/3/x`).
     */
    suspend fun handlePatchMenu(data: String): String = handle("patchMenu", data) { st, json ->
        val pageId = json.str("pageId") ?: return@handle errorResult("Missing pageId")
        val entryId = json.str("entryId") ?: return@handle errorResult("Missing entryId")
        val patch = json.get("patch")?.takeIf { it.isJsonArray }?.asJsonArray ?: return@handle errorResult("Missing patch")

        // One entry, read straight from its page: patches arrive in bursts during a drag.
        val entry = findRawEntry(st, pageId, entryId)
        val scope = menuScope()
        scope.checkExisting(entry)?.let { return@handle refusalJson(it) }
        duplicateIdJson(st, pageId, entryId)?.let { return@handle it }
        val patched = try {
            JsonPatch.apply(entry!!, patch)
        } catch (conflict: JsonPatch.ConflictException) {
            return@handle conflictJson(conflict.paths)
        }
        // A patch may rewrite `/type` or `/id`: the result must still be the same menu, or it would overwrite another entry.
        scope.checkReplacement(entry, patched)?.let { return@handle refusalJson(it) }
        limitsJson(patched)?.let { return@handle it }
        validateMenu(st, patched)?.let { return@handle it }
        invalidateCache()
        st.updateEntry(pageId, patched).toResponse()
    }

    /**
     * `idNotUnique` when several entries of [pageId] share [entryId]: Typewriter's `updateEntry` and `deleteEntry` act on
     * every entry of that id, so writing the one we checked would replace or remove the others too. Null when unique.
     */
    private fun duplicateIdJson(st: StagingManager, pageId: String, entryId: String): String? {
        val page = st.pages[pageId] ?: return null
        if (pageEntries(page).count { it.str("id") == entryId } <= 1) return null
        return codeJson(ID_NOT_UNIQUE, "Several entries of this page share this id; fix the page before editing")
    }

    /** The entry of [pageId] whose staging `id` is [entryId]: the id the staging writes and deletes by, never an alias. */
    private fun findRawEntry(st: StagingManager, pageId: String, entryId: String): JsonObject? {
        val page = st.pages[pageId] ?: return null
        return pageEntries(page).firstOrNull { it.str("id") == entryId }
    }

    /** Any staged entry of any page with that id, menu or not: what a new id must not collide with. */
    private fun findAnyEntry(st: StagingManager, entryId: String): JsonObject? =
        st.pages.values.firstNotNullOfOrNull { page -> pageEntries(page).firstOrNull { it.str("id") == entryId } }

    /** The result of a publish: the answer, and whether it was written because the host was about to stop. */
    class Published(val json: String, val releasedByReload: Boolean)

    /**
     * `publish()` reloads Typewriter BEFORE it returns: this extension is unloaded and the host stopped while it is
     * still running, so the reply of the request could never be written. The publish therefore runs in a scope of its
     * own, and the request answers with whichever comes first: the publish result, or the [gate] announcing that the
     * host is stopping (reply `{"success":true,"reloading":true}`, the editor then reconnects). Two rules follow from
     * the unloaded class loader: nothing but the reply after `publish()`, and both possible replies are built once
     * BEFORE, so their classes are already loaded (a `NoClassDefFoundError` there once killed the dispatcher thread).
     */
    suspend fun handlePublish(gate: ReloadGate): Published {
        beforePublish()
        Result.success("").toResponse()
        codeJson("", "")
        "".forLog()
        val waiter = gate.enter()
        val outcome = CompletableDeferred<String>()
        detached.launch {
            val reply = try {
                try {
                    withTimeout(lockTimeoutMillis) { stagingLock.lock() }
                } catch (_: TimeoutCancellationException) {
                    throw StagingBusy()
                }
                try {
                    invalidateCache()
                    staging().publish().toResponse()
                } finally {
                    stagingLock.unlock()
                }
            } catch (busy: StagingBusy) {
                busyJson()
            } catch (failure: Throwable) {
                // The code is given: codeOf would load a Gson class from a class loader that may be closing.
                failedJson("publish", failure, INTERNAL)
            }
            outcome.complete(reply)
        }
        try {
            return select {
                outcome.onAwait { Published(it, false) }
                waiter.onAwait { Published(RELOADING_REPLY, true) }
            }
        } finally {
            gate.leave(waiter)
        }
    }

    // --- Entry types ----------------------------------------------------------------------------------------------

    suspend fun handleFetchEntryTypes(): String = listOrFail("fetch the entry types") { st ->
        val types = sortedSetOf<String>()
        for (entries in fetchAllPages(st).values) entries.forEach { entry -> entry.str("type")?.let(types::add) }
        JsonArray().apply {
            for (type in types) add(JsonObject().apply {
                addProperty("type", type)
                addProperty("label", type.replace("_", " ").replaceFirstChar { it.uppercase() })
            })
        }
    }

    /**
     * Typewriter's generated entry blueprints. The optional payload is `{type}` and matches both `open_gui` and
     * namespaced blueprint ids. No staging read: not under the mutex.
     */
    suspend fun handleFetchEntrySchemas(data: String): String = try {
        val type = BoundedJson.parseObject(data).str("type")
        gson.toJson(JsonObject().apply {
            addProperty("success", true)
            add("schemas", withContext(Dispatchers.IO) { schemas.forType(type) })
        })
    } catch (failure: Exception) {
        if (failure is kotlinx.coroutines.CancellationException) throw failure
        failedJson("fetchEntrySchemas", failure)
    }

    suspend fun handleFetchEntriesByType(data: String): String = try {
        val json = BoundedJson.parseObject(data)
        val type = json.str("type")
        if (type == null) {
            errorResult("Missing type")
        } else {
            val pageId = json.str("pageId")
            staged { st ->
                val found = JsonArray()
                for ((pid, entries) in fetchAllPages(st)) {
                    if (pageId != null && pid != pageId) continue
                    entries.filter { it.str("type") == type }.forEach { found.add(entryRef(it, it.str("type").orEmpty())) }
                }
                gson.toJson(JsonObject().apply { add("data", found); addProperty("success", true) })
            }
        }
    } catch (busy: StagingBusy) {
        busyJson()
    } catch (failure: Exception) {
        if (failure is kotlinx.coroutines.CancellationException) throw failure
        listFailedJson("fetchEntriesByType", failure)
    }

    private suspend fun listOrFail(what: String, build: (StagingManager) -> JsonArray): String = try {
        staged { st -> gson.toJson(JsonObject().apply { add("data", build(st)); addProperty("success", true) }) }
    } catch (busy: StagingBusy) {
        busyJson()
    } catch (failure: Exception) {
        if (failure is kotlinx.coroutines.CancellationException) throw failure
        listFailedJson(what, failure)
    }

    // --- Menu states ----------------------------------------------------------------------------------------------

    suspend fun handleFetchMenuStates(data: String): String = handle("fetchMenuStates", data) { st, json ->
        val entryId = json.str("entryId") ?: return@handle errorResult("Missing entryId")
        for (entries in fetchAllPages(st).values) {
            val entry = entries.firstOrNull { it.str("id") == entryId || it.str("entryId") == entryId } ?: continue
            val states = (entry.get("_gui_states") ?: entry.get("gui_states"))?.takeIf { it.isJsonObject }
            return@handle gson.toJson(JsonObject().apply {
                add("states", states ?: JsonObject())
                addProperty("success", true)
            })
        }
        refusalJson(MenuScope.Refusal.NOT_FOUND)
    }

    // --- Unified model (editor V2) ----------------------------------------------------------------------------------

    /**
     * Validates a menu entry (already inside the [MenuScope]) against [MenuValidationService]. A failure answer when
     * blocking errors exist, null when valid (warnings alone never block).
     */
    private fun validateMenu(st: StagingManager, entry: JsonObject): String? {
        val result = validator(entry) { entryId -> findRawEntryAnyPage(st, entryId) }
        if (result.isValid) return null
        return gson.toJson(JsonObject().apply {
            addProperty("success", false)
            addProperty("error", "validation")
            addProperty("message", "Validation failed (${result.errors.size} error(s)): ${result.errors.first().message}")
            add("validation", result.toJson())
        })
    }

    /** A staged MENU by id across all pages (template chain lookups): a template that is not a menu is not read. */
    private fun findRawEntryAnyPage(st: StagingManager, entryId: String): JsonObject? =
        findAnyEntry(st, entryId)?.takeIf(menuScope()::isMenu)

    /**
     * Full menu fetch for the unified editor: the raw entry, its resolved template chain (closest first), the current
     * validation issues, and whether the entry still uses the legacy ghost-slot format. Payload: `{pageId, entryId}`.
     */
    suspend fun handleFetchMenu(data: String): String = handle("fetchMenu", data) { st, json ->
        val pageId = json.str("pageId") ?: return@handle errorResult("Missing pageId")
        val entryId = json.str("entryId") ?: return@handle errorResult("Missing entryId")
        val found = findRawEntry(st, pageId, entryId)
        // Before the backfill: it writes, and only a menu may be written.
        menuScope().checkExisting(found)?.let { return@handle refusalJson(it) }
        // The backfill writes by id too: never over several entries sharing it.
        duplicateIdJson(st, pageId, entryId)?.let { return@handle it }
        val (entry, written) = backfilledOnOpen(st, pageId, found!!)

        // Template chain, cycle-guarded, closest ancestor first.
        val templates = JsonArray()
        val seen = mutableSetOf(entryId)
        var baseId = entry.str("baseMenuId")?.takeIf { it.isNotBlank() }
        while (baseId != null && seen.add(baseId)) {
            val base = findRawEntryAnyPage(st, baseId) ?: break
            templates.add(JsonObject().apply {
                addProperty("entryId", baseId)
                addProperty("name", base.str("name") ?: "Unnamed")
                base.get("layoutPool")?.takeIf { it.isJsonArray }?.let { add("layoutPool", it) }
                base.get("mainLayoutId")?.let { add("mainLayoutId", it) }
                base.get("size")?.let { add("size", it) }
                // The views of a template resolve the `@view` frames of its chassis: without them the preview of a
                // menu that inherits all its chrome shows nothing.
                base.get("views")?.takeIf { it.isJsonArray }?.let { add("views", it) }
                base.get("defaultViewId")?.let { add("defaultViewId", it) }
            })
            baseId = base.str("baseMenuId")?.takeIf { it.isNotBlank() }
        }

        val validation = validator(entry) { id -> findRawEntryAnyPage(st, id) }
        gson.toJson(JsonObject().apply {
            addProperty("success", true)
            add("entry", entry)
            addProperty("pageId", pageId)
            add("templates", templates)
            add("validation", validation.toJson())
            addProperty("needsMigration", migrationReason(entry) != null)
            migrationReason(entry)?.let { addProperty("migrationReason", it) }
            // What the dispatcher audits: opening the menu wrote to staging.
            if (written > 0) addProperty("editorIdsWritten", written)
        })
    }

    /** The button-type contributions applicable to a menu, for the editor's `buttonType` dropdown. Payload: `{pageId, entryId}`. */
    suspend fun handleFetchButtonTypes(data: String): String = handle("fetchButtonTypes", data) { st, json ->
        val pageId = json.str("pageId") ?: return@handle errorResult("Missing pageId")
        val entryId = json.str("entryId") ?: return@handle errorResult("Missing entryId")
        val entry = findRawEntry(st, pageId, entryId)
        menuScope().checkExisting(entry)?.let { return@handle refusalJson(it) }

        val contributions = JsonArray()
        for (contribution in ButtonTypeRegistry.contributionsFor(jsonMenuContext(entry!!))) {
            contributions.add(JsonObject().apply {
                addProperty("extensionId", contribution.extensionId)
                addProperty("displayName", contribution.displayName)
                addProperty("prefix", contribution.prefix)
                addProperty("freeForm", contribution.freeForm)
                add("types", JsonArray().apply {
                    for (type in contribution.types) add(JsonObject().apply {
                        addProperty("id", type.id)
                        addProperty("label", type.label)
                        addProperty("description", type.description)
                        type.icon?.let { addProperty("icon", it) }
                        addProperty("repeatable", type.repeatable)
                        addProperty("indexed", type.indexed)
                        addProperty("parameterized", type.parameterized)
                        addProperty("category", type.category)
                    })
                })
            })
        }
        gson.toJson(JsonObject().apply { addProperty("success", true); add("contributions", contributions) })
    }

    /**
     * Vanilla textures the server's resource pack redefines. Not carried over: the public registry has no listing of
     * the pack's overrides, so the answer is always "this server repaints nothing" and the editor keeps the vanilla
     * textures of its preview (which is correct for a server that overrides none).
     */
    fun handleFetchVanillaOverrides(): String = """{"overrides":{},"success":true}"""

    /**
     * Flat list of all staged entries (id, name, type, pageId), for the editor's trigger/fact/reference pickers.
     * `filterContains` narrows to entries whose `type` contains any of the given substrings; absent or empty, it
     * narrows nothing. Payload: `{filterContains?: [..]}`.
     */
    suspend fun handleFetchAllEntries(data: String): String = try {
        val json = runCatching { BoundedJson.parseObject(data) }.getOrDefault(JsonObject())
        val filterContains = json.get("filterContains")?.takeIf { it.isJsonArray }?.asJsonArray
            ?.mapNotNull { it.takeIf { e -> e.isJsonPrimitive }?.asString }.orEmpty()
        listOrFail("fetch all entries") { st ->
            val entries = JsonArray()
            for (page in st.pages.values) {
                for (entry in pageEntries(page)) {
                    val type = entry.str("type") ?: continue
                    if (!EntryTypeFilter.matches(type, filterContains)) continue
                    entries.add(entryRef(entry, type))
                }
            }
            entries
        }
    } catch (failure: Exception) {
        if (failure is kotlinx.coroutines.CancellationException) throw failure
        listFailedJson("fetchAllEntries", failure)
    }

    /**
     * What the editor's reference pickers read of an entry, and nothing more: an entry outside the menu perimeter (a
     * console command, a fact) is never sent whole.
     */
    private fun entryRef(entry: JsonObject, type: String): JsonObject = JsonObject().apply {
        addProperty("id", entry.str("id") ?: "")
        addProperty("name", entry.str("name") ?: "Unnamed")
        addProperty("type", type)
    }

    /**
     * Why a menu still needs the unified-model migration, or null when it does not. The two reasons are not the same
     * problem: `ghostSlots` is a genuinely legacy menu whose slots live in the decorative layers; `missingIds` is an
     * ordinary, correct menu the editor has simply never opened: it holds no `editorId`, so nothing in it can be
     * selected until the backfill runs.
     */
    private fun migrationReason(entry: JsonObject): String? {
        val layers = entry.get("_visual_layers")?.takeIf { it.isJsonArray }?.asJsonArray
        if (layers != null) {
            val ghosts = mutableListOf<JsonObject>()
            collectSlotLayers(layers, ghosts)
            if (ghosts.isNotEmpty()) return "ghostSlots"
        }
        val pool = entry.get("layoutPool")?.takeIf { it.isJsonArray }?.asJsonArray ?: return null
        val missing = pool.any { element ->
            val value = algebraicValue(element)?.second ?: return@any false
            !value.has("editorId") || poolChildObjects(value).any { !it.has("editorId") }
        }
        return if (missing) "missingIds" else null
    }

    /**
     * Writes the missing `editorId`s to staging as the menu opens, and returns the entry that holds them. Asking for a
     * click did nothing useful: the whole fleet showed the migration banner and nobody migrated. Ids that exist only in
     * the response would break the `test` guards of the first delta save. If the write fails, the entry goes out
     * unchanged and the manual banner stays.
     */
    private fun backfilledOnOpen(st: StagingManager, pageId: String, entry: JsonObject): Pair<JsonObject, Int> {
        val copy = entry.deepCopy()
        val added = backfillEditorIds(copy)
        if (added == 0) return entry to 0
        return st.updateEntry(pageId, copy).fold(
            onSuccess = {
                invalidateCache()
                logger.info("[OmniGUI] ${copy.str("id")}: $added editorId(s) written on open")
                copy to added
            },
            onFailure = {
                logger.warning("[OmniGUI] editorId backfill not written: ${it.message.orEmpty().forLog()}")
                entry to 0
            },
        )
    }

    /** Gives an `editorId` to every pool element and pool child lacking one; returns how many were added. */
    private fun backfillEditorIds(entry: JsonObject): Int {
        val pool = entry.get("layoutPool")?.takeIf { it.isJsonArray }?.asJsonArray ?: return 0
        var added = 0
        for (element in pool) {
            val (_, value) = algebraicValue(element) ?: continue
            for (target in listOf(value) + poolChildObjects(value)) {
                if (!target.has("editorId")) {
                    target.addProperty("editorId", UUID.randomUUID().toString())
                    added++
                }
            }
        }
        return added
    }

    /**
     * One-shot migration to the unified model (atomic server-side):
     * 1. backfills missing `editorId` on every pool element (layouts, items, frames, storage slots, trades, scroll buttons),
     * 2. removes ghost slot layers from `_visual_layers` whose grid position matches a real pool item (their data was
     *    never functional),
     * 3. reports unmatched ghost layers (orphans) for manual arbitration in the editor: they are left untouched.
     * Payload: `{pageId, entryId}`.
     */
    suspend fun handleMigrateMenu(data: String): String = handle("migrateMenu", data) { st, json ->
        invalidateCache()
        val pageId = json.str("pageId") ?: return@handle errorResult("Missing pageId")
        val entryId = json.str("entryId") ?: return@handle errorResult("Missing entryId")
        val found = findRawEntry(st, pageId, entryId)
        menuScope().checkExisting(found)?.let { return@handle refusalJson(it) }
        duplicateIdJson(st, pageId, entryId)?.let { return@handle it }
        val entry = found!!.deepCopy()

        val backfilled = backfillEditorIds(entry)
        val pool = entry.get("layoutPool")?.takeIf { it.isJsonArray }?.asJsonArray
        val poolPositions = mutableSetOf<Pair<Int, Int>>()
        if (pool != null) {
            for (element in pool) {
                val (case, value) = algebraicValue(element) ?: continue
                // Grid positions of real items (simple/flex only: the layouts ghost slots were mimicking).
                if (case == "simple" || case == "flex") {
                    value.get("items")?.takeIf { it.isJsonArray }?.asJsonArray
                        ?.mapNotNull { it as? JsonObject }
                        ?.forEach { poolPositions += expandItemPositions(it) }
                }
            }
        }

        val orphans = JsonArray()
        var removed = 0
        val layers = entry.get("_visual_layers")?.takeIf { it.isJsonArray }?.asJsonArray
        if (layers != null) {
            val ghosts = mutableListOf<JsonObject>()
            collectSlotLayers(layers, ghosts)
            val matchedIds = mutableSetOf<String>()
            for (ghost in ghosts) {
                val slotData = ghost.get("slotData")?.takeIf { it.isJsonObject }?.asJsonObject
                val slotIndex = slotData?.get("slot")?.takeIf { it.isJsonPrimitive }?.asInt ?: 0
                val position = (slotIndex % 9) to (slotIndex / 9)
                val ghostId = ghost.str("id")
                if (position in poolPositions && ghostId != null) {
                    matchedIds += ghostId
                } else {
                    orphans.add(JsonObject().apply {
                        addProperty("layerId", ghostId ?: "")
                        addProperty("name", ghost.str("name") ?: "Slot")
                        addProperty("slot", slotIndex)
                        addProperty("x", position.first)
                        addProperty("y", position.second)
                        slotData?.get("material")?.let { add("material", it) }
                    })
                }
            }
            if (matchedIds.isNotEmpty()) {
                entry.add("_visual_layers", removeLayersById(layers, matchedIds))
                removed = matchedIds.size
            }
        }

        // No validation gate: migration normalizes PRE-EXISTING data, and blocking it on legacy errors would make old
        // menus unfixable. The issues are returned so the editor can surface them right away.
        val validation = validator(entry) { id -> findRawEntryAnyPage(st, id) }
        st.updateEntry(pageId, entry).fold(
            onSuccess = {
                gson.toJson(JsonObject().apply {
                    addProperty("success", true)
                    addProperty("backfilled", backfilled)
                    addProperty("removed", removed)
                    add("orphans", orphans)
                    add("validation", validation.toJson())
                })
            },
            onFailure = { failedJson("migrate", it, STAGING_FAILED) },
        )
    }

    /** Normalizes an algebraic pool element to (case, value), both stored forms supported. */
    private fun algebraicValue(element: JsonElement): Pair<String, JsonObject>? = when {
        element.isJsonObject -> {
            val obj = element.asJsonObject
            val case = obj.str("case")
            val value = obj.get("value")?.takeIf { it.isJsonObject }?.asJsonObject
            if (case != null && value != null) case to value else null
        }
        element.isJsonArray -> {
            val arr = element.asJsonArray
            if (arr.size() == 2 && arr[0].isJsonPrimitive && arr[1].isJsonObject) arr[0].asString to arr[1].asJsonObject else null
        }
        else -> null
    }

    /** Child objects of a layout value that carry their own editorId (items, frames, slots, trades, buttons). */
    private fun poolChildObjects(value: JsonObject): List<JsonObject> {
        val children = mutableListOf<JsonObject>()
        for (field in listOf("items", "frames", "slots", "trades", "buttons", "navigationButtons")) {
            value.get(field)?.takeIf { it.isJsonArray }?.asJsonArray?.mapNotNullTo(children) { it as? JsonObject }
        }
        return children
    }

    /** Positions an item occupies, delegated to [SlotRepetition]: one formula, shared with the server's drawing. */
    private fun expandItemPositions(item: JsonObject): List<Pair<Int, Int>> {
        fun int(field: String, fallback: Int) = item.get(field)?.takeIf { it.isJsonPrimitive }?.asInt ?: fallback
        return SlotRepetition.expand(
            x = int("x", 0),
            y = int("y", 0),
            direction = item.str("direction"),
            count = int("count", 1),
            gap = int("gap", 1),
            repeatY = int("repeatY", 1),
        )
    }

    /** Recursively collects `type == "slot"` layers (the legacy ghost slots). */
    private fun collectSlotLayers(layers: JsonArray, out: MutableList<JsonObject>) {
        for (element in layers) {
            val layer = element as? JsonObject ?: continue
            if (layer.str("type") == "slot") out.add(layer)
            layer.get("children")?.takeIf { it.isJsonArray }?.let { collectSlotLayers(it.asJsonArray, out) }
        }
    }

    /** Rebuilds a layer tree without the layers whose ids are in [ids]. */
    private fun removeLayersById(layers: JsonArray, ids: Set<String>): JsonArray {
        val result = JsonArray()
        for (element in layers) {
            val layer = element as? JsonObject
            if (layer == null) {
                result.add(element)
                continue
            }
            val layerId = layer.str("id")
            if (layerId != null && layerId in ids) continue
            layer.get("children")?.takeIf { it.isJsonArray }?.let { layer.add("children", removeLayersById(it.asJsonArray, ids)) }
            result.add(layer)
        }
        return result
    }

    // --- Helpers ------------------------------------------------------------------------------------------------------

    /**
     * Maps a [StagingManager] result (success value = engine message) to the editor's JSON response. [entryId] is
     * echoed for create operations so the client can select the new entry.
     */
    private fun Result<String>.toResponse(entryId: String? = null): String = fold(
        onSuccess = {
            if (entryId != null) """{"success":true,"entryId":"${entryId.escapeJson()}"}""" else """{"success":true}"""
        },
        onFailure = { failedJson("write the staging", it, STAGING_FAILED) },
    )

    private fun errorResult(message: String): String = """{"success":false,"error":"${message.escapeJson()}"}"""

    /** A request outside the menu perimeter: nothing was read or written. */
    private fun refusalJson(refusal: MenuScope.Refusal): String = codeJson(refusal.code, refusal.message)

    /** A refusal with a stable [code]; [message] is protocol text and never quotes what the client sent. */
    private fun codeJson(code: String, message: String): String =
        """{"success":false,"error":"${code.escapeJson()}","message":"${message.escapeJson()}"}"""

    /**
     * The menu about to be written, measured as it will be stored: several patches, each of a legal size, add up, and a
     * page nested past Typewriter's reading limit (255 levels) is lost at the next load. Measured iteratively, before the
     * validation walks it. Null when it fits.
     */
    private fun limitsJson(entry: JsonObject): String? = when {
        BoundedJson.depthOf(entry) > BoundedJson.MAX_DEPTH ->
            codeJson("tooDeep", "The menu would nest deeper than ${BoundedJson.MAX_DEPTH} levels")
        BoundedJson.serializedSize(entry) > MAX_ENTRY_BYTES -> codeJson("tooLarge", "The menu would exceed 1 MiB")
        else -> null
    }

    /** Patch refused because another client changed [paths]: the editor resyncs, nothing was written. */
    private fun conflictJson(paths: List<String>): String {
        val list = paths.joinToString(",") { "\"${it.escapeJson()}\"" }
        return """{"success":false,"error":"conflict","message":"Entry modified elsewhere","conflicts":[$list]}"""
    }

    private fun busyJson(): String =
        """{"success":false,"error":"busy","message":"Another editor request is using the staging, try again"}"""

    /**
     * A failure whose detail the client must not read (a staging path, an exception message that may quote its own
     * payload): the detail goes to the log, stripped of control characters and cut ([forLog]); the client gets a
     * stable [code] (`badRequest` for a payload the parser or the patch refused, else `internal` or the one given).
     */
    private fun failedJson(what: String, failure: Throwable, code: String = codeOf(failure)): String {
        logger.warning("[OmniGUI] Editor request '$what' failed: ${failure.javaClass.simpleName}: ${failure.message.orEmpty().forLog()}")
        return codeJson(code, if (code == BAD_REQUEST) "Malformed request" else "The server could not complete the request; see its log")
    }

    private fun codeOf(failure: Throwable): String =
        if (failure is IllegalArgumentException || failure is com.google.gson.JsonParseException) BAD_REQUEST else INTERNAL

    /** [failedJson] for the list requests, whose answer always carries a `data` array. */
    private fun listFailedJson(what: String, failure: Throwable): String = "{\"data\":[]," + failedJson(what, failure).removePrefix("{")

    companion object {
        const val RELOADING_REPLY = """{"success":true,"reloading":true}"""

        /** Stable codes of a failure whose detail stays in the log (see failedJson). */
        const val BAD_REQUEST = "badRequest"
        const val INTERNAL = "internal"
        const val STAGING_FAILED = "stagingFailed"
        const val ID_NOT_UNIQUE = "idNotUnique"

        /** A request waits this long for the staging before it answers `busy`: longer than any save, shorter than a stuck publish. */
        const val LOCK_TIMEOUT_MILLIS = 30_000L
        private const val CACHE_TTL_MILLIS = 5_000L

        /** A stored menu, serialized: the same 1 MiB as one socket message ([EditorHost.MAX_MESSAGE_BYTES]). */
        const val MAX_ENTRY_BYTES = EditorHost.MAX_MESSAGE_BYTES

        /**
         * Fields the menu list copies from the entry as they are. Extension menus name their title and height
         * `inventoryTitle`/`inventoryRows`; only `open_gui` uses `title`/`size`: both spellings must reach the editor or
         * those menus show an empty title bar.
         */
        private val COPIED_FIELDS = listOf(
            "size", "mainLayoutId", "title", "guiType", "audio", "autoRefreshTicks", "autoRefreshTitle", "baseMenuId",
            "inventoryTitle", "inventoryRows", "extendToPlayerInventory",
        )
    }
}
