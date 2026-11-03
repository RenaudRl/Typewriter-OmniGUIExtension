# Changelog

## 0.22 — 2026-11-04

- Added: `gui_leaderboard` `display: SINGLE_ITEM` shows the whole ranking on one item. Its lore (`summaryLore`) lists
  one `summaryLine` per ranked row where a line holds only `{rows}`; `summaryName` names the item and `limit` sets the
  number of lines. `ROWS`, the default, keeps one item per row.
- Fixed: a `gui_leaderboard` created in the web editor started with empty row texts and a limit of 0; it now starts
  with the documented defaults.
- Compatibility: extensions built against 0.21 (Dungeon, Shops, Quest Codex, Numerical Storage) run on 0.22 unchanged.

## 0.21.1 — 2026-10-31

- Fixed: the web editor failed with `crypto.randomUUID is not a function` when opened over plain HTTP from another
  machine (browsers only provide it over HTTPS or on `localhost`). Adding buttons, layers or frames and talking to
  the server work again.

## 0.21 — 2026-10-30

Summary:

- New visual web editor (`/tw omnigui editor`): a one-time link opens a session-bound editor served by the extension,
  with live menu requests, image upload, pack item icons and in-game testing. Off by default.
- Compiled titles: layers, nine-patch frames and the baked `<gui_viewport>` sheets, built into a GUI resource pack at
  every load and reload; open menus keep their title in step.
- Views, menu states, fact tiers, storage layouts and leaderboards, with validation warnings for references to nothing.
- Textures and glyphs from CraftEngine, ItemsAdder and Nexo: a pack plugin carries the GUI pack in its own pack
  (Nexo supported through its API); pack item icons appear in the editor.
- New Vanilla default theme drawn by code, so the jar embeds no Mojang asset.
- New demo pack: `/tw omnigui demo` writes 48 menus and the 3 entries they use into Typewriter's staging.
- Behaviour changes: menu states are three-valued (no passing state shows the base layout, an undecidable condition is
  false); PlaceholderAPI values are inserted as literal text, never as MiniMessage; console commands are refused when a
  value holds a space or a risky character.
- Recommended CraftEngine settings: `network.intercept-packets.container: false` and `item: false`, so a placeholder
  value cannot shift a title or an item after OmniGUI built it.

Detail:

### Fixed (titles)

- A text of a compiled title (`<gui_line>`) no longer shifts what follows it to the left by 3 px per space. The line
  fonts built from the vanilla alphabet listed the `space` provider after the `ascii` sheet, whose empty cell the client
  advances by 1 px where the server measured 4 (the first provider that defines a character wins). The `space` provider
  now comes first, as in the client's `minecraft:default`; the pack built at the next load or publish carries it.

### Fixed (scrollable layouts)

- The default arrow of a `scrollable` layout whose content fills the whole menu is no longer hidden. The arrow gave way
  to every slot on its cell, its own content included, so the "up" arrow at the top right never showed once the content
  had scrolled. It now covers the content of its own layout (that cell is shown one scroll step earlier or later) and
  still gives way to a slot of another layout (button, decoration).

### Fixed (contrast check)

- The `text.contrast.low` check composes each transparent pixel over the container background (`#C6C6C6`), reads an
  unfilled nine-patch centre (`ninePatchCenterMode` none, or fill off) as that background, and no longer skips a layer
  that is only partly transparent (the former 50 % coverage rule is removed).

### Fixed (menu items)

- Items without an explicit rarity no longer break menu building (`We don't have rarity!`). A button name now reads the
  rarity from the item's data component, which carries the default of its type.

### Changed (demo)

- Three demo texts that ran past the inside of their nine-patch frame are shortened (`small`, `no center`,
  `30 entries, 14 per page`), and the title layout test now fails on such a text.
- The demo's `button_hover` label is dark (`#101010`), so it passes the 4.5:1 contrast check.
- The demo draws three more pictures in code (`demo_frame`, `demo_map`, `demo_skill_tree`, written next to the theme
  textures): the nine-patch modes use a patterned frame, the scrolling viewport shows a sea chart, the viewport-in-views
  menu has a skill tree tab and a map tab, each keeping its scroll. The placeholders menu shows the server time
  (`%server_time_HH:mm:ss%`, PlaceholderAPI expansion `Server`) refreshed every second. Headings that ran past their
  box are shortened.

### Added (fact tiers, storage and leaderboard)

- The menu validation warns about a reference to nothing: a slot criteria or modifier fact (`slot.fact.unresolved`), a
  storage layout without entry or with an unknown one (`storage.entry.missing`, `.unresolved`, `.wrongType`), a
  leaderboard that names an unknown entry (`leaderboard.entry.unresolved`, `.wrongType`). Warnings only: the menu still
  opens, the criteria reads 0, the layout shows nothing.
- `/tw omnigui demo` writes 48 menus and the 3 entries they use: the fact `omnigui_demo_level` (`permanent_fact`, needs
  BasicExtension), the storage `omnigui_demo_chest` and the leaderboard `omnigui_demo_board`. New menus: fact tiers
  (buttons that change the fact, tier slots with criteria, a `_gui_states` state at level 20), a personal chest, and the
  leaderboard of the demo level, linked from the index. An entry whose type no loaded extension declares is not written
  and is named in a new reply (snippet `content.omnigui.demo.skipped`); the menus are still written.

### Fixed (storage)

- A storage `groupKey` of `%player_uuid%` (the default) is now one storage per player without PlaceholderAPI too: the
  key used to stay literal, so every player shared one storage. Items stored before under the literal key stay in the
  artifact but are no longer shown.

### Fixed (security)

- The `{input}` of an input dialog command (run by the console) follows the console rule of the button commands: line
  breaks and control characters are removed, and a typed text holding a space or one of `@ ; " ' \ { } [ ] § &` makes
  the command not run. One warning per command names `{input}` (never the typed text), and the player receives the new
  snippet `content.omnigui.input.refused`. A typed `%player%` is no longer replaced by the player's name.

### Fixed (bench pass F)

- Every menu text now takes a PlaceholderAPI value or a leaderboard token as plain text, never as MiniMessage: the
  dialog buttons and storage progress line (`GuiTexts`), the default scroll arrow name, the anvil input title and
  placeholder, and the leaderboard row names and lore (`{name}`, `{score}`, `{value_x}`...: they were escaped and then
  parsed, they are now inserted as literals). The tags the author wrote keep working. A test now fails if a source
  outside `GuiText` reads MiniMessage text again.
- Button commands: each `%placeholder%` is filled on its own; line breaks and control characters are removed from the
  value, and a console command whose value holds a space or one of `@ ; " ' \ { } [ ] § &` is not run (one warning
  names the placeholder; the other actions of the click run). See the README, "Placeholders in texts and commands".

### Fixed (bench pass E)

- A menu plays its sounds (open, close, click, scroll): the key sent to the player was the text of the sound id
  object, not a key, and the error was swallowed. They now go through the engine's own sound playback (source, track,
  volume and pitch included), and a sound that cannot play is logged once per key.
- The first editor after a restart receives its server lists (materials, sounds, worlds...): building them tested the
  500 legacy materials, which initialises Bukkit's legacy support on the server thread for more than 5 s. Legacy
  materials are skipped, the material list is prepared at server start, and a build that finished after its request
  timed out is kept for the next request. If the first request still times out, the page keeps empty lists until it
  asks again (the front is shared and unchanged).
- A PlaceholderAPI value with `&` codes or an `&#rrggbb` hex colour (a LuckPerms prefix such as `&#18a514`) is shown
  styled instead of as `#18a514` text. `§#rrggbb` and `§x§r§r§g§g§b§b` keep working, and an `&` that opens no code
  (`Fish & Chips`) stays as it is. The value is still plain text for MiniMessage.

### Fixed (bench pass D, full demo)

- The demo menus that play a sound (viewport scroll, open, close, click) open again: their sounds were written as
  bare strings and the engine refused the whole entry. An `open_gui` entry saved before with string sounds is read
  too (the sound key, with the default volume and pitch).
- A book menu opens on Paper 26: `BookMeta.pages(List)` no longer exists there (`NoSuchMethodError`).
- The brewing stand menu opens on Paper 26 ("Container data count 3 is smaller than expected 4"): it is created
  through its menu type, like the other workstations.
- A state's slot override (text, lore, material, model) is shown: the render redrew the slot from its item provider
  and erased it, so the `master` state of the fact tier demo never appeared. A state that hides a slot hides it too.
- The editor shows the icon of a pack item whose id has capitals (Nexo keeps the case of its item keys), and asks
  again for an icon found missing after 30 seconds: Nexo loads its items after the host starts and fires no event.
- An editor request whose hop to the server thread times out (5 s, a server still busy after a start or a publish)
  is answered as an error and logged; it used to end the editor's socket without a close frame (browser code 1006),
  failing every request in flight until the page reconnected.

### Changed (complete demo pack)

- `/tw omnigui demo` now writes 45 menus instead of 4: an index by category, Vanilla theme textures and nine-patches,
  title lines with PlaceholderAPI values (`%player_name%`, plus a `%luckperms_prefix%` injection check), a simulated
  camera, a scrolling viewport (alone and inside views, over the player inventory), views with history and
  breadcrumb, paginated, scrollable and flex layouts, click types, permissions, cooldowns and sounds, a menu template,
  and one menu per container type. The four first ids are kept, so nothing is retired. The menus are written by
  `tools/demo/build-demo-menus.mjs`; `docs/demo-inventory.md` maps them to the custom showcase.
- The web editor now lists the textures of the pack folder (`generated/`, the Vanilla theme) and can draw them in a
  title: the Standalone provider gives each one the texture id the pack serves it under (`minecraft:gui/<name>.png`,
  it used to be a disk path), a character derived from its id (U+E800-EFFF, it used to shift with the folder order)
  and its real size and advance (it used to be 16 x 16).
- `gui:back` with an empty history does nothing, as the editor preview shows; it used to trigger an entry
  `menu_demo_hub` left over from an old demo.

### Fixed (bench L7, pass A)

- The demo menu `omnigui_demo_index` no longer logs a "Slot overlap" warning on first display (its second row of
  panes covered the Close button); the upload log line now reports the size written after sanitising the PNG.

### Security (review T16)

- `/tw omnigui demo` no longer deletes the entries of the page `omnigui_demo` whose id merely starts with
  `omnigui_demo_` (the editor builds a menu id from its name, so a menu named "OmniGUI demo shop" was removed); only an
  id of the explicit `RETIRED_IDS` list (empty in v1) is ever removed. The command answers "busy" while Typewriter
  publishes, and the editor drops its cached page list after a run.
- A PlaceholderAPI value that lands inside a tag argument (`<color:%c%>`, or after a literal `<` in a title) is kept
  only if it is a plain word (`[A-Za-z0-9#_.+-]*`), otherwise it is dropped: `<shift:N>`, `<gui_line>` and a closing
  `>` could pass the previous escaping.
- Placeholders with a space (`%some placeholder%`) are resolved in titles again, as PlaceholderAPI does.
- Book pages, item names and lore of `open_gui` now go through the same safe text path as titles: a PlaceholderAPI value
  such as `<click:run_command:'/op x'>` is shown as text and can no longer run a command when the reader clicks it.
- The default textures are written to a temporary file then moved, and a link found in place of a texture is no longer
  followed (nothing is written through it).
- An ItemsAdder namespace folder that is a link (symbolic link or junction) is refused even when it points inside the
  data folder, as its documentation said.
- A failing Typewriter jar logs one warning for its material icons, then stays silent until a read works again.
- The demo menu "Menu styles" no longer sets `allowPickup` on its NETHER_STAR: the item could be taken endlessly.

### New (Vanilla default theme and demo pack)

- The standalone pack now starts from a Vanilla theme: the base textures (button, hover, padding 1 and 8, background,
  arrows, slot highlight, tilemap grid) are drawn by code (`VanillaTheme`), so the jar embeds no texture and no Mojang
  pixel. A texture file already in the assets folder is never overwritten, so existing servers keep theirs. The BTC theme
  stays reserved for the BTC server. Each texture can be replaced from the editor (custom images).
- New command `/tw omnigui demo`, permission `typewriter.omnigui.demo`: writes a demo pack (page `omnigui_demo`, four
  menus `omnigui_demo_*`: hub, text styles, views and navigation, hopper) into Typewriter's staging, through the
  engine's staging API. It validates the menus first, writes nothing if one has a blocking error or if an id is already
  used on another page, and publishes nothing: the admin publishes, then runs `/tw trigger omnigui_demo_index`. Running
  it again rewrites only its own entries (identical ones are left untouched, stale `omnigui_demo_*` ones are removed,
  other entries of the page are kept). Replies are editable snippets `content.omnigui.demo.*`.
- The editor and the command share one staging lock: a command run during an editor save answers "busy" instead of
  waiting.

### New (title injection)

- `TitleCompiler.compile(definition, viewport, viewer)`: parses the raw title template for the player, so a
  PlaceholderAPI value (guild name, nickname) is inserted as text and can no longer inject `<shift>`, `<font>`,
  `<gui_line>` or `<gui_viewport>`. Extensions must pass the raw template in `rawTitle` and stop pre-substituting
  PlaceholderAPI. Open sessions already render this way; the two-argument `compile` is unchanged.
- `open_gui`: the menu title no longer pre-substitutes PlaceholderAPI. `MenuDefinition.rawTitle` now holds the raw
  template and the fallback `title` is parsed with `GuiText.parse`, so a nickname or guild name can no longer inject
  `<shift>`, `<font>`, `<gui_line>` or `<gui_viewport>` into the title (book and merchant titles included).

### New (editor: button types)

- OmniGUI registers the `view:` button-type contribution itself (extension id `GUI-Views`, prefix `view:`, free-form):
  any menu that carries views offers its view tabs in the editor and `view:<id>` is a known type, without an
  extension having to declare it. `strictButtonTypes` is unchanged (off).
- A button-type contribution that throws (`appliesTo`, or a provider's `contributions()`) is now logged at SEVERE with
  its extension id (or provider class) instead of being swallowed; the others are unaffected. The registration
  contract for extensions is documented on `ButtonTypeRegistry`. No API change.

### New (editor: vanilla menu textures)

- The editor paints a menu's container background (`assets/minecraft/textures/gui/container/*.png`, `gui/book.png`) with
  the texture the server's resource pack replaces it with, instead of the Mojang one. `fetchVanillaOverrides` (it
  always answered "nothing repainted") now answers `{"overrides":{"generic_54.png":"gui/container/generic_54",…},"success":true}`:
  only the keys a pack replaces; an absent key makes the front fall back to the client jar, then to its embedded copy.
  New route `GET /vanilla-textures?path=<path>` serves that PNG. No capability is announced: the front asks
  unconditionally and treats an empty answer as "nothing replaced".
- Sources, first usable PNG wins: the pack OmniGUI sends itself (its Standalone zip, only while OmniGUI sends it; when
  CraftEngine, Nexo or ItemsAdder carries the GUI content, their pack is what players get), then CraftEngine, Nexo,
  ItemsAdder through the readers of the item icons (same confinement, links refused, zip entries read by exact name).
  Only the path the client reads (`gui/container/<name>`) counts: the pre-1.20.2 `gui/<name>` repaints nothing in game.
- Same guards as `/item-textures`: session cookie (401), foreign Origin (403), Host (421); `path` is compared whole with
  a fixed list of 17 paths (no path is ever resolved from it), else a bare 404; a PNG with a valid signature and a header
  within 1024 x 1024, at most 256 KiB; `Cache-Control: private`, `nosniff`, no CORS; at most 4 lookups at once per session
  (429), counted apart from the item icons so a page of icons cannot refuse the menu background.

### New (editor: pack item icons)

- New route `GET /item-textures?id=<namespace:path>` of the web editor: the 2D icon (PNG) of a custom item of
  CraftEngine, Nexo or ItemsAdder, read from the plugin's generated pack or resource folder (item model, then
  its `layer0` texture). The session cookie (401) and the Origin (403) are checked in the handler; the id must
  match `^[a-z0-9_.-]{1,64}:[a-z0-9_./-]{1,128}$` without `..` before any plugin is asked; the answer is a PNG
  of 64 KiB at most with a valid signature and `Cache-Control: private`, otherwise a bare 404 (no listing, no
  reason). No path comes from the client: files are read from fixed folders and archives, links are refused.
- `/api/health` announces the capability `icons.pack-items` when at least one of these plugins is enabled and
  its API was found by reflection (an absent plugin or a missing class is "no reader", never an error). Plugins
  are resolved once at host start, so one enabled later is seen after a reload.
- Answers are kept in a bounded memory cache (1024 entries, found and not found); a read error or a plugin
  failure is not cached.
- Hardening of the route: a PNG is served only if its `IHDR` announces at most 1024 x 1024 pixels (a 64 KiB file
  announcing 30000 x 30000 is a 404, like any other refusal); a session has at most 4 lookups running at once
  (the next gets a 429; an answer already in memory does not count); a pack archive is opened once per lookup, and
  a source that cannot be read is logged once, not once per request; pack archives (`pack.zip`, `generated.zip`)
  and the `pack/` folder of Nexo and the `contents/` folder of ItemsAdder must stay under the plugin's data folder,
  symbolic links and Windows junctions on the way (a linked `contents/` included) are refused; the plugin manager is asked before the host hops to the IO dispatcher, never from an IO thread.

### New (resource pack)

- At every load and reload the extension builds the GUI resource pack from the published pages, off the game
  threads: the `gui:*` title fonts (compiled glyphs, `<gui_line>` fonts), the nine-patch bitmaps and the
  baked `<gui_viewport>` sheets. Until now nothing wrote them, so such titles showed missing characters.
  The pack is written to `gui/packs/gui-pack.zip` (reproducible: unchanged content, unchanged bytes) and the
  viewport frames are published once it is written. No Mojang asset is embedded.
- New `gui_config` fields, all with defaults: `packAssetsFolder`, `packOutputFile`, `packDescription`, and
  the optional hosting `packHostingEnabled` (off by default: it opens a port), `packHostingBindAddress`,
  `packHostingPort`, `packPublicUrl`, `packSendOnJoin`, `packPrompt`, `packRequired`. When hosting is on,
  the pack is served at `/pack.zip` and `/pack.sha1` and sent to players with the resource-pack stack
  (`sendResourcePacks`), so a pack plugin's own pack is not replaced.
- New action entry `send_gui_pack`: sends the pack to the player when the admin wants (with `packSendOnJoin`
  off it is the only way). `packPrompt` is now a variable (`Var<String>`), resolved for each player with
  PlaceholderAPI; its values are inserted as plain text. A `packPublicUrl` with credentials, a query or a
  fragment is refused. `packAssetsFolder` and `packOutputFile` must sit under `gui/` (the output ends in
  `.zip` and is not inside the assets folder), or the default is used.
- The pack host is a small bounded server (no JDK `httpserver`): three new `gui_config` fields,
  `packHostingMaxConnections` (64), `packHostingMaxConnectionsPerIp` (8, an IPv6 /64 counts as one) and
  `packHostingExchangeTimeoutSeconds` (120). `packHostingBindAddress` must be an IP address, not a name; behind
  a reverse proxy set it to 127.0.0.1 and limit connections there. A failed rebuild keeps serving the pack
  already on disk, and so does the host while the rebuild runs.
- `pack.mcmeta` declares resource pack formats 46 (1.21.4) to 97 (26.3), with `pack_format`/`supported_formats`
  for clients before 1.21.9 and `min_format`/`max_format` for the later ones (it was format 34 before).
  Nine-patch bitmaps no layer uses any more are deleted from `gui/assets/ninepatch/`.
- A resource pack plugin that is enabled (CraftEngine 26.9.1+, Nexo 1.28+, ItemsAdder 4.0.17+) now carries the
  GUI pack in its own pack, without being modified: CraftEngine and Nexo take the zip through their public
  events, ItemsAdder through files dropped in `contents/omnigui/resourcepack`. OmniGUI then neither hosts nor
  sends anything. The provider is picked automatically (CraftEngine, Nexo, ItemsAdder, else Standalone) or
  forced with the new `gui_config` field `packProvider`; a forced plugin that is not enabled falls back to
  the automatic choice with a warning. A plugin enabled or disabled later restarts the choice.
- When the GUI content changed, OmniGUI asks the pack plugin to rebuild (`craftengine reload pack`,
  `nexo reload pack`, `iazip`), once per content and grouped, on the console through the global scheduler;
  `packRebuildAutomatically` is on by default; a rebuild sends the pack again to every player online, so turn it
  off to have the command only logged for the admin. A reload that changes nothing never asks again; a pending rebuild is cancelled at stop and asked again at the next load. The content carries a
  stamp, `assets/gui/omnigui.fingerprint`, read back from the pack the plugin built; a pack that still lacks
  the content is reported, never rebuilt in a loop.
- ItemsAdder: OmniGUI only touches the files it wrote. They are listed in `contents/omnigui/resourcepack/.omnigui-owned`;
  a file of another pack at the same path is kept (with a warning) and never deleted, and a non-empty
  `contents/omnigui` without that list is left alone with a warning instead of being taken over. Symbolic
  links and Windows junctions on the way are refused. When another provider is chosen, the listed files are
  removed (run `/iazip` afterwards); nothing is done if ItemsAdder is gone. An asset path the pack cannot hold
  (`:`, `\`, leaving the folder) is reported once instead of skipped silently.
- Nexo is read by reflection: it is no longer a compile dependency, so a Nexo update cannot break the build.
  A pack plugin whose event class is missing (too old a version) is reported and Standalone is used instead.
- The glyphs of CraftEngine, Nexo and ItemsAdder are registered for titles. CraftEngine glyphs are measured from
  their textures as the client does (they used to be a fixed 16 pixels), every cell of a sheet is a glyph, offset
  characters advance by their offset, and a glyph sheet keeps its cut when a title glyph is moved to another
  height (the cut was lost before: the whole sheet was squashed into one cell). Nexo and ItemsAdder glyph readers
  use the real plugin API; Oraxen is no longer detected through guessed class names. Glyph widths are read
  again when ItemsAdder or CraftEngine finish loading (the pack itself follows at the next load).

### New (live title)

- An open menu now keeps its compiled title in step without reopening the inventory: a view change or a
  `gui:viewport` scroll resends it, and only when it really changed. The title is sent as the compiled
  Component, so its fonts, `<shift>` and images survive; the former update went through legacy text and
  dropped them. Needs PacketEvents (already required by Typewriter): without it the title is left as
  opened (logged at startup) rather than sent as legacy text.
- New `open_gui` fields `autoRefreshTitle` (default OFF, so existing menus behave as before) and
  `autoRefreshTitleMinTicks` (default 10, minimum 1). With `autoRefreshTicks` above 0 and `autoRefreshTitle`
  on, the menu is rebuilt at each refresh, so names, lore and placeholders (a timer in the title) are
  re-resolved, and a changed title is resent at most every `autoRefreshTitleMinTicks` ticks. Scroll, page and
  forced state are kept. Instance state of a rebuilt layout restarts with it: for example the
  once-per-cause warnings of `LeaderboardLayout` (`reportedFailures`) are repeated after each rebuild.
  A menu with `autoRefreshTitle` off keeps the older refresh (items re-resolved through their providers);
  a `<gui_viewport>` title it carries is resent at most every `autoRefreshTitleMinTicks` ticks too, except
  right after a `gui:viewport` scroll, which is immediate.
- When the resource pack is rebuilt (load, reload, published page), open menus whose title shows a viewport
  are repainted so they pick up the new frames.

### New (editor host)

- A web editor host, off by default, configured in `plugins/Typewriter/gui_editor.yml` (written with its defaults at
  the first load): `editor.enabled` (false), `editor.bind` (127.0.0.1, an IP address), `editor.port` (8082),
  `editor.auth-token` (left empty, a random 256-bit token is generated and written there, never logged),
  `editor.public-url`, `editor.allowed-hosts`. These names are provisional until the release. The file is not an
  entry on purpose: an editor session must not be able to move the bind address or read the token.
- `/tw omnigui editor` (permission `typewriter.omnigui.editor`, in game only) sends a one-time link
  `<public-url>/#code=…`, valid 60 s. The code sits in the URL fragment, so no proxy log or link preview sees it,
  and only `POST /api/session` consumes it; it sets the session cookie (HttpOnly, SameSite=Strict, Path=/, 12 h, lost
  at reload). The long token goes through the same POST, never in a URL; `?token=` is ignored. `DELETE /api/session`
  closes the session. The replies are snippets (`content.omnigui.editor.*`).
- Irreversible once released: behind an https `public-url` the cookie is named `__Host-omnigui_session` (Secure,
  Path=/, no Domain, so no subdomain can plant one); over plain local http it is `omnigui_session`.
- Irreversible once released: `public-url` must be an origin dedicated to the editor, `scheme://host[:port]` (one
  trailing slash tolerated). A path (`https://panel.example.com/editor`), credentials, a query or a fragment keep the
  editor off with a warning; left empty, links use the bind address. A plain-http `public-url` to another machine is
  warned about (token and cookie in clear).
- Every request is checked: at most 64 at once (503); `Host` must be a loopback name, the bind address (an IPv6 one in
  the compressed form a browser sends), the `public-url` host or an `allowed-hosts` entry (421 otherwise, DNS
  rebinding); `Origin` must be exactly the `public-url` origin or `http://<Host>` (port 80 when `Host` has none) on
  POST, DELETE and any WebSocket upgrade whatever its path (403); `X-OmniGUI-Request: 1` is required on POST and
  DELETE; a WebSocket upgrade needs the session cookie before the upgrade, and the socket handler checks both again;
  a non-canonical path (`//`, `%`, `.` or `..` segment, trailing slash) is 404. Failed long-token attempts are limited
  to 10 a minute per address (an IPv6 /64 counts as one) and 30 in all (429); one-time codes and successful logins
  are not counted. The session body is limited to 4 KiB (413), a WebSocket message to 1 MiB (fragments added up, then
  the socket is closed with 1009), WebSockets to 8. Only a POST, a DELETE or a WebSocket upgrade holds one of the 64
  permits, and one address group (an IPv6 /64 counts as one) holds at most 8 of the POST and DELETE ones, so a client
  that never sends its body cannot keep the others out (503); a body that does not arrive in about 2 s ends with 408.
  Every answer carries a strict `Content-Security-Policy`, `X-Content-Type-Options: nosniff` and
  `Referrer-Policy: no-referrer`.
- Routes: `GET /api/health` (`{"status","api","authenticated","capabilities"}`, the capability list being exhaustive:
  `auth.session`, `assets.upload`, `menus.test-in-game`, `states.three-valued` (the front previews state conditions
  with the engine's three-valued rules), and `icons.typewriter` when the icons below are available),
  `POST|DELETE /api/session`, `GET /ws`, the routes below, and the editor front from `omnigui-editor/` in the jar, read once at start (a minimal page until it is
  bundled). No debug route, and the pack stays on its own port.
- The host stops at the extension's shutdown and when the Typewriter plugin is disabled, so the port is released at a
  reload and at a server stop alike.

### New (editor requests)

- The editor socket now serves the editor's requests (it only echoed before): one text message
  `{"id","type","payload"}` gets one `{"id","ok","data"}` or `{"id","ok":false,"error"}`. Types: `fetchGuiAssets`,
  `fetchGlyphWidths`, `fetchStatus`, `deleteAsset`, `fetchMenuList`, `createMenu`, `updateMenu`, `patchMenu` (JSON Patch
  with `test` guards, so two editors never overwrite each other), `deleteMenu`, `publish`, `fetchEntryTypes`,
  `fetchEntrySchemas`, `fetchEntriesByType`, `fetchAllEntries`, `fetchVocabulary`, `fetchMenuStates`, `fetchMenu`,
  `migrateMenu`, `fetchButtonTypes`, `fetchVanillaOverrides` (see "editor: vanilla menu textures"), `fetchOnlinePlayers`,
  `testMenuInGame`. Not carried over: `exportPack` (the pack is built by the extension), `fetchPerfStats`, and
  `uploadAsset`, which became a route of its own. A request that is not JSON, nests deeper than 64 levels (checked in
  a stream before any tree is built), has no type or an unknown one gets an error answer, never an exception.
- Every read and write of Typewriter's staging goes through one lock: a save never interleaves with another save or
  with a publish, and a request that waits more than 30 s answers `{"error":"busy"}`. A publish reloads Typewriter
  and so stops the editor host; it now answers `{"success":true,"reloading":true}` BEFORE that, and the editor
  reconnects. Menu validation errors answer `{"error":"validation"}`, a stale patch `{"error":"conflict"}`.
- `POST /api/assets/custom/{id}` (`id` of `[a-z0-9_]{1,64}`, body = the raw PNG, no multipart, no base64) imports an
  image. It needs the session cookie, the own `Origin` and `X-OmniGUI-Request: 1`; the answer comes first from the
  first 24 bytes (PNG signature and `IHDR`, at most 1024 x 1024, nothing is decoded), the body is then read up to 5 MiB:
  200 `{"success","name","id","previewUrl"}`, 400 `INVALID_NAME`, 401, 408, 409 `NAME_COLLISION`, 413 `TOO_LARGE`,
  415 `NOT_PNG`, 422 `BAD_DIMENSIONS`. Every open editor is then pushed `{"event":"guiAssetsUpdate","data":...}`.
- `GET /textures?id=<asset id>` and `GET /assets/custom/<name>` serve the previews (`image/png`,
  `Cache-Control: private`). Both check the session cookie in their own handler and refuse a foreign `Origin` (403);
  an id other than `[a-z0-9_.:/-]{1,64}` without `..` is 404 before any provider is asked.
- `GET /materials/{id}.png` serves the vanilla material icons of the editor's slots, read from Typewriter's own jar
  (`web/assets/assets/materials/`, through the class loader of the Typewriter plugin resolved once at start): OmniGUI
  embeds none. Same cookie and `Origin` checks as the other images; `id` of `[a-z0-9_]{1,64}` and the `.png` suffix or a
  bare 404, no listing; `Cache-Control: private, max-age=86400`. A PNG signature and 64 KiB at most per icon; answers,
  found or not, sit in a memory cache of 4096 entries, never on disk. A `stone` probe at start decides the capability
  `icons.typewriter`: when Typewriter's jar has no such icon (shaded build, no panel) the capability is absent and
  nothing is served.
- The editor's server-side work never calls Bukkit from a Ktor thread: pack availability, the vocabulary and the
  online players are read on the global scheduler, and `testMenuInGame` opens the menu on the player's own scheduler.

### Security (editor requests)

- A slot repetition is bounded: `count` x `repeatY` above 1024 (`SlotRepetition.MAX_POSITIONS`) is not repeated, the
  slot keeps its single origin cell and nothing is allocated for it (`count: 200000000` used to exhaust the server's
  memory, at render, in the editor validation and in the migration). The editor validation reports it as the
  blocking error `slot.repetition.tooMany`. New public API: `SlotRepetition.MAX_POSITIONS`,
  `SlotRepetition.exceedsMaxPositions`.
- The editor only writes and reads in full the entries whose DECLARED type is a menu: `open_gui`, a type tagged
  `gui_menu` (`@Tags("gui_menu")`), or a type whose generated blueprint declares `layoutPool` (a list of layouts) and
  `mainLayoutId`. A menu used to be recognised by its content, so a console command sent with a `layoutPool` and a
  `mainLayoutId` was written as a menu. `createMenu`, `updateMenu`, `patchMenu`, `deleteMenu`, `migrateMenu`,
  `fetchMenu` (and the `editorId` backfill it writes), `fetchButtonTypes` and the template chain check the entry in
  staging AND the entry sent; a menu cannot change its type or its id. Refusals answer
  `{"success":false,"error":<code>,"message"}` with the codes `notFound`, `notMenu`, `typeChanged`, `idChanged`,
  `invalidId`, `idTaken`; nothing is written.
- `createMenu` requires an `id` matching `^[a-z0-9_]+$` and used by no entry of any page (a UUID with dashes is
  refused). Entries are looked up by their staging `id` only, no longer by an `entryId` field.
- `fetchEntriesByType` and `fetchAllEntries` answer references only (`id`, `name`, `type`), instead of whole entries
  (and no longer the `pageId`).
- The menu written by `createMenu`, `updateMenu` and `patchMenu` is measured as it will be stored (iteratively): deeper
  than 64 levels answers `{"error":"tooDeep"}`, larger than 1 MiB serialized `{"error":"tooLarge"}`, and nothing is
  written. Several patches of legal size could add up past the 255 levels Typewriter reads, and the page was lost at
  the next load.
- **`typewriter.omnigui.editor` amounts to console access**: a menu button can run console commands, so whoever edits
  menus can run any command. Give the permission (and the token) to trusted administrators only; the help of
  `gui_editor.yml` now says so.
- A session opened by the one-time link is bound to the UUID of the player who ran `/tw omnigui editor`; a token
  session names nobody. Before each request of a bound session (socket frame, texture, custom image, upload), the
  player is checked on the global then the player's own scheduler: online without the permission closes the session
  (socket closed 1008, HTTP 401); a check that does not answer in 5 s refuses the request (socket 1013, HTTP 503) and
  keeps the session. An offline player (whose permission cannot be read) is refused with the code `ownerOffline`
  (HTTP 503 `{"success":false,"code":"ownerOffline"}`, socket closed 1013 with the reason `ownerOffline`) and keeps
  the session, which works again once the player is back with the permission; it used to be served as if granted
  for 12 h. A banned player loses the session (socket 1008, HTTP 401). A granted or offline answer is reused for 2 s
  per session, so a burst of requests (the material icons) makes one check; a revocation therefore shows within 2 s.
- Every write by id (`updateMenu`, `patchMenu`, `deleteMenu`, `migrateMenu`, the `fetchMenu` backfill) is refused
  with `idNotUnique` when several entries of the page share the id: Typewriter's staging writes or deletes every one
  of them, and only the first was checked.
- A menu type is matched exactly: `x:open_gui` is not `open_gui`.
- `fetchMenu` answers `editorIdsWritten` (a number) when opening the menu wrote missing `editorId`s to staging; that
  write leaves an audit line `Editor audit: fetchMenu(editorId backfill) entry=<id> ...`.
- `testMenuInGame` opens the menu on the session's own player only, whatever `playerId` says: a token session, or
  another player, answers `{"success":false,"error":"not_session_owner"}`; a missing `entryId` `missingEntry`.
  Failures of the test answer stable codes (`invalidPlayer`, `playerOffline`, `notLoaded`, `openFailed`, `internal`)
  and never an exception message.
- One info line per write and per test: `Editor audit: <type> entry=<id> by=<uuid|token> result=<ok|refused>`
  (create, update, patch, delete, migrate, deleteAsset, test, upload; publish logs `result=requested` before it runs).
  The id is stripped of control characters and cut to 200 characters; no other client content is logged.
- Errors answer stable codes and keep their detail (exception message, file path, the client's own text) in the log:
  `badRequest` (a payload or patch the server refused), `internal`, `stagingFailed` (Typewriter's staging refused the
  write or the publish), in `error`; list requests keep their empty `data`. A refused upload answers
  `{"success":false,"error":<code>,"code":<code>}` (the code already sent, no `Rejected: <detail>` any more). Client
  text that reaches a log line (a patch path or op, a request type, an image name) is stripped of control characters
  and cut to 200 characters.
- Every answer of the host carries `Cross-Origin-Resource-Policy: same-origin`.
- An uploaded PNG is walked chunk by chunk (no decoding) and rewritten before it is stored: every CRC must match,
  every critical chunk must be `IHDR`, `PLTE`, `IDAT` or `IEND`, `IEND` must come last and nothing may follow it,
  otherwise `415 NOT_PNG`. The stored image keeps only those critical chunks and the rendering ones (`tRNS`, `gAMA`,
  `cHRM`, `sRGB`, `sBIT`, `pHYs`, `bKGD`, `tIME`); every other ancillary chunk (`tEXt`, `iTXt`, `zTXt`, `iCCP`,
  `eXIf`, animation...) is dropped, so an export of GIMP, Photoshop, Aseprite or Krita is accepted without its
  metadata. A kept chunk must have the length the PNG specification gives it (`gAMA` 4, `cHRM` 32, `sRGB` 1, `pHYs`
  9, `tIME` 7, `sBIT` 1-4, `bKGD` 1-6, `tRNS` 1-256, `PLTE` 3-768 and a multiple of 3), otherwise `415 NOT_PNG`. The
  cleaned image is written to a `.tmp` file of the same folder, then moved over the target in one atomic step.

### New (editor front)

- The web editor front now lives in `web/` (Vite/React/TypeScript) and the jar serves its build from `omnigui-editor/`.
  `web/` is a plain folder, a history-less snapshot of the front kept in the BTC repository and copied here by its
  `tools/export-editor-web.ps1` (the commit message carries the BTC commit SHA); there is no submodule. The export
  leaves out `public/materials`, `public/container-textures` and `public/fonts/Minecraft.ttf` and is refused if any
  Mojang-style asset or vector font remains. Edit the front in the BTC repository, not here.
- The Gradle tasks `webEditorInstall` (`npm ci`) and `webEditorBuild` (`npm run build`) feed `processResources`. Unlike
  a skip-if-missing setup, they FAIL when `web/` is missing, so a jar without editor cannot be built by accident.
  Building needs Node.js and npm.
- The asset guard no longer lists the built front file by file (the hashed names change at each build); it checks
  that no binary hides in it as a base64 data URI, each one having to be listed as `inline:<name>` with the sha256
  of its bytes. The original fallback pixel font sheet (`omnigui-fallback.png`) is registered that way.
- Known gap until the front is adapted to the public contract (T9): the front still requests
  `/fonts/Minecraft.ttf` and the material and container textures, which this repository does not ship.

### Behaviour changes (menu states)

- When no state of a menu passes, the menu shows its base layout: the former fallback to the `default`
  state, or to the first state, is gone. A menu that relied on it must declare a state without condition.
- A condition that cannot be decided is false: unknown operator, fact not found (or ambiguous by name),
  `HAS_PERMISSION` with a blank key, or a `not(...)` around an unreadable condition. A menu using `LT` or
  `NEQ` on a fact that was renamed used to open on the value 0; it now stays closed. Note that a slot
  permission gate with a blank key still admits everyone.

### Fixes

- PlaceholderAPI values inserted into menu text are escaped, so a value containing `<` can no longer inject
  MiniMessage tags. A placeholder meant to return MiniMessage inside a tag argument
  (e.g. `<hover:show_text:'%x%'>`) is now shown literally.
- Nine-patch generation skips a faulty page or layer and keeps generating the others; the editor rejects
  non-object insets and a non-text mode.
- Readable button text. The `gui_config` entry has a new `buttonText` field: the colour (default `#FFFFFF`) and the
  shadow (default `#3F3F3F`, the vanilla shadow of white text) given to the name of a slot item used as a button when
  that name has no colour of its own, with optional overrides per button type. An item rarer than common keeps its
  vanilla rarity colour unless an override exists for its button type. Saving a menu now warns
  (`text.contrast.low`, never blocking) when a text layer sits on an image or nine-patch too close to its colour;
  the minimum is the WCAG contrast ratio set in `buttonText` (default 4.5).
- Binary compatibility: the public API is now recorded in `api/` and checked at every `check`/`build`. The
  constructor of `GuiConfigEntry` that extensions compiled against 0.20 call is kept, hidden from source.
- Pack plugins, checked against the real jars (Nexo 1.29.1, ItemsAdder 5.0.0-beta-2, CraftEngine 26.9):
  - The CraftEngine path for `<shift>` and `<image>` in titles never worked: its tag classes extend a relocated
    TagResolver, so loading them failed and was swallowed. It is removed; `<shift>` is always OmniGUI's own tag and
    CraftEngine's glyphs still reach `<gui_line>` through its adapter. `GuiTitleTags.usesCraftEngine()` stays,
    deprecated, and is always false. `<image:...>` was never resolved either.
  - The Nexo and CraftEngine glyph readers now load the plugin's classes with the plugin's class loader.
  - ItemsAdder 5.x: the GUI pack goes into ItemsAdder's pack through its `ItemsAdderPackCompressedEvent`
    (`getEntry`/`setEntry`), no more files in `contents/omnigui`; the files an earlier version dropped there are taken
    out. ItemsAdder 4.x keeps the folder. Not yet run against a real ItemsAdder 5 server.

## 0.20 — 2026-10-15

### Fixes

- A blank `displayName` is no longer applied as an item name. The panel serializes an unset name as
  `""`, which put an empty `custom_name` on the item and hid its `item_name` / vanilla name. A blank
  name now leaves the item's own name untouched, and a name that turns blank or non-blank later
  (a variable) is followed on every refresh. Side effect, intended: a random item (a variable backed
  by a ranged or case variable) is drawn once when the menu opens instead of re-drawn per cell on every
  refresh; only the name and lore are rebuilt after that.
- A pickup slot the player has emptied is no longer repainted by a refresh, so the item they took is not
  shown again and handed back a second time when the menu closes.

### New, all off by default (existing menus behave as before)

- `rollPerSlot` on an item: for an item repeated over several slots with a random `item`, each slot
  rolls on its own when the menu opens (off = one roll shared by every slot). The result is kept for
  the whole time the menu is open, including across `autoRefreshTicks` refreshes.
- `liveItem` on an item: the item (a variable) is evaluated again at every refresh instead of being kept
  for the session, so a random item is drawn again each time; `rollPerSlot` then chooses one draw per
  slot or one shared by all the slots of the item at each refresh.
- `dropOnClose` and `closeDelivery` (`GIVE_OR_DROP` or `DROP`) on a `simple` layout: when the menu
  closes, what still sits in its slots that have `allowPickup` (loot not taken, or an item the player
  put there) is handed back instead of vanishing. `GIVE_OR_DROP` goes into the inventory and drops the
  surplus at the player's feet; `DROP` drops everything. Slots without `allowPickup` are never handed
  back, and an item is handed back once. Also applies when a menu is replaced by another one.
  The editor warns when `dropOnClose` is on but no item allows pickup.

## 0.19 — 2026-10-08

### Fields that were in the panel but not read

- `gui_settings` `audioDefaults` now applies: a sound the `open_gui` action leaves empty (open,
  close, scroll, click) is taken from it, sound by sound; a sound set on the action still wins.
- A scrollable layout with `showDefaultButtons` on now gets an arrow for every direction that has no
  button of its own (it was a no-op: the arrows were removed and never replaced). Off = no arrows.
  `showDefaultButtons` is already on by default, so existing scrollable menus gain arrows: an arrow
  only shows while the content can scroll that way, and never on a cell holding any other slot
  (content, button or decoration) — it gives way instead of covering it. Set `showDefaultButtons`
  to false, or move the arrow, to keep a menu exactly as it was.
  The new `gui_settings` `scrollArrows` list changes an arrow's item, name or place; unconfigured,
  arrows are plain arrow items on the right column (up, down) and the bottom row (left, right).
  The new `defaultStep` field of the scrollable layout sets the slots scrolled per click.

## 0.18 — 2026-09-19

### Fixes

- The slot-overlap warning now names `gap` and recalls that it is a STEP, not a spacing. A
  repeated slot colliding with a decoration placed between two of its copies is the most common
  cause of that warning, and the message gave no way to reach it: authors read `gap: 1` as "one
  empty slot between each" and got adjacent slots. Menus written against the pre-0.3.0 QuestCodex
  formula, where the step applied was `gap + 1`, land exactly here.

## 0.17 — 2026-09-14

### Fixes

- A `gap` of `0` no longer stacks every repeated copy on the origin cell. The web editor
  serializes an untouched `gap` as `0`, and the repetition formula multiplied by it as-is: a
  `QUEST_SLOT` with `count: 7` and `direction: right` produced seven markers all at `(1,1)`, the
  codex rendered seven quests on one cell and the console reported a "Slot overlap" the author
  never wrote. `gap` is now coerced to at least `1`, exactly like `count` and `repeatY`. Fixed
  once in `SlotRepetition`, so the runtime, the editor validation and every extension placing
  its own markers (QuestCodex, Shops) get the fix without a rebuild.

## 0.14 — 2026-08-29

### Fact leaderboards

- Added `gui_leaderboard`, a reusable definition ranking players, worlds or Typewriter groups on
  one or more `ReadableFactEntry` values, and the `leaderboard` layout that renders it into any
  `open_gui` pool. Rows accept `{rank}`, `{name}`, `{score}`, `{group}`, `{world}` and
  `{score_<fact_id>}`; pagination is driven by the reserved rectangle and two optional buttons.
- Added `gui_leaderboard_population`, an artifact holding the last known values of players who
  are offline. The official engine deliberately exposes no offline fact snapshot, so the
  extension refreshes this one while players are online and once more on quit, then merges it
  with live values when rendering. Without it a leaderboard only ever ranks who is connected.

### Storage

- Added `dropOnClose` on storage slots: remaining contents are dropped at the player's feet on a
  real close, on Escape and on disconnect. Independent from `temporary` and from the click
  bindings.
- Fixed temporary storage slots never being cleared. `collectStorageSlots` returned an empty list
  for `StorageLayout` — the very layout that owns those slots — so `temporary` was inert and
  `temporaryTriggers` never fired for a slot declared through a storage layout.
- Fixed a deposit being swallowed by the take binding. `SHIFT_RIGHT` was resolved as take-stack
  before place-all, so shift-right-clicking with a matching item on the cursor took instead of
  depositing. With an item on the cursor it now deposits; with an empty cursor it keeps the
  take-stack behavior.

### Fixes

- A blank permission is no longer a permission. The web editor serializes an unset
  `viewPermission`/`clickPermission` as `""`, which Bukkit resolves through
  `Permission.DEFAULT_PERMISSION` — that is, OP: the slot silently disappeared for every
  non-operator while operators kept seeing it. The same fix covers `MenuViewData.viewPermission`,
  where it hid a whole tab. Blank now means "no gate", as the editor validation already assumed.
- Startup validation knows the `leaderboard` layout. It was absent from `KNOWN_CASES`, so a valid
  menu was reported as an error while the runtime drew it correctly. It now also reports a rank
  area falling outside the inventory and a layout referencing no `gui_leaderboard`.

## 0.12 — 2026-08-12

- Added `extendToPlayerInventory` on `open_gui`: the player's own 36 slots become four extra
  menu rows, giving a 10-row canvas. The projection is client-side only — the real inventory
  is never written to and is restored when the menu closes. Clicks in the bottom band are
  menu controls only.
- A root layout whose id ends with `_extended` now enables that projection on its own, so a
  shared shell can ship a normal and an extended variant without every menu repeating the flag.
- Added `DynamicMarkers`, the indexing pass that turns repeated content markers into indexed
  ones (`QUEST_SLOT#0`, `QUEST_SLOT#1`, …) before the layout is parsed, so extensions stop
  each keeping a private copy of those semantics.
- Slot repetition is now bounded and reported: positions falling outside the grid are dropped
  **and logged** with the layout id and the rejected coordinates. The editor warns when
  `count`/`gap`/`repeatY` are set without a `direction`, and errors on an unknown `direction`.
- Documented that `gap` is a **step** (1 = adjacent) and that `repeatY` repeats on the axis
  **perpendicular** to `direction`.
- Fixed inheritance of `mainLayoutId`: a blank value on the child used to beat the inherited
  one, so a page inheriting its whole chassis resolved a non-existent layout and rendered
  empty — with no button left to receive a click.

### Startup validation — now reports only what actually fails

The startup pass used to flag the *absence* of optional things, which in a template-based
architecture describes the design rather than a defect. It now reports the failure of a written
intent, and nothing else.

- Removed `frame.view.unresolved` / `frame.view.unresolvedAll`: views come from the shared shell
  while the layouts filling them live in child pages, so "no view fills this frame" is normal.
  Replaced by `view.frame.layoutMissing` — a view that *names* a layout the pool does not have.
- Removed `slot.outOfFrame`: a frame is a viewport, not a bound. `FrameLayout` offsets without
  cropping, and extensions declare marker grids larger than the frame to page or scroll through
  them. A harmful overflow is still caught by the overlap check.
- Removed `layout.unreferenced`: a template keeps variants in reserve for its children, and
  extensions consume layouts from their own code. Broken references are still caught by
  `menu.mainLayout.unresolved` and the frame `layoutId` check.
- `slot.buttonType.unknown` is only raised when the type's *namespace* is known: declaring button
  types is optional, so an undeclared prefix now means "cannot judge", not "unknown".
- The pass mirrors the runtime it validates: inherited views are merged, the `<root>_extended`
  promotion is replayed, and an extended menu is measured against ten rows.
- Overlap messages now give absolute coordinates — two occupants of one cell usually live in
  different frames, where local `(0,0)` means different places.
- Warnings are spelled out when a menu has three or fewer, summarized to codes beyond that.
- Slot collisions ignore `flex` layouts, whose positions are computed rather than authored.
