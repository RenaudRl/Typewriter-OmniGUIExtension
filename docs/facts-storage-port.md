# Fact tiers, storage and leaderboard in the public extension

Request: the public OmniGUI must offer what the custom BTC GUI offers and the first public demo could not show:
(A) tiers that depend on a fact (`_gui_states`, per-slot criteria and modifiers, like the showcase fact
`gui_vitrine_niveau`) and (B) the storage and leaderboard layouts.

## What the custom extension does

| Feature | Custom model | Rendering |
|---|---|---|
| Slot tiers | `criteria: [{fact, operator, value}]` on a layout item (engine `Criteria`, `Ref<ReadableFactEntry>`) | slot dropped when the criteria fail (`OpenGuiActionEntry`) |
| Fact buttons | `modifiers: [{fact, operator, value}]` on a layout item (engine `Modifier`) | applied on click (`MenuClickRouter`) |
| Menu states | `_gui_states` blob: states with `conditions` (`fact` by `factKey`, `and`, `or`, `not`, `always`), `layerOverrides` keyed `x:y` or slot index, `layoutOverrides` | `StateAwareLayout`, `StateEvaluator` |
| Storage | layout `storage` -> `Ref<GuiStorageEntry>` (artifact), `groupKey`, slots | `StorageLayout`, `GuiStorageService` |
| Leaderboard | layout `leaderboard` -> `Ref<GuiLeaderboardEntry>` (facts, scope, order, row texts) | `LeaderboardLayout` |
| Showcase fact | `gui_vitrine_niveau`, a `permanent_fact` (BasicExtension) | `<typewriter_gui_vitrine_niveau>` (BTC tag) |

None of it depends on a BTC system: facts are the engine's `ReadableFactEntry` / `WritableFactEntry`, storage is an
`ArtifactEntry` owned by the extension, the leaderboard reads facts.

## Gap with the public extension (b3fee6c)

The server side is already ported, and is ahead of the custom on several points (fail-closed three-valued state
evaluation, `GuiLeaderboardSourceEntry`, storage progress texts in `gui_settings`). The editor front is the shared
one: item `criteria` / `modifiers`, storage and leaderboard layout fields are drawn from the entry blueprints
("All Typewriter fields"), the States panel runs in the public profile. Nothing is gated on the BTC profile.

What is missing:

1. **Validation of the references.** A criteria or modifier fact, a storage `entry` or a leaderboard `leaderboard`
   that names no entry is silent: the criteria reads 0, the modifier writes nothing, the layout shows nothing.
   An empty storage `entry` is silent too (only the leaderboard had a warning).
2. **The demo.** The first public demo shipped menus only, so it could not show anything that needs a fact, a
   storage artifact or a leaderboard entry.

## Plan

1. `EntryReferenceValidator` (called by `MenuValidationService.validate`), warnings only, since the runtime
   tolerates a missing reference and an author may create the menu before the fact:
   `slot.fact.unresolved`, `storage.entry.missing`, `storage.entry.unresolved`, `storage.entry.wrongType`,
   `leaderboard.entry.unresolved`, `leaderboard.entry.wrongType`. `_gui_states` `factKey` is not checked: it may
   be a fact name, and the lookup only knows ids (the evaluator already warns once at run time).
2. `DemoPack` installs non-menu entries too: only menus (`open_gui`) go through the menu validation; an entry
   whose type no loaded extension declares (the demo fact needs BasicExtension's `permanent_fact`) is skipped and
   reported, the rest of the pack is installed. Guarantees kept: ID_TAKEN before any write, idempotence, BUSY.
3. Demo menus: a fact tier menu (buttons with modifiers, slots with criteria, a `_gui_states` state on the
   fact), a storage menu (`gui_storage` artifact) and a leaderboard menu (`gui_leaderboard` on the demo fact).

## Not portable

| Custom feature | Reason |
|---|---|
| `<typewriter_gui_vitrine_niveau>` tag in texts | BTC MiniPlaceholders tag; the public demo uses the engine's PlaceholderAPI expansion `%typewriter_<fact id>%`. |
| A fact entry shipped by OmniGUI | Concrete fact types live in BasicExtension (official). OmniGUI does not duplicate them; the demo fact is a `permanent_fact` and is skipped without BasicExtension. |

## Fixed on the way: per-player storage

The storage `groupKey` default `%player_uuid%` was a `Var<String>` read as is: without PlaceholderAPI and its Player
expansion the key stayed literal and every player shared one storage. `StorageGroupKey` now replaces
`%player_uuid%` with the player's UUID itself, then lets PlaceholderAPI resolve the rest. A storage published before
this fix under the literal key keeps its items in the artifact, but no player reads that key any more.

## Demo entries

| Entry | Type | Role |
|---|---|---|
| `omnigui_demo_level` | `permanent_fact` (BasicExtension) | The demo fact; skipped and reported when BasicExtension is not loaded. |
| `omnigui_demo_chest` | `gui_storage` | Artifact of the storage menu, fixed `artifactId`. |
| `omnigui_demo_board` | `gui_leaderboard` | Online players ranked by the demo fact, zero included. |
| `omnigui_demo_fact_tiers` | menu | Level shown by `%typewriter_omnigui_demo_level%`; buttons -1, +1, x2, reset (slot `modifiers`); three tier slots on one cell (slot `criteria`); state `master` (level >= 20) overrides that cell; `autoRefreshTicks` 10 with `autoRefreshTitle`, since the slot criteria are only read when the menu is rebuilt. |
| `omnigui_demo_storage` | menu | 7 storage slots, `groupKey` `%player_uuid%`. |
| `omnigui_demo_leaderboard` | menu | `leaderboard` layout 9 x 3 with previous and next buttons. |

All six sit on the demo page, which is a `sequence` page: the engine loads every entry of a page whatever its type.
