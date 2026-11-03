package btcrenaud.gui.api

import btcrenaud.gui.entries.GuiLeaderboardEntry
import btcrenaud.gui.entries.LeaderboardSourceRow
import btcrenaud.gui.services.LeaderboardPopulationSnapshot
import btcrenaud.gui.services.LeaderboardPopulationStore
import btcrenaud.gui.services.MenuSessionService
import com.typewritermc.core.interaction.InteractionContext
import com.typewritermc.core.utils.point.World
import com.typewritermc.engine.paper.entry.entries.GroupId
import com.typewritermc.engine.paper.entry.entries.ReadableFactEntry
import com.typewritermc.engine.paper.utils.item.Item
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver
import org.bukkit.Bukkit
import org.bukkit.Material
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.logging.Level
import java.util.logging.Logger

enum class LeaderboardScope { PLAYER, WORLD, GROUP }
enum class LeaderboardScoreMode { SUM, MAX }
enum class LeaderboardOrder { ASCENDING, DESCENDING }

/** How a leaderboard occupies its layout: one item per row, or one item listing every row in its lore. */
enum class LeaderboardDisplay { ROWS, SINGLE_ITEM }

/** Typed identity of a leaderboard row; UUIDs stay implementation data and are never a token. */
sealed interface LeaderboardRowKey {
    val stableKey: String

    data class Player(val uuid: UUID) : LeaderboardRowKey {
        override val stableKey: String = "player:$uuid"
    }

    data class World(val world: com.typewritermc.core.utils.point.World) : LeaderboardRowKey {
        override val stableKey: String = "world:${world.identifier}"
    }

    data class Group(val groupId: GroupId) : LeaderboardRowKey {
        override val stableKey: String = "group:${groupId.id}"
    }

    /** A row supplied by a [GuiLeaderboardSourceEntry]; [playerId] is the player it speaks about, if any. */
    data class Source(val key: String, val playerId: UUID?) : LeaderboardRowKey {
        override val stableKey: String = "source:$key"
    }
}

/**
 * A rendered row using Typewriter's native world and group identifiers.
 * [scoreText] is what `{score}` shows (a fact row shows its number as is); [values] are the `{value_<key>}` tokens.
 * Texts coming from a source stay plain; [tokens] escapes them for MiniMessage when the row is shown.
 */
data class LeaderboardRow(
    val key: LeaderboardRowKey,
    val name: String,
    val score: Long,
    val groupId: GroupId? = null,
    val world: World? = null,
    val factScores: Map<String, Int> = emptyMap(),
    val scoreText: String = score.toString(),
    val values: Map<String, String> = emptyMap(),
) {
    constructor(key: LeaderboardRowKey, name: String, score: Int) : this(key, name, score.toLong(), null, null, emptyMap())
}

/** Resolves live values plus extension-owned offline snapshots into deterministic rankings. */
object LeaderboardService {
    private val logger = Logger.getLogger("Typewriter-OmniGUIExtension")
    private val reportedFailures = ConcurrentHashMap.newKeySet<String>()

    fun rank(entry: GuiLeaderboardEntry, viewer: Player, context: InteractionContext): List<LeaderboardRow> {
        if (entry.source.isSet) return rankSource(entry, viewer, context)
        val facts = entry.facts.mapNotNull { it.get() }.distinctBy { it.id }
        if (facts.isEmpty()) return emptyList()

        val population = entry.population.get()
        val selectedGroup = entry.group.get()
        val live = Bukkit.getOnlinePlayers().toList().map { player ->
            val scores = readScores(player, facts)
            val groupId = if (selectedGroup != null) selectedGroup.groupId(player) else null
            val snapshot = LeaderboardPopulationStore.snapshot(
                player,
                scores,
                if (groupId == null || !entry.group.isSet) emptyMap() else mapOf(entry.group.id to groupId),
            )
            if (population != null) LeaderboardPopulationStore.record(population, snapshot)
            snapshot
        }
        val candidates = if (population == null) live else LeaderboardPopulationStore.snapshots(population)
        val worlds = resolveWorlds(entry, viewer, context)
        val filtered = candidates.filter { snapshot -> worlds == null || snapshot.position?.world in worlds }

        val rows = when (entry.scope) {
            LeaderboardScope.PLAYER -> filtered.map { snapshot -> rowForPlayer(snapshot, entry, facts, entry.scoreMode) }
            LeaderboardScope.WORLD -> filtered.mapNotNull { it.position?.world }
                .distinct()
                .map { world ->
                    val members = filtered.filter { it.position?.world == world }
                    aggregateRows(members, facts, LeaderboardRowKey.World(world), world.displayName(), entry.scoreMode, world = world)
                }
            LeaderboardScope.GROUP -> {
                if (selectedGroup == null || !entry.group.isSet) emptyList()
                else filtered.mapNotNull { snapshot -> snapshot.groupIds[entry.group.id]?.let { it to snapshot } }
                    .groupBy({ it.first }, { it.second })
                    .map { (groupId, members) ->
                        aggregateRows(
                            members,
                            facts,
                            LeaderboardRowKey.Group(groupId),
                            groupId.id,
                            entry.scoreMode,
                            groupId = groupId,
                            world = members.firstNotNullOfOrNull { it.position?.world },
                        )
                    }
            }
        }
        return LeaderboardRanking.order(rows, entry.order, entry.includeZero, entry.limit)
    }

    private fun rankSource(entry: GuiLeaderboardEntry, viewer: Player, context: InteractionContext): List<LeaderboardRow> {
        if (entry.facts.isNotEmpty() && reportedFailures.add("source+facts:${entry.id}")) {
            logger.warning("Leaderboard '${entry.id}' sets both a source and facts: the facts are ignored.")
        }
        val source = entry.source.get()
        if (source == null) {
            if (reportedFailures.add("source-missing:${entry.id}")) {
                logger.warning("Leaderboard '${entry.id}' references the source '${entry.source.id}', which does not exist.")
            }
            return emptyList()
        }
        val rows = rowsFromSource(entry.id) { source.leaderboardRows(viewer, context) }
        return LeaderboardRanking.order(rows, entry.order, entry.includeZero, entry.limit)
    }

    /** A failing source must not break the menu: log once per leaderboard and failure type, show no rows. */
    internal fun rowsFromSource(entryId: String, supplier: () -> List<LeaderboardSourceRow>): List<LeaderboardRow> =
        try {
            supplier().map { it.toRow() }
        } catch (failure: Exception) {
            if (reportedFailures.add("source:$entryId:${failure::class.java.name}")) {
                logger.log(Level.WARNING, "Leaderboard '$entryId': its source failed, showing no rows.", failure)
            }
            emptyList()
        }

    private fun rowForPlayer(
        snapshot: LeaderboardPopulationSnapshot,
        entry: GuiLeaderboardEntry,
        facts: List<ReadableFactEntry>,
        mode: LeaderboardScoreMode,
    ): LeaderboardRow {
        val selectedScores = facts.associate { it.id to (snapshot.factScores[it.id] ?: 0) }
        return LeaderboardRow(
            key = LeaderboardRowKey.Player(snapshot.uuid),
            name = snapshot.name,
            score = combine(selectedScores.values.toList(), mode).toLong(),
            groupId = snapshot.groupIds[entry.group.id].takeIf { entry.group.isSet },
            world = snapshot.position?.world,
            factScores = selectedScores,
        )
    }

    private fun aggregateRows(
        members: List<LeaderboardPopulationSnapshot>,
        facts: List<ReadableFactEntry>,
        key: LeaderboardRowKey,
        name: String,
        mode: LeaderboardScoreMode,
        groupId: GroupId? = null,
        world: World? = null,
    ): LeaderboardRow {
        val factScores = facts.associate { fact ->
            fact.id to members.sumOf { it.factScores[fact.id] ?: 0 }
        }
        return LeaderboardRow(key, name, combine(factScores.values.toList(), mode).toLong(), groupId, world, factScores)
    }

    private fun resolveWorlds(
        entry: GuiLeaderboardEntry,
        viewer: Player,
        context: InteractionContext,
    ): Set<World>? {
        if (entry.worlds.isEmpty()) return null
        return entry.worlds.mapNotNull { selector ->
            runCatching { selector.get(viewer, context).world }
                .onFailure { logger.warning("Could not resolve leaderboard world selector: ${it.message}") }
                .getOrNull()
        }.toSet()
    }

    private fun readScores(player: Player, facts: List<ReadableFactEntry>): Map<String, Int> = facts.associate { fact ->
        fact.id to runCatching { fact.readForPlayersGroup(player).value }
            .getOrElse { failure ->
                val key = "${fact.id}:${failure::class.java.name}"
                if (reportedFailures.add(key)) logger.warning("Could not read leaderboard fact '${fact.id}': ${failure.message}")
                0
            }
    }

    private fun combine(values: List<Int>, mode: LeaderboardScoreMode): Int = when (mode) {
        LeaderboardScoreMode.SUM -> values.sum()
        LeaderboardScoreMode.MAX -> values.maxOrNull() ?: 0
    }

    private fun World.displayName(): String = runCatching {
        Bukkit.getWorld(UUID.fromString(identifier))?.name
    }.getOrNull() ?: identifier
}

object LeaderboardRanking {
    fun order(rows: List<LeaderboardRow>, order: LeaderboardOrder, includeZero: Boolean, limit: Int): List<LeaderboardRow> {
        val filtered = if (includeZero) rows else rows.filter { it.score != 0L }
        val comparator = Comparator<LeaderboardRow> { left, right ->
            val scoreComparison = left.score.compareTo(right.score)
            val orderedScore = if (order == LeaderboardOrder.DESCENDING) -scoreComparison else scoreComparison
            if (orderedScore != 0) orderedScore
            else left.name.lowercase(Locale.ROOT).compareTo(right.name.lowercase(Locale.ROOT))
                .takeIf { it != 0 } ?: left.key.stableKey.compareTo(right.key.stableKey)
        }
        return filtered.sortedWith(comparator).take(limit.coerceAtLeast(1))
    }
}

/** Dynamic leaderboard rows layered into an OpenGUI layout at render time. */
class LeaderboardLayout(
    private val entry: GuiLeaderboardEntry,
    private val context: InteractionContext,
    private val positions: List<Pair<Int, Int>>,
    private val previousButton: GuiSlot? = null,
    private val nextButton: GuiSlot? = null,
    override val id: String? = null,
) : MenuLayout {
    private val stateId = id?.takeIf { it.isNotBlank() } ?: "leaderboard:${entry.id}"
    override val virtualWidth: Int = (positions.maxOfOrNull { it.first } ?: 8) + 1
    override val virtualHeight: Int = (positions.maxOfOrNull { it.second } ?: 5) + 1

    override fun getSlots(session: MenuSessionService.ActiveSession, viewport: Viewport): List<GuiSlot> {
        if (positions.isEmpty()) return emptyList()
        val rows = LeaderboardService.rank(entry, session.player, context)
        return when (entry.display) {
            LeaderboardDisplay.ROWS -> rowSlots(session, rows)
            LeaderboardDisplay.SINGLE_ITEM -> {
                val (x, y) = positions.first()
                listOf(GuiSlot(x, y, buildSummaryItem(session.player, rows)))
            }
        }
    }

    private fun rowSlots(session: MenuSessionService.ActiveSession, rows: List<LeaderboardRow>): List<GuiSlot> {
        val pageSize = positions.size
        val pageCount = ((rows.size + pageSize - 1) / pageSize).coerceAtLeast(1)
        val page = (session.pageStates[stateId] ?: 0).coerceIn(0, pageCount - 1)
        session.pageStates[stateId] = page
        val rendered = rows.drop(page * pageSize).take(pageSize).mapIndexed { index, row ->
            val position = positions[index]
            GuiSlot(position.first, position.second, buildItem(session.player, row, page * pageSize + index + 1))
        }.toMutableList()
        if (page > 0) previousButton?.let { rendered += it.copy(commands = it.commands + "gui:page -1 $stateId") }
        if (page < pageCount - 1) nextButton?.let { rendered += it.copy(commands = it.commands + "gui:page 1 $stateId") }
        return rendered
    }

    private fun buildItem(viewer: Player, row: LeaderboardRow, rank: Int): ItemStack {
        // A row describes its own subject, so its Vars must resolve against that player and not
        // against whoever opened the menu — otherwise every row renders the viewer's values.
        val subject = row.subject() ?: viewer
        val stack = baseStack(subject)
        val meta = stack.itemMeta ?: return stack
        val tokens = row.tokens(rank)
        meta.displayName(text(entry.rowName.get(subject, context), subject, tokens))
        val lore = entry.rowLore.map { text(it.get(subject, context), subject, tokens) }
        if (lore.isNotEmpty()) meta.lore(lore)
        stack.itemMeta = meta
        return stack
    }

    /** The single item of [LeaderboardDisplay.SINGLE_ITEM]: its texts speak to the viewer, each row line to the row's own player. */
    private fun buildSummaryItem(viewer: Player, rows: List<LeaderboardRow>): ItemStack {
        val stack = baseStack(viewer)
        val meta = stack.itemMeta ?: return stack
        meta.displayName(text(entry.summaryName.get(viewer, context), viewer, emptyMap()))
        val lore = summaryLore(entry.summaryLore.map { it.get(viewer, context) }, rows.size).map { line ->
            when (line) {
                is SummaryLine.Text -> text(line.template, viewer, emptyMap())
                is SummaryLine.Row -> {
                    val row = rows[line.index]
                    val subject = row.subject() ?: viewer
                    text(entry.summaryLine.get(subject, context), subject, row.tokens(line.index + 1))
                }
            }
        }
        if (lore.isNotEmpty()) meta.lore(lore)
        stack.itemMeta = meta
        return stack
    }

    private fun baseStack(subject: Player): ItemStack {
        val blueprint = entry.rowItem.get(subject, context)
        val stack = if (blueprint == Item.Empty) ItemStack(Material.PAPER) else blueprint.build(subject, context).clone()
        return stack.takeUnless { it.type.isAir } ?: ItemStack(Material.PAPER)
    }

    private fun text(template: String, subject: Player, tokens: Map<String, String>): Component {
        val (body, resolvers) = rowTemplate(template, tokens)
        return GuiText.parseWith(body, subject, resolvers).decoration(TextDecoration.ITALIC, false)
    }
}

/** One lore line of a single-item leaderboard, before rendering. */
internal sealed interface SummaryLine {
    data class Text(val template: String) : SummaryLine

    /** The line of the ranked row at [index] (0-based, so its rank is index + 1). */
    data class Row(val index: Int) : SummaryLine
}

private const val ROWS_MARKER = "{rows}"

/**
 * The lore plan of a single-item leaderboard: each [template] line as is, except a line holding only `{rows}`,
 * which becomes one line per ranked row. Without such a line the rows go at the end, so a lore written as a plain
 * header still shows the ranking.
 */
internal fun summaryLore(template: List<String>, rowCount: Int): List<SummaryLine> {
    val rowLines = List(rowCount) { SummaryLine.Row(it) }
    if (template.none { it.trim() == ROWS_MARKER }) return template.map { SummaryLine.Text(it) } + rowLines
    return template.flatMap { if (it.trim() == ROWS_MARKER) rowLines else listOf(SummaryLine.Text(it)) }
}

/**
 * The player a row's content speaks about, or `null` when the row has no online player behind it —
 * a world or group row, or a ranked player who has since gone offline. Callers fall back to the viewer.
 */
private fun LeaderboardRow.subject(): Player? = subjectUuid()?.let(Bukkit::getPlayer)

/** Identity a row's content speaks about; world and group rows have none. Pure, so it is unit tested. */
internal fun LeaderboardRow.subjectUuid(): UUID? = when (key) {
    is LeaderboardRowKey.Player -> key.uuid
    is LeaderboardRowKey.Source -> key.playerId
    is LeaderboardRowKey.World, is LeaderboardRowKey.Group -> null
}

/** A source row keeps its plain texts: they are ranked as they are, and escaped by [tokens] only for the rows that get shown. */
internal fun LeaderboardSourceRow.toRow(): LeaderboardRow = LeaderboardRow(
    key = LeaderboardRowKey.Source(key, playerId),
    name = name,
    score = score,
    scoreText = scoreText,
    values = values,
)

/**
 * The tokens of a displayed row, as plain text. Their values come from player data (names, profile labels of a source, a world name),
 * so they are never read as MiniMessage: [rowTemplate] hands each one to the render as a literal.
 */
internal fun LeaderboardRow.tokens(rank: Int): Map<String, String> = buildMap {
    put("{rank}", rank.toString())
    put("{name}", name)
    put("{score}", scoreText)
    put("{score_raw}", score.toString())
    put("{group}", groupId?.id.orEmpty())
    put("{world}", world?.let { it.displayTokenName() }.orEmpty())
    factScores.forEach { (factId, value) -> put("{score_$factId}", value.toString()) }
    // Explicit receiver: inside buildMap a bare `values` is the map being built.
    this@tokens.values.forEach { (valueKey, value) -> put("{value_$valueKey}", value) }
}

private fun World.displayTokenName(): String = runCatching {
    Bukkit.getWorld(UUID.fromString(identifier))?.name
}.getOrNull() ?: identifier

/**
 * [template] with each `{token}` it uses swapped for a `<gui_row_N>` tag, and the resolvers that give those tags their value as literal
 * text (never MiniMessage). The author's own tags stay interpreted.
 */
internal fun rowTemplate(template: String, tokens: Map<String, String>): Pair<String, List<TagResolver>> {
    val resolvers = mutableListOf<TagResolver>()
    val body = tokens.entries.fold(template) { text, (token, value) ->
        if (!text.contains(token)) return@fold text
        val tag = "gui_row_${resolvers.size}"
        resolvers += Placeholder.unparsed(tag, value)
        text.replace(token, "<$tag>")
    }
    return body to resolvers
}
