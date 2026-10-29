package btcrenaud.gui.demo

import btcrenaud.gui.editor.validation.MenuValidationService
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.typewritermc.engine.paper.entry.StagingManager
import kotlinx.coroutines.sync.Mutex

/** Names of the demo pack. They are part of the contract with the admin: the page, the prefix and the entry to trigger. */
internal object DemoPackNames {
    /** The one page the demo owns. */
    const val PAGE_ID = "omnigui_demo"

    /** Every entry the demo writes starts with it, and only such entries are ever replaced or removed. */
    const val ENTRY_PREFIX = "omnigui_demo_"

    /** The entry that opens the demo hub, for `/tw trigger`. */
    const val INDEX_ENTRY = "omnigui_demo_index"

    /** Format of the page: the type the engine gives to a page of triggerable entries. */
    const val PAGE_TYPE = "sequence"

    const val RESOURCE = "/btcrenaud/gui/demo/omnigui-demo-menus.json"

    /** Typewriter only recognizes entry names made of these characters in its `/tw` commands. */
    private val OWN_NAME = Regex("^${ENTRY_PREFIX}[a-z0-9_]+$")

    fun isOwnName(name: String): Boolean = OWN_NAME.matches(name)
}

/** The menus shipped in the jar, as the staging stores them. */
internal object DemoPackResources {

    /** Fails with [IllegalStateException] on a resource that breaks the naming contract: a defect of the jar, not of the admin. */
    fun load(): List<JsonObject> {
        val stream = DemoPackNames::class.java.getResourceAsStream(DemoPackNames.RESOURCE)
            ?: error("missing resource ${DemoPackNames.RESOURCE}")
        val menus = stream.use { JsonParser.parseReader(it.reader(Charsets.UTF_8)).asJsonArray }.map { it.asJsonObject }
        val ids = menus.map { it.get("id")?.asString.orEmpty() }
        check(ids.all(DemoPackNames::isOwnName)) { "demo entry ids must match ${DemoPackNames.ENTRY_PREFIX}[a-z0-9_]+: $ids" }
        check(menus.all { it.get("name")?.asString == it.get("id").asString }) { "demo entry names must equal their ids" }
        check(ids.toSet().size == ids.size) { "duplicate demo entry id: $ids" }
        check(DemoPackNames.INDEX_ENTRY in ids) { "the demo has no ${DemoPackNames.INDEX_ENTRY}" }
        return menus
    }
}

internal sealed interface DemoPackResult {
    /** Entries written to the staging page; none of the counters includes an entry that was already identical. */
    data class Installed(val created: Int, val updated: Int, val unchanged: Int, val removed: Int) : DemoPackResult

    /** Nothing, or only part of the pack, was written; running the command again finishes the job. [detail] is for the admin. */
    data class Refused(val reason: Reason, val detail: String) : DemoPackResult

    enum class Reason { INVALID_MENU, ID_TAKEN, STAGING_FAILED, BUSY }
}

/**
 * Writes the demo pack into Typewriter's staging, through the engine's own [StagingManager] (the API the web editor
 * uses too): one page, [DemoPackNames.PAGE_ID], holding the menus of the jar.
 *
 * Running it again rewrites its own entries and nothing else: ids are stable, an entry already identical is not
 * touched (so the staging does not turn "unpublished" for nothing), and an entry of the page that starts with
 * [DemoPackNames.ENTRY_PREFIX] but is no longer part of the pack is removed. An entry the admin added to the page under
 * another name is left alone; an id of the pack already used on another page stops everything before any write.
 *
 * Reads and writes the staging in memory only; the caller holds [StagingLock] (see [DemoPackRun]).
 */
internal class DemoPackInstaller(
    private val staging: () -> StagingManager,
    private val menus: () -> List<JsonObject> = DemoPackResources::load,
    private val validate: (JsonObject, (String) -> JsonObject?) -> MenuValidationService.Result = MenuValidationService::validate,
) {
    fun install(): DemoPackResult {
        val pack = menus()
        val byId = pack.associateBy { it.get("id").asString }

        val blocking = pack.flatMap { menu ->
            validate(menu, byId::get).errors.map { "${menu.get("id").asString}: ${it.code} ${it.path}".trim() }
        }
        if (blocking.isNotEmpty()) return DemoPackResult.Refused(DemoPackResult.Reason.INVALID_MENU, blocking.joinToString("; "))

        val engine = staging()
        val taken = engine.pages.filterKeys { it != DemoPackNames.PAGE_ID }.flatMap { (pageId, page) ->
            entriesOf(page).mapNotNull { entry -> entry.get("id")?.asString?.takeIf { it in byId }?.let { "$it (page $pageId)" } }
        }
        if (taken.isNotEmpty()) return DemoPackResult.Refused(DemoPackResult.Reason.ID_TAKEN, taken.joinToString(", "))

        var page = engine.pages[DemoPackNames.PAGE_ID]
        if (page == null) {
            val created = engine.createPage(newPage())
            created.exceptionOrNull()?.let { return refused("create the page", it) }
            page = engine.pages[DemoPackNames.PAGE_ID] ?: return DemoPackResult.Refused(DemoPackResult.Reason.STAGING_FAILED, "the page was not kept")
        }

        val existing = entriesOf(page).associateBy { it.get("id")?.asString }
        var created = 0
        var updated = 0
        var unchanged = 0
        for (menu in pack) {
            val id = menu.get("id").asString
            val current = existing[id]
            val written = when {
                current == null -> engine.createEntry(DemoPackNames.PAGE_ID, menu.deepCopy()).also { created++ }
                current == menu -> null.also { unchanged++ }
                else -> engine.updateEntry(DemoPackNames.PAGE_ID, menu.deepCopy()).also { updated++ }
            }
            written?.exceptionOrNull()?.let { return refused("write $id", it) }
        }

        val stale = existing.keys.filterNotNull().filter { it.startsWith(DemoPackNames.ENTRY_PREFIX) && it !in byId }
        for (id in stale) {
            engine.deleteEntry(DemoPackNames.PAGE_ID, id).exceptionOrNull()?.let { return refused("remove $id", it) }
        }
        return DemoPackResult.Installed(created, updated, unchanged, stale.size)
    }

    private fun newPage() = JsonObject().apply {
        addProperty("id", DemoPackNames.PAGE_ID)
        addProperty("name", DemoPackNames.PAGE_ID)
        addProperty("type", DemoPackNames.PAGE_TYPE)
        addProperty("priority", 0)
        add("entries", JsonArray())
    }

    private fun entriesOf(page: JsonObject): List<JsonObject> =
        page.get("entries")?.takeIf { it.isJsonArray }?.asJsonArray?.mapNotNull { it as? JsonObject } ?: emptyList()

    private fun refused(what: String, cause: Throwable) =
        DemoPackResult.Refused(DemoPackResult.Reason.STAGING_FAILED, "could not $what (${cause.message ?: cause.javaClass.simpleName})")
}

/** The staging mutex, shared by the editor's requests and the demo command: one writer at a time. */
internal object StagingLock {
    val shared = Mutex()
}

/**
 * One run of the command: takes the staging lock without waiting (a busy staging is answered, never waited for on a
 * thread of the server), installs, then makes sure the base textures of the theme exist.
 */
internal class DemoPackRun(
    private val lock: Mutex,
    private val installer: DemoPackInstaller,
    /** Writes the Vanilla theme textures that are missing from the pack folder; a failure is the caller's to log. */
    private val ensureTextures: () -> Unit,
    private val onTexturesFailed: (Exception) -> Unit,
) {
    fun run(): DemoPackResult {
        if (!lock.tryLock()) return DemoPackResult.Refused(DemoPackResult.Reason.BUSY, "the staging is in use")
        val result = try {
            installer.install()
        } catch (failure: Exception) {
            DemoPackResult.Refused(DemoPackResult.Reason.STAGING_FAILED, failure.message ?: failure.javaClass.simpleName)
        } finally {
            lock.unlock()
        }
        if (result is DemoPackResult.Installed) {
            try {
                ensureTextures()
            } catch (failure: Exception) {
                onTexturesFailed(failure)
            }
        }
        return result
    }
}
