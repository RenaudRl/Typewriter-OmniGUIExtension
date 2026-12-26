# Typewriter-OmniGUIExtension

> Advanced menu system for Typewriter — 10 layout engines, 24 inventory types, persistent storage, and full MiniMessage support.

![Java Version](https://img.shields.io/badge/Java-21-orange)
![Target](https://img.shields.io/badge/Target-Paper-blue)
![Typewriter](https://img.shields.io/badge/Typewriter-0.9.0--beta--177-purple)

## Overview

**OmniGUIExtension** is the central menu system for the Typewriter ecosystem. It provides:

- **10 layout engines** — Simple, Scrollable, Flex, Frame, Paginated, Composite, Book, Merchant, Storage, Leaderboard
- **24 inventory types** — Chest, Anvil, Enchanting, Smithing, Merchant, Book, and more (`GuiType`)
- **Persistent item storage** — Per-player or group-based with accumulation/progress tracking
- **Scrollable multi-frame dashboards** — Independent scrollable zones with custom navigation buttons
- **Full MiniMessage formatting** — Colors, gradients, hover/click events in titles, names, and lore
- **Storage placeholders** — `{stored_name}`, `{stored_amount}`, `{stored_max}` for dynamic slot display
- **Configurable click actions** — 9 click types (LEFT, RIGHT, SHIFT, DOUBLE, DROP, SWAP_OFFHAND...) per storage action
- **Grid pattern system** — `count`/`direction`/`gap`/`repeatY` for efficient slot positioning

The current release also provides reusable addressable views: declare `views`, use
`@view` frame placeholders, and tag tabs with `view:<id>`. View changes are handled
without closing the inventory and can optionally participate in the history stack.

## Installation

1. Download the latest JAR from [Releases](https://github.com/RenaudRl/Typewriter-OmniGUIExtension/releases)
2. Place it in `plugins/Typewriter/extensions/`
3. Restart your server

### Requirements

| Dependency | Required | Notes |
|:---|:---|:---|
| [Typewriter](https://github.com/gabber235/Typewriter) | ✓ | Engine `0.9.0-beta-178`, Paper server |
| PacketEvents | Only for `extendToPlayerInventory` | Already required by Typewriter |

The extension is published as module `renaud:GuiAndDialogs`; other extensions (Shops, Quest Codex)
declare it as a dependency.

### Using CraftEngine

We recommend setting this in CraftEngine's `config.yml`, then restarting:

```yaml
network:
  intercept-packets:
    container: false
    item: false
```

With these set to `true`, CraftEngine reads `<shift>` and `<image>` tags inside every container title
(`container`) and every item name and lore (`item`) after OmniGUI has built them, including text that
came from a placeholder. A player whose name, prefix or guild name contains `<shift:-300>` could then
shift the whole title of a menu, or the name of an item in it. OmniGUI inserts placeholder values as
plain text, but it cannot stop a later rewrite of the packet.

OmniGUI does not need the interception: its own glyphs and shifts are already in the pack, and
CraftEngine items keep their model and name with `item: false` (checked with CraftEngine 26.9). The
trade-off is that CraftEngine tags written in the titles and item texts of other plugins are no
longer interpreted.

## Entries

| Entry | Id | Role |
|:---|:---|:---|
| Open GUI | `open_gui` | Action that opens a menu (layouts, views, sounds) |
| GUI Extension Configuration | `gui_config` | Extension-wide configuration |
| GUI Global Settings | `gui_settings` | Default sounds (`audioDefaults`), default scroll arrows (`scrollArrows`), storage click bindings, skill tree connectors |
| GUI Storage | `gui_storage` | Artifact backing the persistent `storage` slots |
| GUI Leaderboard | `gui_leaderboard` | Fact-backed ranking source for `leaderboard` layouts |
| GUI Leaderboard Population | `gui_leaderboard_population` | Artifact keeping the last known values of offline players |

## Default sounds and scroll arrows

- **`audioDefaults`** (`gui_settings`) is a fallback: a sound left empty on an `open_gui` action
  (open, close, scroll, click) is taken from it, sound by sound. A sound set on the action always wins.
- **Scrollable layouts** get default arrows while `showDefaultButtons` is on (the default): one per
  scroll direction that has no `buttons` entry, shown only when the content can scroll that way and
  never on an occupied cell. Set `showDefaultButtons` to `false` to get no arrows.
- **`defaultStep`** (scrollable layout, minimum 1) sets how many slots or lines a default arrow scrolls.
- **`scrollArrows`** (`gui_settings`) customizes the default arrows: each element has `direction`,
  `item`, `name`, `x` and `y`; a field left empty keeps the default.

## Quick Start

Create an `open_gui` entry in your Typewriter page:

```json
{
  "type": "open_gui",
  "guiType": "CUSTOM",
  "size": "SIZE_27",
  "title": "<gold>My Menu",
  "mainLayoutId": "main",
  "layoutPool": [
    {
      "case": "simple",
      "value": {
        "id": "main",
        "items": [
          {
            "x": 4, "y": 1,
            "item": { "case": "minecraft_item", "value": { "material": "DIAMOND" } },
            "displayName": "<aqua>Click Me",
            "lore": ["<gray>This is a button"],
            "interactionList": [
              { "type": "LEFT", "commands": ["give %player% diamond 1"] }
            ]
          }
        ]
      }
    }
  ]
}
```

## Layouts

| Layout | Description | Best For |
|:---|:---|:---|
| **Simple** | Fixed (x, y) grid with `count`/`direction`/`repeatY` | Static menus, backgrounds |
| **Scrollable** | Viewport with UP/DOWN/LEFT/RIGHT buttons | Long item lists |
| **Frame** | Multiple independent zones with per-zone scroll | Dashboards, sidebars |
| **Paginated** | Multi-page browsing with prev/next | Large collections |
| **Flex** | Automatic row wrapping and alignment | Responsive slot groups |
| **Composite** | Z-order layer stacking | Overlays |
| **Book** | Written book with MiniMessage pages | Lore, guides |
| **Merchant** | Villager trades with custom items | Shops |
| **Storage** | Persistent slots backed by a `gui_storage` artifact | Deposits, machine inputs |
| **Leaderboard** | Fact-backed ranking rows with pagination | Scoreboards, ladders |

## Slot repetition

Any item can place several slots at once instead of being copy-pasted:

```json
{ "x": 0, "y": 0, "count": 9, "direction": "right",
  "item": { "material": "GRAY_STAINED_GLASS_PANE" }, "displayName": " " }
```

| Field | Meaning |
|:---|:---|
| `direction` | `right`, `left`, `down`, `up` — **required**; without it `count`, `gap` and `repeatY` are ignored and a single slot is placed |
| `count` | Number of slots along `direction` |
| `gap` | **Step**, not a spacing: `1` = adjacent (default), `2` = one empty slot between each. Applies to both axes. `0` (what the editor writes for an untouched field) behaves as `1` |
| `repeatY` | Repeats the whole line on the axis **perpendicular** to `direction` — downwards for `right`/`left`, to the right for `down`/`up` |

Slots landing outside the grid are dropped and reported in the server console with the
layout id and the rejected coordinates. The editor warns when `count`/`gap`/`repeatY`
are set without a `direction`, and errors on an unknown `direction` value.

## Slot permissions

`viewPermission` hides a slot from anyone without the node; `clickPermission` renders it but makes
it inert. Both are opt-in, and **a blank value is not a gate**: the panel serializes an unset field
as `""`, and Bukkit resolves an unregistered node — `""` included — as operator-only, which would
hide the slot from every ordinary player. Leave them empty to gate nothing. The same rule applies
to a view's `viewPermission`.

## Extended inventory

Set `extendToPlayerInventory` on an `open_gui` entry to turn the player's own 36 slots into four
extra menu rows, giving a 10-row canvas (`y` 0..9) instead of 6.

```json
{ "type": "open_gui", "guiType": "CUSTOM", "extendToPlayerInventory": true }
```

The projection is **client-side only**: the real inventory is never written to, and its contents
are restored the moment the menu closes. Clicks in the bottom band are treated as menu controls —
items can never be picked up there, whatever `allowPickup` says.

Requirements and caveats:

- `guiType` must be `CUSTOM`, with a 6-row (54-slot) size — the projected rows are added on top.
- PacketEvents must be present at runtime (Typewriter already requires it).
- A root layout whose id ends with `_extended` enables this on its own, so a shared shell can ship
  a normal and an extended variant without every menu repeating the flag.

## Storage

```json
{
  "x": 2, "y": 1,
  "item": { "case": "minecraft_item", "value": { "material": "CHEST" } },
  "displayName": "<green>✦ <white>{stored_name}</white> ✦",
  "lore": ["<aqua>Stored: <white>{stored_amount}/{stored_max}</white>"],
  "storage": {
    "entry": "my_storage",
    "maxAmount": 64,
    "forceStorage": true
  }
}
```

### Storage Placeholders

| Placeholder | Description |
|:---|:---|
| `{stored_name}` | Display name of the stored item |
| `{stored_amount}` | Current count (0 if empty) |
| `{stored_max}` | Max capacity (`∞` if unlimited) |

### Click Configuration

| Action | Default Click | Configurable |
|:---|:---|:---|
| Place one | `LEFT` | `gui_settings.placeOneClick` |
| Place all | `SHIFT_LEFT` | `gui_settings.placeAllClick` |
| Take one | `RIGHT` | `gui_settings.takeOneClick` |
| Take all | `LEFT` | `gui_settings.takeAllClick` |
| Take stack | `SHIFT_RIGHT` (cursor empty) | `gui_settings.takeStackClick` |
| Fill from inv | `SWAP_OFFHAND` | `gui_settings.fillFromInvClick` |
| Drop all | `DROP` | `gui_settings.dropAllClick` |

`dropOnClose` is independent from these bindings. When enabled on a storage slot, any content still
stored is dropped at the player's location on Escape, a real close, or disconnect. Menu-to-menu
transitions do not trigger the drop. A `SHIFT_RIGHT` with an item on the cursor deposits the
compatible stack; with an empty cursor it keeps the take-stack behavior.

## Placeholders in texts and commands

**Texts** (title, item name and lore, book page, dialog buttons, leaderboard rows): the tags you write
(`<red>`, `<shift:-300>`, `<gui_line>`) are interpreted; the VALUE of a PlaceholderAPI placeholder or of a
leaderboard token (`{name}`, `{value_x}`) is inserted as plain text and is never read as MiniMessage. A prefix
`<shift:-300>` or `<click:run_command:...>` therefore shows as typed. `&` codes, `&#rrggbb` and `§` codes of a
placeholder value are still honoured. A packet plugin that rewrites item or title text afterwards (CraftEngine
interception, see above) can still read tags in the final text: OmniGUI cannot prevent that.

**Button commands** (`commands` of an interaction) are run by the console. Each `%placeholder%` is filled one at a time;
your command text is never changed. In every value, line breaks and control characters are removed. If a value
holds a space or one of `@ ; " ' \ { } [ ] § &`, the command is NOT run (the other actions of the click still
are) and the console shows one warning naming the placeholder. A vanilla name (`A-Z a-z 0-9 _`) always passes. A
command run as the player (none today) would take the value as is, after the line-break rule. `gui:` commands and
commands of a registered handler are not sent to the console and are not checked.

**Input dialog commands** (`onInputCommands` of an `input`) are run by the console too. `%player%` is filled first,
then every `{input}` with the text the player typed, under the same rule: line breaks and control characters are
removed, and a text holding a space or one of `@ ; " ' \ { } [ ] § &` makes that command NOT run (the other commands
and the triggers of the input still are). The console shows one warning per command naming `{input}`, never the
typed text, and the player receives the snippet `content.omnigui.input.refused` (editable in `snippets.yml`).

## Fact leaderboards

Create one `gui_leaderboard` entry and reference it from a `leaderboard` layout in an `open_gui`
`layoutPool`. The entry accepts several `ReadableFactEntry` references and can rank by `PLAYER`,
`WORLD`, or a selected Typewriter `GROUP`. Set the optional `population` reference to a
`gui_leaderboard_population` Artifact to retain the last known values of offline players. The
official engine is not modified: the extension refreshes this snapshot while players are online
and on quit, then merges it with live values when rendering.

The `group` field is a native Typewriter `Ref<GroupEntry>`. The optional `worlds` field is a list of
native `Var<Position>` selectors, so several worlds can be selected through variables; an empty
list means every world. Positions are retained in the snapshot, while `WORLD` aggregation uses
their native `World` value. Useful row tokens are `{rank}`, `{name}`, `{score}`, `{group}`,
`{world}` and `{score_<fact_id>}`. Set `autoRefreshTicks` on the `open_gui` entry when the facts
must refresh while the menu is open.

### Leaderboard sources

Another extension can feed a `gui_leaderboard` with its own statistics, offline players included, by
providing an entry that implements `GuiLeaderboardSourceEntry` (tag `gui_leaderboard_source`) and
returning `LeaderboardSourceRow` values from `leaderboardRows(viewer, context)`. Reference that entry in
the `source` field of the `gui_leaderboard`: the rows then come from the source (`facts`, `scope`,
`group`, `population`, `worlds` and `scoreMode` are ignored, with a warning in the log when `facts` is
also set), while `order`, `limit`, `includeZero` and the row texts still apply. Rows are ranked by their
`Long` `score`. Extra tokens: `{score}` shows the row's `scoreText`, `{score_raw}` the number, and
`{value_<key>}` the matching entry of the row's `values`. `name`, `scoreText` and `values` are plain
text: the extension escapes them before MiniMessage, so a player-chosen label cannot restyle the menu.
The source is called on the thread that renders the menu, at every refresh: it must answer from memory.
A source that throws is logged once and shows an empty list.

## Vanilla GUIs

Supports Minecraft's built-in GUI types: `ANVIL`, `ENCHANTING_TABLE`, `SMITHING`, `STONECUTTER`, `GRINDSTONE`, `LOOM`, `CARTOGRAPHY`, `MERCHANT`, `BOOK`.

## Documentation

Full documentation available at [BTC Studio Docs](https://docs.borntocraftstudio.net/extensions/free/gui/).

## Integration

OmniGUIExtension (`renaud:GuiAndDialogs`) is a **required dependency** for Typewriter extensions
that use menus. Menus are triggered from entries with the `open_gui` action.

## Building from Source

Requires **Java 21**.

```bash
git clone https://github.com/RenaudRl/Typewriter-OmniGUIExtension.git
cd Typewriter-OmniGUIExtension
./gradlew build
```

Output JAR: `build/libs/Typewriter-OmniGUIExtension-{version}.jar`

---

## 📜 Licence

**GNU General Public License v3.0 or later** — [LICENSE](LICENSE) — with a
**linking exception** for the Typewriter engine — [LICENSE-EXCEPTION.md](LICENSE-EXCEPTION.md).

| | |
|---|---|
| You may | Run it anywhere, **including on a monetised server**. Study it, modify it, use it as a base, and redistribute it — **even for a fee**. GPLv3 §4 explicitly allows charging for a copy. |
| You must | Publish the complete corresponding source of your version under GPLv3, preserve the copyright notices, and **state that you modified it and when** (§5(a)). |
| You may not | Ship a closed-source or proprietary version, relicense under stricter terms, or strip the attribution and present this work as your own — §8 terminates your rights automatically. |
| Marks | **"Born To Craft"** and **"BTC Studio"** are **not** covered by the GPL. Fork it freely, sell your fork if you like — but **rebrand it**. |

> Reselling this code is legally allowed and practically pointless: whoever buys a
> copy from you receives, under the GPL, the right to redistribute it for free.
> That is the protection — not a clause forbidding sale, which the GPL does not
> permit us to add.

### About Typewriter

This is a **third-party extension**. It uses the public extension API of the
[Typewriter](https://github.com/gabber235/Typewriter) engine by gabber235 and
contains none of its source. Born To Craft Studio is not affiliated with or
endorsed by the Typewriter project.

The engine itself is **not** free software — its licence forbids redistributing
it. **Get it from the Typewriter project, and never redistribute it**, including
inside a fork of this repository.

Full attribution, the statement of modifications required by §5(a), and the
trademark reservation are in **[NOTICE.md](NOTICE.md)**. Read it before
redistributing.

© 2026 Born To Craft Studio.
