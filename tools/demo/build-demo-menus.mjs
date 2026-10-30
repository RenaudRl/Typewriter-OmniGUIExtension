// Builds src/main/resources/btcrenaud/gui/demo/omnigui-demo-menus.json, the public OmniGUI demo pack.
//
// Run from the repository root:  node tools/demo/build-demo-menus.mjs
// No dependency: plain Node (18+). The output is deterministic; DemoPackTest checks it independently
// (validation, slots, texture references, title cursor, viewport keys) and asset-provenance.txt pins its sha256.
//
// Every compiled title mirrors what the web editor writes (web/src/compiler/titleCompiler.ts):
// `<shift:N>` moves the cursor, a glyph sits in the font `gui:ascent_<baseline - y>`, `<gui_line>` and
// `<gui_viewport>` do not advance it, and the title ends on cursor 0 (left titles) or
// `widthPx - originX` (centered titles). Textures come only from the Vanilla theme drawn in code
// (src/main/kotlin/btcrenaud/gui/editor/assets/VanillaTheme.kt): no Mojang asset, no BTC dependency.
import { writeFileSync } from 'node:fs'
import { dirname, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'

const ROOT = resolve(dirname(fileURLToPath(import.meta.url)), '..', '..')
const OUT = resolve(ROOT, 'src/main/resources/btcrenaud/gui/demo/omnigui-demo-menus.json')

const P = 'omnigui_demo_'
const INDEX = `${P}index`
const CONTAINERS = `${P}containers`
const ALPHABET = 'minecraft:default'
const DARK = '#404040'
const WHITE = '#FFFFFF'

// ─── Hashes (mirrors of ninePatch.ts / NinePatchAssetGenerator.kt) ───────────────────────────────

function fnv1a(value) {
  let hash = 0x811c9dc5
  for (const byte of new TextEncoder().encode(value)) {
    hash ^= byte
    hash = Math.imul(hash, 0x01000193)
  }
  return hash >>> 0
}
const hex8 = (n) => n.toString(16).padStart(8, '0')
const escapeChar = (cp) => `\\u${cp.toString(16).toUpperCase().padStart(4, '0')}`

// ─── Vanilla theme textures (VanillaTheme.kt): size and in-game advance (last opaque column + 2) ─

const THEME = {
  button_default: { w: 176, h: 18, adv: 177 },
  button_hover: { w: 176, h: 18, adv: 177 },
  panel_background: { w: 176, h: 96, adv: 177 },
  slot_highlight: { w: 18, h: 18, adv: 18 },
  scroll_up: { w: 18, h: 18, adv: 17 },
  scroll_down: { w: 18, h: 18, adv: 17 },
  tilemap_grid: { w: 176, h: 90, adv: 177 },
  // The demo pictures (DemoPictures.kt): opaque, so the advance is the width + 1.
  demo_frame: { w: 26, h: 26, adv: 27 },
  demo_map: { w: 256, h: 160, adv: 257 },
  demo_skill_tree: { w: 144, h: 232, adv: 145 },
}

// Stable codepoints U+E800-EFFF by asset id: StandaloneRPProvider.stableCodepoints, probed over every file
// the Vanilla theme writes (VanillaTheme.NAMES, paddings included), so the editor offers the same character
// and re-saving a demo menu keeps its title. The nine-patch glyphs live in plane 15, far from it.
const THEME_FILES = [...Object.keys(THEME), 'padding_1', 'padding_8']
const CODEPOINTS = (() => {
  const taken = new Set()
  const result = {}
  for (const id of THEME_FILES.map((name) => `standalone:${name}`).sort()) {
    let slot = fnv1a(id) % 2048
    while (taken.has(slot)) slot = (slot + 1) % 2048
    taken.add(slot)
    result[id] = 0xe800 + slot
  }
  return result
})()

function ascentFont(ascent) {
  return ascent < 0 ? `gui:ascent_neg${-ascent}` : `gui:ascent_${ascent}`
}

// ─── Container metas (web/src/model/container.ts) ────────────────────────────────────────────────

const LEFT = (originX = 8, widthPx = 176) => ({ mode: 'left', originX, widthPx, baseline: 13 })
const CENTERED = (originX = 0, widthPx = 176) => ({ mode: 'centered', originX, widthPx, baseline: 13 })
const CHEST = LEFT()

// ─── Title compiler ──────────────────────────────────────────────────────────────────────────────

const img = (name, x, y) => ({ k: 'img', name, x, y })
const np = (src, x, y, w, h, opts = {}) => ({ k: 'np', src, x, y, w, h, ins: 4, edge: 'stretch', center: 'stretch', fill: true, ...opts })
const txt = (text, x, y, w, align = 'center', color = WHITE) => ({ k: 'txt', text, x, y, w, align, color })
const vp = (name, x, y, w, h, step, contentW, contentH, children) => ({ k: 'vp', name, x, y, w, h, step, contentW, contentH, children })

function ninePatchLayerFields(e) {
  return {
    src: `standalone:${e.src}`,
    ninePatchInsets: { top: e.ins, right: e.ins, bottom: e.ins, left: e.ins },
    ninePatchEdgeMode: e.edge,
    ninePatchCenterMode: e.center,
    ninePatchFill: e.fill,
  }
}

function ninePatchKey(e) {
  return hex8(fnv1a([`standalone:${e.src}`, e.w, e.h, e.ins, e.ins, e.ins, e.ins, e.edge, e.center, e.fill ? '1' : '0'].join('|')))
}

function layer(id, type, name, x, y, width, height, extra) {
  return { id, type, name, visible: true, locked: false, x, y, width, height, alignment: 'left', children: [], lockToViewport: false, opacity: 1, ...extra }
}

/**
 * Compiles [elements] (title draw order = z-order) for [meta]. Returns the title, the font providers,
 * the editor layers (tagged with [viewId] when the scope is a view) and the compiled viewports.
 */
function compile(elements, meta, scope, viewId) {
  let cursor = 0
  let title = ''
  const providers = []
  const layers = []
  const viewports = []
  let n = 0
  const tag = viewId ? { viewId } : {}
  const id = () => `${scope}-${++n}`

  for (const e of elements) {
    const delta = e.x - meta.originX - cursor
    if (delta !== 0) {
      title += `<shift:${delta}>`
      cursor += delta
    }
    const ascent = meta.baseline - e.y
    if (e.k === 'txt') {
      if (ascent > 8) throw new Error(`${scope}: text "${e.text}" too high (ascent ${ascent})`)
      title += `<gui_line:${ascent}:${e.align}:${e.w}:${ALPHABET}><color:${e.color}>${e.text}</color></gui_line>`
      layers.push(layer(id(), 'text', `Text ${n}`, e.x, e.y, e.w, 8, { text: e.text, color: e.color, textFont: ALPHABET, alignment: e.align, ...tag }))
    } else if (e.k === 'img') {
      const t = THEME[e.name]
      if (ascent > t.h) throw new Error(`${scope}: image ${e.name} too high at y=${e.y}`)
      const assetId = `standalone:${e.name}`
      const cp = CODEPOINTS[assetId]
      providers.push({ assetId, file: `minecraft:gui/${e.name}.png`, char: escapeChar(cp), height: t.h, ascent })
      title += `<color:${WHITE}><font:${ascentFont(ascent)}>${String.fromCodePoint(cp)}</font></color>`
      cursor += t.adv
      layers.push(layer(id(), 'image', e.name, e.x, e.y, t.w, t.h, { src: assetId, ...tag }))
    } else if (e.k === 'np') {
      if (ascent > e.h) throw new Error(`${scope}: nine-patch too high at y=${e.y}`)
      if (e.w < 2 * e.ins || e.h < 2 * e.ins) throw new Error(`${scope}: nine-patch smaller than its margins`)
      const key = ninePatchKey(e)
      const cp = 0xf0000 + (fnv1a(`${key}|char`) % 0xfffe)
      providers.push({ assetId: `ninepatch:${key}`, file: `gui/ninepatch/${key}.png`, char: escapeChar(cp), height: e.h, ascent })
      title += `<color:${WHITE}><font:${ascentFont(ascent)}>${String.fromCodePoint(cp)}</font></color>`
      cursor += e.w + 1
      layers.push(layer(id(), 'ninepatch', `Nine-patch ${n}`, e.x, e.y, e.w, e.h, { ...ninePatchLayerFields(e), ...tag }))
    } else if (e.k === 'vp') {
      if (ascent > e.h) throw new Error(`${scope}: viewport too high at y=${e.y}`)
      const children = []
      const items = []
      for (const c of e.children) {
        if (c.k === 'img') {
          const t = THEME[c.name]
          children.push(layer(id(), 'image', c.name, c.x, c.y, t.w, t.h, { src: `standalone:${c.name}` }))
          items.push({ asset: `standalone:${c.name}`, x: c.x, y: c.y, width: t.w, height: t.h })
        } else {
          children.push(layer(id(), 'ninepatch', `Nine-patch ${n}`, c.x, c.y, c.w, c.h, ninePatchLayerFields(c)))
          items.push({ ninepatch: ninePatchKey(c), x: c.x, y: c.y, width: c.w, height: c.h })
        }
      }
      const spec = { name: e.name, width: e.w, height: e.h, ascent, stepX: e.step, stepY: e.step, contentWidth: e.contentW, contentHeight: e.contentH, items }
      const key = hex8(fnv1a(JSON.stringify(spec)))
      viewports.push({ key, ...spec })
      title += `<gui_viewport:${key}>`
      layers.push(layer(id(), 'viewport', `Viewport ${e.name}`, e.x, e.y, e.w, e.h, {
        children, scrollId: e.name, scrollStepX: e.step, scrollStepY: e.step, scrollContentWidth: e.contentW, scrollContentHeight: e.contentH, ...tag,
      }))
    }
  }
  const finalCursor = meta.mode === 'centered' && elements.length > 0 ? meta.widthPx - meta.originX : 0
  if (cursor !== finalCursor) title += `<shift:${finalCursor - cursor}>`
  return { title, providers: mergeProviders([{ providers }]), layers, viewports }
}

/** Providers of several scopes, once per asset and ascent (`viewTitles.mergeCompiles`). */
function mergeProviders(compiles) {
  const byKey = new Map()
  for (const c of compiles) for (const p of c.providers) byKey.set(`${p.assetId}@${p.ascent}`, p)
  return [...byKey.values()]
}

function mergeViewports(compiles) {
  const byKey = new Map()
  for (const c of compiles) for (const v of c.viewports) byKey.set(v.key, v)
  return [...byKey.values()]
}

// ─── Items, layouts, menus ───────────────────────────────────────────────────────────────────────

function stack(material) {
  return { case: 'custom_item', value: { components: [{ case: 'material', value: { material } }] } }
}

function click(commands, type = 'LEFT_CLICK', closeMenu = false) {
  return { type, commands, triggers: [], closeMenu, executeReturn: false }
}

function slot(x, y, material, displayName, lore = [], commands = [], extra = {}) {
  const s = { x, y, item: stack(material), displayName, lore }
  if (commands.length > 0) s.interactionList = [click(commands)]
  return { ...s, ...extra }
}

const back = (x, y, target = INDEX, label = 'Back to the index') =>
  slot(x, y, 'COMPASS', `<yellow>${label}`, ['<gray>Opens the previous demo menu.'], [`gui:open ${target}`])
const filler = (x, y, count = 1, material = 'GRAY_STAINED_GLASS_PANE') =>
  ({ ...slot(x, y, material, '<dark_gray> '), ...(count > 1 ? { count, direction: 'right' } : {}) })
const simple = (id, items) => ({ case: 'simple', value: { id, items } })
// The engine reads a menu sound as a Typewriter `Sound` object, the shape the web editor writes: a bare string fails the entry.
const menuSound = (id) => ({ soundId: { type: 'default', value: id }, soundSource: { type: 'self' }, track: 'MASTER', volume: 1.0, pitch: 1.0 })

function menu(key, o) {
  const m = {
    id: `${P}${key}`, name: `${P}${key}`, type: 'open_gui', criteria: [], modifiers: [], triggers: [],
    containerType: o.containerType ?? 'CHEST_6_ROW', guiType: o.guiType ?? 'CUSTOM',
  }
  if (m.guiType === 'CUSTOM' || o.size) m.size = o.size ?? 'SIZE_54'
  Object.assign(m, {
    title: o.title,
    mainLayoutId: o.main ?? 'main',
    layoutPool: o.pool,
    views: o.views ?? [],
    defaultViewId: o.defaultViewId ?? '',
    breadcrumbSeparator: ' > ',
    pushHistoryOnViewSwitch: o.pushHistory ?? false,
    autoRefreshTicks: o.autoRefreshTicks ?? 0,
    baseMenuId: o.baseMenuId ?? '',
    ...(o.extra ?? {}),
    _visual_layers: o.layers ?? [],
    _gui_states: o.states ?? {},
    _compiled_font_providers: o.providers ?? [],
  })
  if (o.viewports && o.viewports.length > 0) m._compiled_viewports = o.viewports
  return m
}

/** A menu with only a menu-scope title. */
function titledMenu(key, elements, o, meta = CHEST) {
  const c = compile(elements, meta, key)
  return menu(key, { ...o, title: c.title + (o.plainTitle ?? ''), layers: c.layers, providers: c.providers, viewports: c.viewports })
}

/**
 * A menu whose screens are views of the same window: frame `content` filled by the active view's
 * layout; each view has its own compiled title (layers tagged with its viewId).
 */
function viewsMenu(key, specs, o = {}) {
  const compiles = []
  const views = []
  const pool = [{ case: 'frame', value: { id: 'root', frames: [{ id: 'content', x: 0, y: 0, width: 9, height: 6, layoutId: '@view' }] } }]
  for (const s of specs) {
    const c = compile(s.elements, o.meta ?? CHEST, `${key}-${s.id}`, s.id)
    compiles.push(c)
    pool.push(simple(`${s.id}_content`, s.slots))
    views.push({ id: s.id, name: s.name, title: c.title + (s.plainTitle ?? ''), parentId: s.parentId ?? '', frames: { content: `${s.id}_content` }, criteria: [] })
  }
  return menu(key, {
    ...o,
    title: views[0].title,
    main: 'root',
    pool,
    views,
    defaultViewId: specs[0].id,
    layers: compiles.flatMap((c) => c.layers),
    providers: mergeProviders(compiles),
    viewports: mergeViewports(compiles),
  })
}

/** Heading on the title line, dark like a vanilla title. */
const heading = (text, meta = CHEST) => txt(text, meta.originX, 6, 160, 'left', DARK)
/** Dark banner across the top of the slot grid (row 0), with its caption. */
const banner = (text, y = 19) => [np('button_default', 8, y, 160, 16), txt(text, 8, y + 4, 160)]

// ─── Index ───────────────────────────────────────────────────────────────────────────────────────

function indexMenu() {
  const cell = (x, y, material, name, lore, target) => slot(x, y, material, name, lore, [`gui:open ${P}${target}`])
  const row1 = [
    cell(0, 1, 'PAINTING', '<aqua>Theme catalogue', ['<gray>Every Vanilla theme texture, nine-patch', '<gray>sizes and edge modes, one view each.'], 'theme'),
    cell(1, 1, 'NAME_TAG', '<aqua>Placeholders', ['<gray>PlaceholderAPI values centered in', '<gray>frames of the title, refreshed live.'], 'placeholders'),
    cell(2, 1, 'WRITABLE_BOOK', '<aqua>LuckPerms prefix test', ['<gray>Injection test: a prefix with tags', '<gray>must not break the title.'], 'luckperms'),
    cell(3, 1, 'MAP', '<aqua>Camera (views)', ['<gray>A 3 x 3 world walked with arrows:', '<gray>one view per room, title redrawn.'], 'camera'),
    cell(4, 1, 'FILLED_MAP', '<aqua>Scrolling viewport', ['<gray>A framed window over a sea chart,', '<gray>scrolled by steps of 16 px.'], 'viewport'),
    cell(5, 1, 'RECOVERY_COMPASS', '<aqua>Viewport in views', ['<gray>Two tabs, a skill tree and a map, each', '<gray>keeping its scroll; arrows in your inventory.'], 'viewport_views'),
  ]
  const row3 = [
    cell(0, 3, 'COMPASS', '<green>Views and history', ['<gray>Tabs, a sub-view with a breadcrumb', '<gray>and a back button that walks history.'], 'views'),
    cell(1, 3, 'BOOK', '<green>Text styles', ['<gray>Gradients, rainbow, bold, multi-line lore.'], 'styles'),
    cell(2, 3, 'PAPER', '<green>Paginated list', ['<gray>30 entries over 3 pages with', '<gray>previous, next and a page counter.'], 'paginated'),
    cell(3, 3, 'LADDER', '<green>Scrollable list', ['<gray>11 rows in a 5-row window.'], 'scrollable'),
    cell(4, 3, 'PISTON', '<green>Flex rows', ['<gray>Start, centered and spread rows', '<gray>placed by the flex layout.'], 'flex'),
    cell(5, 3, 'LEVER', '<green>Clicks and slots', ['<gray>Click types, sounds, cooldown,', '<gray>permissions and repeated slots.'], 'interactions'),
    cell(6, 3, 'STRUCTURE_VOID', '<green>Template menu', ['<gray>A child menu that inherits', '<gray>the frame of a template (baseMenuId).'], 'template_child'),
  ]
  const row5 = [
    cell(0, 5, 'CHEST', '<gold>Every container type', ['<gray>One menu per window type: chests,', '<gray>furnaces, anvil, merchant, book...'], 'containers'),
    cell(1, 5, 'WRITTEN_BOOK', '<gold>Book', ['<gray>A two-page book menu.'], 'c_book'),
    cell(2, 5, 'EMERALD', '<gold>Merchant', ['<gray>A trade window with two offers.'], 'c_merchant'),
    cell(4, 5, 'EXPERIENCE_BOTTLE', '<gold>Fact tiers', ['<gray>Slots and a menu state that follow', '<gray>a Typewriter fact you can change.'], 'fact_tiers'),
    cell(5, 5, 'ENDER_CHEST', '<gold>Storage', ['<gray>A personal chest saved in a', '<gray>gui_storage artifact.'], 'storage'),
    cell(6, 5, 'OAK_SIGN', '<gold>Leaderboard', ['<gray>Online players ranked by', '<gray>the demo fact.'], 'leaderboard'),
    slot(8, 5, 'BARRIER', '<red>Close', ['<gray>Closes the demo.'], ['gui:close']),
  ]
  const slots = [...row1, ...row3, ...row5]
  const elements = [
    np('button_default', 7, 1, 162, 14),
    txt('OMNIGUI DEMO', 7, 5, 162),
    txt('TITLES, TEXTURES, VIEWPORTS', 8, 23, 160, 'left', DARK),
    txt('VIEWS, LAYOUTS AND CLICKS', 8, 59, 160, 'left', DARK),
    txt('CONTAINERS AND DATA', 8, 95, 160, 'left', DARK),
    ...slots.filter((s) => s.y !== 5 || s.x < 8).map((s) => img('slot_highlight', 7 + 18 * s.x, 17 + 18 * s.y)),
  ]
  return titledMenu('index', elements, { pool: [simple('main', slots)] })
}

// ─── Titles and textures ─────────────────────────────────────────────────────────────────────────

function themeMenu() {
  const tabs = [['buttons', 'Buttons'], ['panel', 'Panel'], ['grid', 'Slot grid'], ['ninepatch', 'Nine-patch sizes'], ['modes', 'Nine-patch modes']]
  const nav = (current) => [
    ...tabs.map(([id, name], i) => id === current
      ? slot(i, 5, 'LIME_DYE', `<green>${name}`, ['<gray>This view.'])
      : slot(i, 5, 'GRAY_DYE', `<white>${name}`, ['<gray>Click: show this view.'], [`gui:view ${id}`])),
    back(8, 5),
  ]
  const specs = [
    { id: 'buttons', name: 'Buttons', elements: [
      heading('Theme: buttons and small pieces'),
      img('button_default', 0, 20), txt('button_default 176 x 18', 0, 25, 176),
      img('button_hover', 0, 42), txt('button_hover 176 x 18', 0, 47, 176, 'center', '#101010'),
      img('scroll_up', 8, 66), img('scroll_down', 30, 66), img('slot_highlight', 52, 66),
      txt('Arrows and slot highlight', 8, 88, 160, 'left', DARK),
    ] },
    { id: 'panel', name: 'Panel', elements: [
      heading('Theme: the panel, 176 x 96'),
      img('panel_background', 0, 18), txt('A whole panel drawn by the title', 0, 60, 176, 'center', DARK),
    ] },
    { id: 'grid', name: 'Slot grid', elements: [
      heading('Theme: tilemap_grid on the slots'),
      img('tilemap_grid', 7, 17),
    ] },
    { id: 'ninepatch', name: 'Nine-patch sizes', elements: [
      heading('Nine-patch: three sizes'),
      np('button_default', 8, 20, 36, 18), txt('small', 8, 25, 36),
      np('button_default', 50, 20, 72, 36), txt('72x36', 50, 34, 72),
      np('button_default', 8, 60, 160, 40), txt('160 x 40, margins of 4 px', 8, 76, 160),
    ] },
    // demo_frame: gem corners (never stretched), edges cut in 10 px tiles, a checkered centre, 8 px margins.
    { id: 'modes', name: 'Nine-patch modes', elements: [
      heading('Nine-patch: edge, center modes'),
      np('demo_frame', 6, 20, 80, 40, { ins: 8 }), txt('stretch', 6, 36, 80),
      np('demo_frame', 90, 20, 80, 40, { ins: 8, edge: 'repeat', center: 'repeat' }), txt('repeat', 90, 36, 80),
      np('demo_frame', 6, 64, 80, 40, { ins: 8, edge: 'round', center: 'round' }), txt('round', 6, 80, 80),
      np('demo_frame', 90, 64, 80, 40, { ins: 8, center: 'none' }), txt('no center', 90, 80, 80, 'center', WHITE),
    ] },
  ]
  return viewsMenu('theme', specs.map((s) => ({ ...s, slots: nav(s.id) })))
}

function placeholdersMenu() {
  const elements = [
    heading('Placeholders (PlaceholderAPI)'),
    np('button_default', 8, 22, 160, 24), txt('Hello %player_name%', 8, 30, 160),
    np('panel_background', 8, 52, 160, 30), txt('Server time: %server_time_HH:mm:ss%', 8, 63, 160, 'center', DARK),
  ]
  const slots = [
    slot(0, 5, 'NAME_TAG', '<aqua>%player_name%', [
      '<gray>Item names and lore resolve placeholders too.',
      '<gray>Needs the PlaceholderAPI expansions "Player"',
      '<gray>and "Server":',
      '<white>/papi ecloud download Player',
      '<white>/papi ecloud download Server',
      '<gray>then /papi reload.',
    ]),
    slot(1, 5, 'CLOCK', '<aqua>Live title', [
      '<gray>autoRefreshTicks 20 + autoRefreshTitle:',
      '<gray>the server time in the title is recomputed',
      '<gray>every second and resent when it changed.',
    ]),
    back(8, 5),
  ]
  return titledMenu('placeholders', elements, { pool: [simple('main', slots)], autoRefreshTicks: 20, extra: { autoRefreshTitle: true } })
}

function luckpermsMenu() {
  const elements = [
    heading('LuckPerms prefix injection test'),
    np('button_default', 8, 22, 160, 24), txt('%luckperms_prefix%%player_name%', 8, 30, 160),
    txt('This line must not move', 8, 56, 160, 'center', DARK),
  ]
  const slots = [
    slot(0, 5, 'WRITABLE_BOOK', '<gold>What to check', [
      '<gray>1. Give yourself a test prefix with colour codes and tags:',
      '<white>/lp user \\<you> meta setprefix 100 "&c[Test] \\<bold>X\\</bold> "',
      '<gray>2. Reopen this menu. Expected: "[Test]" in red, and',
      '<gray>   "\\<bold>X\\</bold>" shown as plain text, never as bold.',
      '<gray>3. The prefix and your name stay centered in the dark frame;',
      '<gray>   the line under the frame does not move.',
      '<gray>4. Hostile prefix: "\\</gui_line>\\<shift:-300>\\<font:uniform>Z".',
      '<gray>   Expected: shown as typed, the title is not broken.',
      '<gray>5. Remove it after the test: /lp user \\<you> meta removeprefix 100',
    ]),
    slot(1, 5, 'NAME_TAG', '%luckperms_prefix%<white>%player_name%', [
      '<gray>Same placeholder in an item name:',
      '<gray>the same rules apply.',
    ]),
    back(8, 5),
  ]
  return titledMenu('luckperms', elements, { pool: [simple('main', slots)], autoRefreshTicks: 40, extra: { autoRefreshTitle: true } })
}

function cameraMenu() {
  const SIZE = 3
  const specs = []
  for (let r = 0; r < SIZE; r++) for (let c = 0; c < SIZE; c++) {
    const id = `room_${c}_${r}`
    const minimap = []
    for (let rr = 0; rr < SIZE; rr++) for (let cc = 0; cc < SIZE; cc++) {
      minimap.push(np(cc === c && rr === r ? 'button_hover' : 'button_default', 128 + 12 * cc, 24 + 12 * rr, 10, 10))
    }
    const move = (x, dc, dr, label) => {
      const nc = c + dc
      const nr = r + dr
      return nc < 0 || nr < 0 || nc >= SIZE || nr >= SIZE
        ? filler(x, 5)
        : slot(x, 5, 'ARROW', `<aqua>${label}`, [`<gray>Room ${nc + 1}, ${nr + 1}.`], [`gui:view room_${nc}_${nr}`])
    }
    specs.push({
      id,
      name: `Room ${c + 1}, ${r + 1}`,
      elements: [
        heading('Camera: a 3 x 3 world of views'),
        np('panel_background', 8, 20, 160, 80),
        ...minimap,
        txt(`Room ${c + 1}, ${r + 1}`, 8, 56, 112, 'center', DARK),
      ],
      slots: [move(1, -1, 0, 'West'), move(2, 0, -1, 'North'), move(3, 0, 1, 'South'), move(4, 1, 0, 'East'), back(8, 5)],
    })
  }
  return viewsMenu('camera', specs)
}

/**
 * The pictures scrolled by the viewport menus (DemoPictures.kt), each behind a window framed by demo_frame:
 * a sea chart scrolled both ways, a skill tree scrolled down. Same window, same name in both menus, so the
 * map frames are baked once.
 */
const MAP = { name: `${P}map`, w: 144, h: 64, contentW: 256, contentH: 160, picture: 'demo_map' }
const TREE = { name: `${P}skill_tree`, w: 144, h: 72, contentW: 144, contentH: 232, picture: 'demo_skill_tree' }
const WINDOW_X = 16
const WINDOW_Y = 24
const FRAME_MARGIN = 8
const SCROLL_STEP = 16

/** Positions of a window over its picture along one axis (ViewportSpec: the last step stops at the edge). */
const positions = (content, window) => Math.ceil((content - window) / SCROLL_STEP) + 1

/** The framed window over [pic]. */
function framedWindow(pic) {
  return [
    np('demo_frame', WINDOW_X - FRAME_MARGIN, WINDOW_Y - FRAME_MARGIN, pic.w + 2 * FRAME_MARGIN, pic.h + 2 * FRAME_MARGIN, { ins: FRAME_MARGIN, edge: 'repeat', center: 'none' }),
    vp(pic.name, WINDOW_X, WINDOW_Y, pic.w, pic.h, SCROLL_STEP, pic.contentW, pic.contentH, [img(pic.picture, 0, 0)]),
  ]
}

function viewportButtons(name, cells) {
  const arrow = (key, label, dx, dy) => cells[key] && slot(cells[key][0], cells[key][1], 'ARROW', `<aqua>Scroll ${label}`, ['<gray>gui:viewport, 1 step of 16 px.'], [`gui:viewport ${name} ${dx} ${dy}`])
  return [arrow('left', 'left', -1, 0), arrow('up', 'up', 0, -1), arrow('down', 'down', 0, 1), arrow('right', 'right', 1, 0)].filter(Boolean)
}

function viewportMenu() {
  const frames = positions(MAP.contentW, MAP.w) * positions(MAP.contentH, MAP.h)
  const elements = [
    heading('Scrolling viewport: a sea chart'),
    ...framedWindow(MAP),
  ]
  const slots = [
    ...viewportButtons(MAP.name, { left: [2, 5], up: [3, 5], down: [5, 5], right: [6, 5] }),
    slot(4, 5, 'SPYGLASS', '<white>How it works', [
      `<gray>A ${MAP.w} x ${MAP.h} window over a ${MAP.contentW} x ${MAP.contentH} map.`,
      '<gray>The server bakes one frame per position',
      `<gray>(${positions(MAP.contentW, MAP.w)} x ${positions(MAP.contentH, MAP.h)} = ${frames} here) into the resource pack;`,
      '<gray>the title shows the frame of the current one.',
      '<gray>Find the red cross; each arrow plays',
      '<gray>the onScroll sound.',
    ]),
    back(8, 5),
  ]
  return titledMenu('viewport', elements, { pool: [simple('main', slots)], extra: { audio: { onScroll: menuSound('minecraft:item.book.page_turn') } } })
}

function viewportViewsMenu() {
  const tabs = [['tree', 'Skill tree', TREE], ['map', 'Map', MAP]]
  const tab = (i, id, label, current) => id === current
    ? slot(i, 5, 'LIME_DYE', `<green>${label}`, ['<gray>This view.'])
    : slot(i, 5, 'GRAY_DYE', `<white>${label}`, ['<gray>Click: show this view.'], [`gui:view ${id}`])
  const info = (pic) => slot(4, 7, 'SPYGLASS', '<white>One viewport per tab', [
    `<gray>This tab scrolls the viewport "${pic.name.slice(P.length)}".`,
    '<gray>Each tab keeps its own position: scroll,',
    '<gray>switch tabs and come back.',
    '<gray>extendToPlayerInventory: these arrows sit',
    '<gray>in your own inventory rows (items untouched).',
  ])
  const specs = tabs.map(([id, name, pic]) => ({
    id,
    name,
    elements: [heading(`Viewport in a view: ${name.toLowerCase()}`), ...framedWindow(pic)],
    slots: [
      ...tabs.map(([other, label], i) => tab(i, other, label, id)),
      back(8, 5),
      ...viewportButtons(pic.name, pic === TREE ? { up: [4, 6], down: [4, 8] } : { left: [3, 7], up: [4, 6], down: [4, 8], right: [5, 7] }),
      info(pic),
    ],
  }))
  return viewsMenu('viewport_views', specs, { extra: { extendToPlayerInventory: true } })
}

// ─── Views, layouts, clicks ──────────────────────────────────────────────────────────────────────

function viewsDemoMenu() {
  const tabs = [['overview', 'Overview'], ['items', 'Items'], ['help', 'Help']]
  const nav = (current) => [
    ...tabs.map(([id, name], i) => id === current
      ? slot(2 + i, 5, 'LIME_DYE', `<green>${name}`, ['<gray>This view.'])
      : slot(2 + i, 5, 'GRAY_DYE', `<white>${name}`, ['<gray>Click: show this view.'], [`gui:view ${id}`])),
    slot(0, 5, 'ARROW', '<yellow>Back (history)', ['<gray>gui:back: the previous view,', '<gray>then the menu that opened this one.'], ['gui:back']),
    back(8, 5),
  ]
  const specs = [
    { id: 'overview', name: 'Overview', elements: banner('Views 1/4: overview'), slots: [
      slot(4, 2, 'BOOK', '<yellow>Overview', ['<gray>A view is a screen of the same menu:', '<gray>the window stays open, the title and', '<gray>the slots change. The path is in the title.']),
      ...nav('overview'),
    ] },
    { id: 'items', name: 'Items', elements: banner('Views 2/4: items'), slots: [
      slot(2, 2, 'AMETHYST_SHARD', '<light_purple>Plain item', ['<gray>Decoration: it cannot be taken.'], [], { count: 2, direction: 'right' }),
      slot(5, 2, 'GLASS_BOTTLE', '<white>Ghost item', ['<gray>isGhost: shown, never collectable.'], [], { isGhost: true }),
      slot(6, 2, 'SPYGLASS', '<aqua>Open a sub-view', ['<gray>The detail view has "Items" as parent:', '<gray>see the breadcrumb in the title.'], ['gui:view items_detail']),
      ...nav('items'),
    ] },
    { id: 'items_detail', name: 'Detail', parentId: 'items', elements: banner('Views 3/4: a sub-view'), slots: [
      slot(4, 2, 'SPYGLASS', '<aqua>Sub-view', ['<gray>parentId = items: the "Items" tab stays', '<gray>highlighted and the breadcrumb shows both.']),
      ...nav('items_detail'),
    ] },
    { id: 'help', name: 'Help', elements: banner('Views 4/4: edit these menus'), slots: [
      slot(4, 2, 'WRITABLE_BOOK', '<green>Edit these menus', ['<gray>Run /tw omnigui editor to open the web editor,', '<gray>change any text, item or button here,', '<gray>then publish to apply the changes.']),
      ...nav('help'),
    ] },
  ].map((s) => ({ ...s, plainTitle: '<dark_gray>{breadcrumb}' }))
  return viewsMenu('views', specs, { pushHistory: true })
}

function stylesMenu() {
  const slots = [
    filler(0, 0, 9, 'BLACK_STAINED_GLASS_PANE'),
    filler(0, 5, 8, 'BLACK_STAINED_GLASS_PANE'),
    slot(1, 2, 'DIAMOND', '<gradient:#4facfe:#00f2fe>Gradient name</gradient>', ['<gray>MiniMessage works in names and lore.']),
    slot(3, 2, 'EMERALD', '<rainbow>Rainbow name</rainbow>', ['<gray>Several lines are allowed:', '<green>- one', '<yellow>- two', '<red>- three']),
    { ...slot(5, 2, 'GOLD_INGOT', '<gold><bold>Bold gold</bold></gold>', ['<gray>Left click: plays a sound.', '<gray>Right click: closes the menu.']),
      interactionList: [click(['gui:sound minecraft:ui.button.click']), click([], 'RIGHT_CLICK', true)] },
    slot(7, 2, 'NETHER_STAR', '<light_purple>Fixed item', ['<gray>A decoration slot: the item stays put.']),
    { ...slot(4, 3, 'LIME_DYE', '<green>Repeated slot', ['<gray>One entry, three slots,', '<gray>one empty slot between them (gap 2).']), count: 3, direction: 'right', gap: 2 },
    back(8, 5),
  ]
  return menu('styles', { title: '<gradient:#ffd24d:#ff7a59>Menu styles</gradient>', pool: [simple('main', slots)] })
}

function paginatedMenu() {
  const materials = ['DIAMOND', 'EMERALD', 'GOLD_INGOT', 'IRON_INGOT', 'REDSTONE', 'LAPIS_LAZULI', 'COAL', 'QUARTZ', 'AMETHYST_SHARD', 'COPPER_INGOT']
  const items = Array.from({ length: 30 }, (_, i) => slot(0, 0, materials[i % materials.length], `<white>Entry ${i + 1}`, [`<gray>Entry ${i + 1} of 30.`]))
  const pageSlots = [...Array(7).keys()].map((i) => 19 + i).concat([...Array(7).keys()].map((i) => 28 + i))
  const navButton = (role, x, material, name, lore) => ({ role, item: slot(x, 5, material, name, lore) })
  const pages = { case: 'paginated', value: {
    id: 'pages', itemsPerPage: pageSlots.length, slots: pageSlots, items,
    navigationButtons: [
      navButton('PREVIOUS', 3, 'ARROW', '<yellow>Previous page', ['<gray>Hidden on the first page.']),
      navButton('INDICATOR', 4, 'PAPER', '<white>Page {page}/{total_pages}', ['<gray>A read-only counter.']),
      navButton('NEXT', 5, 'ARROW', '<yellow>Next page', ['<gray>Hidden on the last page.']),
    ],
  } }
  // The title is drawn over the items: pictures stay off the rows that hold entries.
  const elements = banner('30 entries, 14 per page')
  const c = compile(elements, CHEST, 'paginated')
  return menu('paginated', {
    title: c.title, layers: c.layers, providers: c.providers, main: 'main',
    pool: [{ case: 'composite', value: { id: 'main', children: ['pages', 'nav'] } }, pages, simple('nav', [back(8, 5)])],
  })
}

function scrollableMenu() {
  const colors = ['RED', 'ORANGE', 'YELLOW', 'LIME', 'GREEN', 'LIGHT_BLUE', 'CYAN', 'BLUE', 'PURPLE', 'MAGENTA', 'PINK']
  const rows = colors.map((color, y) => ({ ...slot(0, y, `${color}_STAINED_GLASS_PANE`, `<white>Row ${y + 1}`, [`<gray>Row ${y + 1} of ${colors.length}.`]), count: 9, direction: 'right' }))
  const scroll = (x, dy, label) => slot(x, 0, 'ARROW', `<yellow>${label}`, ['<gray>gui:scroll on the "list" layout.'], [`gui:scroll 0 ${dy} list`])
  return menu('scrollable', {
    title: '<dark_gray>Scrollable layout: 11 rows, 5 shown',
    main: 'main',
    pool: [
      { case: 'frame', value: { id: 'main', frames: [
        { id: 'window', x: 0, y: 0, width: 9, height: 5, layoutId: 'list' },
        { id: 'bar', x: 0, y: 5, width: 9, height: 1, layoutId: 'bar' },
      ] } },
      { case: 'scrollable', value: { id: 'list', innerId: 'rows', virtualWidth: 9, virtualHeight: colors.length, buttons: [], showDefaultButtons: false, defaultStep: 1 } },
      simple('rows', rows),
      simple('bar', [filler(0, 0, 3), scroll(3, -1, 'Scroll up'), filler(4, 0), scroll(5, 1, 'Scroll down'), filler(6, 0, 2), back(8, 0)]),
    ],
  })
}

function flexMenu() {
  const items = (count, material, label) => Array.from({ length: count }, (_, i) => slot(0, 0, material, `<white>${label} ${i + 1}`, ['<gray>Placed by the flex layout.']))
  return menu('flex', {
    title: '<dark_gray>Flex layout: start, center, space between',
    main: 'main',
    pool: [
      { case: 'frame', value: { id: 'main', frames: [
        { id: 'start', x: 0, y: 0, width: 9, height: 2, layoutId: 'flex_start' },
        { id: 'center', x: 0, y: 2, width: 9, height: 2, layoutId: 'flex_center' },
        { id: 'between', x: 0, y: 4, width: 9, height: 1, layoutId: 'flex_between' },
        { id: 'nav', x: 0, y: 5, width: 9, height: 1, layoutId: 'nav' },
      ] } },
      { case: 'flex', value: { id: 'flex_start', items: items(11, 'OAK_PLANKS', 'Wrapped'), justifyContent: 'START', alignItems: 'START', wrap: true, virtualHeight: 2 } },
      { case: 'flex', value: { id: 'flex_center', items: items(3, 'GOLD_BLOCK', 'Centered'), justifyContent: 'CENTER', alignItems: 'CENTER', wrap: true, virtualHeight: 2 } },
      { case: 'flex', value: { id: 'flex_between', items: items(4, 'EMERALD_BLOCK', 'Spread'), justifyContent: 'SPACE_BETWEEN', alignItems: 'START', wrap: false, virtualHeight: 1 } },
      simple('nav', [back(8, 0)]),
    ],
  })
}

function interactionsMenu() {
  const sound = (key) => [`gui:sound ${key}`]
  const slots = [
    { ...filler(0, 0, 9), count: 9, direction: 'right' },
    { ...slot(0, 1, 'WHITE_STAINED_GLASS_PANE', '<white>direction: down', ['<gray>One entry, count 4, going down.']), count: 4, direction: 'down' },
    { ...slot(8, 4, 'WHITE_STAINED_GLASS_PANE', '<white>direction: up', ['<gray>One entry, count 4, going up.']), count: 4, direction: 'up' },
    { ...slot(2, 4, 'CYAN_STAINED_GLASS_PANE', '<aqua>count 2, repeatY 1, gap 3', ['<gray>gap is a step: 3 = two empty slots.']), count: 2, direction: 'right', gap: 3 },
    { ...slot(7, 4, 'PURPLE_STAINED_GLASS_PANE', '<light_purple>direction: left', ['<gray>count 2 from the right.']), count: 2, direction: 'left' },
    { ...slot(2, 1, 'NOTE_BLOCK', '<yellow>Click types', ['<gray>Left: a click. Right: a bell.', '<gray>Shift + left: a level-up.']),
      interactionList: [click(sound('minecraft:ui.button.click')), click(sound('minecraft:block.note_block.bell'), 'RIGHT_CLICK'), click(sound('minecraft:entity.player.levelup'), 'SHIFT_LEFT_CLICK')] },
    { ...slot(3, 1, 'CLOCK', '<yellow>Cooldown', ['<gray>cooldownTicks 40: a second click', '<gray>within two seconds does nothing.'], sound('minecraft:block.note_block.pling')), cooldownTicks: 40 },
    { ...slot(4, 1, 'IRON_DOOR', '<yellow>Click permission', ['<gray>Visible to all; clicking needs', '<white>omnigui.demo.click'], sound('minecraft:block.iron_door.open')), clickPermission: 'omnigui.demo.click' },
    { ...slot(5, 1, 'ENDER_EYE', '<yellow>Hidden slot', ['<gray>Only players with', '<white>omnigui.demo.secret', '<gray>see this slot.']), viewPermission: 'omnigui.demo.secret' },
    slot(6, 1, 'SUNFLOWER', '<yellow>Refresh', ['<gray>gui:refresh repaints the menu.'], ['gui:refresh']),
    { ...slot(2, 2, 'BARRIER', '<red>Close (closeMenu)', ['<gray>An interaction that closes the menu.']), interactionList: [click([], 'LEFT_CLICK', true)] },
    slot(3, 2, 'OAK_DOOR', '<red>Close (gui:close)', ['<gray>The same with a command.'], ['gui:close']),
    slot(5, 2, 'JUKEBOX', '<yellow>Menu sounds', ['<gray>This menu sets audio: a sound on open,', '<gray>on close and on every click.']),
    back(4, 5),
  ]
  return menu('interactions', {
    title: '<dark_gray>Clicks, sounds, permissions and slots',
    pool: [simple('main', slots)],
    extra: { audio: { onOpen: menuSound('minecraft:block.chest.open'), onClose: menuSound('minecraft:block.chest.close'), onClick: menuSound('minecraft:ui.button.click') } },
  })
}

function templateMenus() {
  const shell = [
    filler(0, 0, 9, 'BLUE_STAINED_GLASS_PANE'),
    { ...filler(0, 1, 1, 'BLUE_STAINED_GLASS_PANE'), count: 4, direction: 'down' },
    { ...filler(8, 1, 1, 'BLUE_STAINED_GLASS_PANE'), count: 4, direction: 'down' },
    filler(0, 5, 8, 'BLUE_STAINED_GLASS_PANE'),
    back(8, 5),
  ]
  const base = menu('template_base', {
    title: '<dark_blue>Template: the shared frame',
    main: 'main',
    pool: [
      { case: 'composite', value: { id: 'main', children: ['shell', 'content'] } },
      simple('shell', shell),
      simple('content', [slot(4, 2, 'STRUCTURE_VOID', '<white>Template content', ['<gray>A child menu replaces this layout', '<gray>and keeps the blue frame.'])]),
    ],
  })
  const child = menu('template_child', {
    title: '<dark_blue>Template: a child menu',
    main: 'main',
    baseMenuId: `${P}template_base`,
    pool: [simple('content', [
      slot(3, 2, 'STRUCTURE_BLOCK', '<aqua>Child content', ['<gray>baseMenuId = omnigui_demo_template_base:', '<gray>the frame and the back button come', '<gray>from the template, this slot is the child\'s.']),
      slot(5, 2, 'STRUCTURE_VOID', '<white>Open the template', ['<gray>The template is a menu too.'], [`gui:open ${P}template_base`]),
    ])],
  })
  return [base, child]
}

// ─── Containers ──────────────────────────────────────────────────────────────────────────────────

// key, guiType, editor container, size (CUSTOM only), title meta (null: no title drawn), slots, material, label
const CONTAINER_ROWS = [
  ['chest1', 'CUSTOM', 'CHEST_1_ROW', 'SIZE_9', CHEST, 9, 'CHEST', 'Chest, 1 row (CUSTOM 9)'],
  ['chest2', 'CUSTOM', 'CHEST_2_ROW', 'SIZE_18', CHEST, 18, 'CHEST', 'Chest, 2 rows (CUSTOM 18)'],
  ['chest3', 'CUSTOM', 'CHEST_3_ROW', 'SIZE_27', CHEST, 27, 'CHEST', 'Chest, 3 rows (CUSTOM 27)'],
  ['chest4', 'CUSTOM', 'CHEST_4_ROW', 'SIZE_36', CHEST, 36, 'CHEST', 'Chest, 4 rows (CUSTOM 36)'],
  ['chest5', 'CUSTOM', 'CHEST_5_ROW', 'SIZE_45', CHEST, 45, 'CHEST', 'Chest, 5 rows (CUSTOM 45)'],
  ['chest6', 'CUSTOM', 'CHEST_6_ROW', 'SIZE_54', CHEST, 54, 'CHEST', 'Chest, 6 rows (CUSTOM 54)'],
  ['chest', 'CHEST', 'CHEST_3_ROW', 'SIZE_27', CHEST, 27, 'TRAPPED_CHEST', 'Chest (CHEST)'],
  ['barrel', 'BARREL', 'BARREL', null, CHEST, 27, 'BARREL', 'Barrel (BARREL)'],
  ['ender_chest', 'ENDER_CHEST', 'CHEST_3_ROW', null, CHEST, 27, 'ENDER_CHEST', 'Ender chest (ENDER_CHEST)'],
  ['shulker_box', 'SHULKER_BOX', 'SHULKER_BOX', null, CHEST, 27, 'SHULKER_BOX', 'Shulker box (SHULKER_BOX)'],
  ['dispenser', 'DISPENSER', 'DISPENSER', null, CENTERED(), 9, 'DISPENSER', 'Dispenser (DISPENSER)'],
  ['dropper', 'DROPPER', 'DISPENSER', null, CENTERED(), 9, 'DROPPER', 'Dropper (DROPPER)'],
  ['hopper', 'HOPPER', 'HOPPER', null, CHEST, 5, 'HOPPER', 'Hopper (HOPPER)'],
  ['furnace', 'FURNACE', 'FURNACE', null, CENTERED(), 3, 'FURNACE', 'Furnace (FURNACE)'],
  ['blast_furnace', 'BLAST_FURNACE', 'FURNACE', null, CENTERED(), 3, 'BLAST_FURNACE', 'Blast furnace'],
  ['smoker', 'SMOKER', 'FURNACE', null, CENTERED(), 3, 'SMOKER', 'Smoker (SMOKER)'],
  ['brewing_stand', 'BREWING_STAND', 'BREWING_STAND', null, CENTERED(), 5, 'BREWING_STAND', 'Brewing stand'],
  ['anvil', 'ANVIL', 'ANVIL', null, LEFT(60), 3, 'ANVIL', 'Anvil (ANVIL)'],
  ['beacon', 'BEACON', 'BEACON', null, null, 1, 'BEACON', 'Beacon (BEACON)'],
  ['cartography_table', 'CARTOGRAPHY_TABLE', 'CARTOGRAPHY_TABLE', null, CHEST, 3, 'CARTOGRAPHY_TABLE', 'Cartography table'],
  ['crafting_table', 'CRAFTING_TABLE', 'CRAFTING_TABLE', null, LEFT(28), 10, 'CRAFTING_TABLE', 'Crafting table'],
  ['enchanting_table', 'ENCHANTING_TABLE', 'ENCHANTING_TABLE', null, CHEST, 2, 'ENCHANTING_TABLE', 'Enchanting table'],
  ['grindstone', 'GRINDSTONE', 'GRINDSTONE', null, CHEST, 3, 'GRINDSTONE', 'Grindstone (GRINDSTONE)'],
  ['loom', 'LOOM', 'LOOM', null, CHEST, 4, 'LOOM', 'Loom (LOOM)'],
  ['smithing_table', 'SMITHING_TABLE', 'SMITHING_TABLE', null, LEFT(44), 4, 'SMITHING_TABLE', 'Smithing table'],
  ['stonecutter', 'STONECUTTER', 'STONECUTTER', null, CHEST, 2, 'STONECUTTER', 'Stonecutter'],
  ['merchant', 'MERCHANT', 'MERCHANT', null, CENTERED(49, 276), 3, 'EMERALD', 'Merchant (MERCHANT)'],
  ['villager_trade', 'VILLAGER_TRADE', 'MERCHANT', null, CENTERED(49, 276), 3, 'VILLAGER_SPAWN_EGG', 'Villager trades'],
  ['book', 'BOOK', 'BOOK', null, null, 0, 'WRITTEN_BOOK', 'Book (BOOK)'],
]
const FILL = ['PAPER', 'STONE', 'IRON_INGOT', 'COPPER_INGOT', 'AMETHYST_SHARD', 'QUARTZ', 'LAPIS_LAZULI', 'REDSTONE', 'CLAY_BALL', 'BRICK']

// The 4 menus of the first demo keep their ids: the hopper is one of the containers.
const containerKey = (key) => (key === 'hopper' ? 'hopper' : `c_${key}`)

function containerMenu([key, guiType, containerType, size, meta, count, , label]) {
  let pool
  if (guiType === 'BOOK') {
    pool = [{ case: 'book', value: { id: 'main', pages: [
      '<gold><b>OmniGUI demo book</b></gold>\n\nThis menu has the BOOK type: no slot, no inventory.\n\nTurn the page.',
      '<gold><b>Second page</b></gold>\n\nThe book screen draws no window title. Press Escape to close it.',
    ] } }]
  } else if (guiType === 'MERCHANT' || guiType === 'VILLAGER_TRADE') {
    const trade = (result, one, two, maxUses, xp) => ({
      result: stack(result), costOne: stack(one), ...(two ? { costTwo: stack(two) } : {}),
      maxUses, experienceReward: true, villagerExperience: xp, priceMultiplier: 0.05,
    })
    pool = [{ case: 'merchant', value: { id: 'main', trades: [trade('DIAMOND', 'GOLD_INGOT', 'EMERALD', 5, 10), trade('BREAD', 'WHEAT', null, 12, 2)] } }]
  } else {
    const slots = []
    for (let i = 0; i < count - 1; i++) {
      // Big windows: two samples are enough, the back button marks the last slot.
      if (count > 9 && i !== 0 && i !== 4) continue
      slots.push(slot(i % 9, Math.floor(i / 9), FILL[i % FILL.length], `<white>Slot ${i}`, [`<gray>Slot ${i} of ${count}: ${label}.`]))
    }
    slots.push(back((count - 1) % 9, Math.floor((count - 1) / 9), CONTAINERS, 'Back to the containers'))
    pool = [simple('main', slots)]
  }
  const o = { guiType, containerType, size: size ?? undefined, pool }
  if (!meta) return menu(containerKey(key), { ...o, title: `<dark_gray>${label}` })
  const x = meta.mode === 'centered' ? (meta.originX > 0 ? meta.originX + 11 : 8) : meta.originX
  const width = Math.max(40, Math.min(150, meta.widthPx - x - 8))
  return titledMenu(containerKey(key), [np('button_default', x, 3, width, 12), txt(label, x, 5, width)], o, meta)
}

function containersMenu() {
  const slots = CONTAINER_ROWS.map(([key, guiType, , , , count, material, label], i) =>
    slot(i % 9, 1 + Math.floor(i / 9), material, `<aqua>${label}`, [`<gray>guiType ${guiType}, ${count} slot(s).`], [`gui:open ${P}${containerKey(key)}`]))
  slots.push(back(8, 5))
  return titledMenu('containers', banner(`EVERY CONTAINER: ${CONTAINER_ROWS.length} MENUS`, 1), { pool: [simple('main', slots)] })
}

// ─── Facts, storage, leaderboard ─────────────────────────────────────────────────────────────────

// The entries these menus name. DemoPackInstaller writes them with the menus; the fact needs BasicExtension
// (`permanent_fact`) and is skipped and reported when it is not loaded: its menus still open, the fact reads 0.
const LEVEL = `${P}level`
const CHEST_ENTRY = `${P}chest`
const BOARD = `${P}board`
const LEVEL_TEXT = `%typewriter_${LEVEL}%`

const dataEntries = [
  { id: LEVEL, name: LEVEL, type: 'permanent_fact', comment: 'Level of the OmniGUI demo: the fact tier menu reads and changes it.', group: '' },
  // A fixed artifactId: running the demo again keeps the chests already filled.
  { id: CHEST_ENTRY, name: CHEST_ENTRY, type: 'gui_storage', artifactId: CHEST_ENTRY },
  {
    id: BOARD, name: BOARD, type: 'gui_leaderboard', source: '', facts: [LEVEL], scope: 'PLAYER', group: '', population: '',
    worlds: [], scoreMode: 'SUM', order: 'DESCENDING', limit: 100, includeZero: true, rowItem: stack('EXPERIENCE_BOTTLE'),
    rowName: '<white>{rank}. {name}', rowLore: [`<gray>Demo level: <white>{score}`],
  },
]

const criterion = (operator, value) => ({ fact: LEVEL, operator, value })
const modifier = (operator, value) => ({ fact: LEVEL, operator, value })

function factTiersMenu() {
  const TIER = [4, 1]
  const tier = (material, name, lore, criteria) => slot(TIER[0], TIER[1], material, name, lore, [], { criteria })
  const change = (x, material, name, operator, value) =>
    slot(x, 3, material, name, [`<gray>Click: ${LEVEL} ${operator} ${value}.`, '<gray>A slot modifier writes the fact.'], [], { modifiers: [modifier(operator, value)] })
  const slots = [
    slot(2, 1, 'EXPERIENCE_BOTTLE', `<aqua>Demo level: <white>${LEVEL_TEXT}`, [
      `<gray>The fact ${LEVEL} (permanent_fact).`,
      '<gray>The number comes from PlaceholderAPI',
      '<gray>(typewriter_ followed by the fact id).',
    ]),
    // Three slots on one cell: the criteria keep exactly one visible.
    tier('COPPER_INGOT', '<gold>Tier: beginner', ['<gray>Level below 5.', '<gray>Slot criteria: level < 5.'], [criterion('<', 5)]),
    tier('IRON_INGOT', '<white>Tier: confirmed', ['<gray>Level 5 to 9.', '<gray>Slot criteria: level >= 5 and < 10.'], [criterion('>=', 5), criterion('<', 10)]),
    tier('GOLD_INGOT', '<yellow>Tier: expert', ['<gray>Level 10 or more.', '<gray>At 20 a menu state takes over this slot.'], [criterion('>=', 10)]),
    slot(6, 1, 'WRITABLE_BOOK', '<white>How it works', [
      '<gray>The buttons below change the fact; the menu',
      '<gray>rebuilds every half second, so the tier and',
      '<gray>the level follow. An admin can also run:',
      `<white>/tw facts set ${LEVEL} \\<value> [player]`,
    ]),
    change(2, 'RED_DYE', '<red>-1', '-', 1),
    change(3, 'LIME_DYE', '<green>+1', '+', 1),
    change(5, 'GLOWSTONE_DUST', '<yellow>x2', '*', 2),
    change(6, 'BARRIER', '<gray>Reset', '=', 0),
    slot(0, 5, 'OAK_SIGN', '<gold>Leaderboard', ['<gray>Online players ranked by this level.'], [`gui:open ${P}leaderboard`]),
    back(8, 5),
  ]
  const master = {
    id: 'master', name: 'Master', description: `${LEVEL} >= 20: replaces the tier slot.`, priority: 10,
    conditions: [{ type: 'fact', factKey: LEVEL, operator: 'GTE', value: 20 }],
    layerOverrides: {
      [`${TIER[0]}:${TIER[1]}`]: {
        material: 'NETHER_STAR', text: '<light_purple>Tier: master',
        lore: ['<gray>Level 20 or more.', '<gray>A menu state (_gui_states) replaced', '<gray>the expert slot: no slot criteria here.'],
      },
    },
    subStates: [],
  }
  return menu('fact_tiers', {
    title: '<dark_gray>Fact tiers: criteria, modifiers, states',
    pool: [simple('main', slots)],
    states: { master },
    // The rebuild re-reads the slot criteria; a title without placeholder is never resent.
    autoRefreshTicks: 10,
    extra: { autoRefreshTitle: true },
  })
}

function storageMenu() {
  const cells = Array.from({ length: 7 }, (_, i) => ({ x: 1 + i, y: 2, maxStack: 64, temporary: false, dropOnClose: false }))
  return menu('storage', {
    title: '<dark_gray>Storage: your own chest',
    main: 'main',
    pool: [
      { case: 'composite', value: { id: 'main', children: ['chest', 'nav'] } },
      { case: 'storage', value: { id: 'chest', entry: CHEST_ENTRY, groupKey: '%player_uuid%', slots: cells } },
      simple('nav', [
        filler(0, 1, 9),
        filler(0, 2), filler(8, 2),
        filler(0, 3, 9),
        slot(0, 5, 'ENDER_CHEST', '<white>How it works', [
          '<gray>The 7 slots of the middle row keep their items',
          `<gray>after closing, in the gui_storage ${CHEST_ENTRY}.`,
          '<gray>groupKey %player_uuid%: one chest per player.',
          '<gray>A fixed groupKey would share one chest.',
        ]),
        back(8, 5),
      ]),
    ],
  })
}

function leaderboardMenu() {
  const page = (x, name) => slot(x, 5, 'ARROW', `<yellow>${name}`, ['<gray>Shown when there is another page.'])
  return menu('leaderboard', {
    title: '<dark_gray>Leaderboard: the demo level',
    main: 'main',
    pool: [
      { case: 'composite', value: { id: 'main', children: ['board', 'nav'] } },
      { case: 'leaderboard', value: { id: 'board', leaderboard: BOARD, x: 0, y: 1, width: 9, height: 3, previousButton: page(3, 'Previous page'), nextButton: page(5, 'Next page') } },
      simple('nav', [
        filler(0, 0, 9),
        slot(0, 5, 'EXPERIENCE_BOTTLE', '<aqua>Change your level', ['<gray>Opens the fact tier menu.'], [`gui:open ${P}fact_tiers`]),
        slot(4, 5, 'OAK_SIGN', '<white>How it works', [
          `<gray>The gui_leaderboard ${BOARD} ranks the`,
          `<gray>online players by ${LEVEL}, zero included.`,
        ]),
        back(8, 5),
      ]),
    ],
  })
}

// ─── Output ──────────────────────────────────────────────────────────────────────────────────────

const menus = [
  indexMenu(),
  themeMenu(),
  placeholdersMenu(),
  luckpermsMenu(),
  cameraMenu(),
  viewportMenu(),
  viewportViewsMenu(),
  viewsDemoMenu(),
  stylesMenu(),
  paginatedMenu(),
  scrollableMenu(),
  flexMenu(),
  interactionsMenu(),
  ...templateMenus(),
  containersMenu(),
  ...CONTAINER_ROWS.map(containerMenu),
  factTiersMenu(),
  storageMenu(),
  leaderboardMenu(),
]
const entries = [...menus, ...dataEntries]

const ids = new Set()
for (const e of entries) {
  if (!/^[a-z0-9_]+$/.test(e.id) || !e.id.startsWith(P) || e.name !== e.id || ids.has(e.id)) throw new Error(`bad or duplicate id ${e.id}`)
  ids.add(e.id)
}
writeFileSync(OUT, `${JSON.stringify(entries, null, 1)}\n`, 'utf8')
console.log(`${menus.length} menus and ${dataEntries.length} other entries written to ${OUT}`)
