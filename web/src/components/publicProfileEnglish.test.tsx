import { renderToStaticMarkup } from 'react-dom/server'
import { afterEach, beforeAll, describe, expect, it, vi } from 'vitest'
import { buildRegistry } from '../assets/assetRegistry'
import { GuiLayerSchema, type GuiLayer } from '../model/layers'
import { addItemToLayout, newLayout, newPoolItem } from '../model/poolOps'
import { newMenuState, parseStates } from '../model/states'
import { LEGACY_PROFILE, setProfile, type EditorProfile } from '../net/health'
import type { MenuDoc } from '../state/editorStore'

/**
 * L5e: in the public profile every panel speaks English; the inherited profile keeps its French.
 *
 * The panels read a zustand store, whose server snapshot is its initial state: `renderToStaticMarkup`
 * would never see a seeded document. The store is replaced by a plain object the selectors read.
 */

const store = vi.hoisted(() => ({ state: {} as Record<string, unknown> }))

vi.mock('../state/editorStore', async (importActual) => {
  const actual = await importActual<typeof import('../state/editorStore')>()
  const read = <T,>(selector: (state: Record<string, unknown>) => T): T =>
    selector(new Proxy(store.state, { get: (target, key) => (key in target ? target[key as string] : () => {}) }))
  return {
    ...actual,
    useEditorStore: read,
    useActiveDoc: () => (store.state.doc as MenuDoc | null) ?? null,
  }
})

const { EntryFieldsPanel } = await import('./EntryFieldsPanel')
const { StatesPanel, StateEditor } = await import('./StatesPanel')
const { LayoutsPanel } = await import('./LayoutsPanel')
const { PropertiesPanel } = await import('./PropertiesPanel')
const { PoolItemPanel } = await import('./PoolItemPanel')
const { LayerTreePanel } = await import('./LayerTreePanel')
const { MenuSettingsPanel } = await import('./MenuSettingsPanel')
const { BookPagesPanel } = await import('./BookPagesPanel')

beforeAll(() => vi.stubGlobal('localStorage', { getItem: () => null, setItem: () => {}, removeItem: () => {} }))
afterEach(() => setProfile(LEGACY_PROFILE))

const PUBLIC: EditorProfile = { kind: 'public', capabilities: new Set() }

const layer = (fields: Record<string, unknown>): GuiLayer =>
  GuiLayerSchema.parse({ visible: true, locked: false, x: 4, y: 4, width: 40, height: 18, opacity: 0.5, ...fields })

const textLayer = layer({ id: 'text1', type: 'text', name: 'Title text', text: '<gold>Hello', color: '#FFFFFF' })
const imageLayer = layer({ id: 'img1', type: 'image', name: 'Backdrop', src: 'btc:missing' })
const container = layer({ id: 'box', type: 'container', name: 'Box', children: [textLayer] })
const viewport = layer({ id: 'vp1', type: 'viewport', name: 'List', children: [imageLayer] })
const tilemap = layer({ id: 'tm1', type: 'tilemap', name: 'Tiles', tileCols: 2, tileRows: 2, tileSize: 18, tiles: [null, null, null, null] })
const ninePatch = layer({ id: 'np1', type: 'ninepatch', name: 'Frame', src: 'btc:missing' })

const slot = { ...newPoolItem(2, 1), displayName: 'Sword', lore: ['One', 'Two'], pickable: true, criteria: [], clickTriggers: [] }
let pool = [newLayout('simple', 'main'), newLayout('paginated', 'list'), newLayout('scrollable', 'wheel'), newLayout('book', 'tome')]
pool = addItemToLayout(pool, pool[0].value.editorId!, slot)
const states = parseStates({
  hovered: {
    ...newMenuState('hovered', 'Hovered'),
    conditions: [
      { type: 'fact', factKey: 'level', operator: 'GT', value: 3 },
      { type: 'fact', factKey: 'level', operator: 7, value: 3 },
    ],
  },
})

const blueprint = {
  kind: 'object',
  fields: {
    material: { kind: 'primitive', type: 'string' },
    viewPermission: { kind: 'primitive', type: 'string' },
    world: { kind: 'primitive', type: 'string' },
    count: { kind: 'primitive', type: 'int' },
    mode: { kind: 'enum', values: ['A', 'B'] },
    lines: { kind: 'list', type: { kind: 'primitive', type: 'string' } },
    frames: { kind: 'map', value: { kind: 'primitive', type: 'string' } },
    extra: { kind: 'map', value: { kind: 'primitive', type: 'string' } },
    pick: { kind: 'algebraic', cases: { first: { kind: 'object', fields: {} } } },
  },
}

function seed(overrides: Record<string, unknown> = {}) {
  const doc = {
    entryId: 'm',
    pageId: 'p',
    rawEntry: { guiType: 'CUSTOM', size: '54', autoRefreshTicks: 0, baseMenuId: null, extendToPlayerInventory: false, lines: ['x'], extra: { k: 'v' } },
    layers: [container, viewport, tilemap, ninePatch],
    pool,
    inheritedPool: [],
    inheritedOwners: {},
    templates: [],
    mainLayoutId: 'main',
    settings: { guiType: 'CUSTOM', containerType: 'CHEST_6_ROW', size: '54', autoRefreshTicks: 0, baseMenuId: null },
    states,
    statesStatus: 'loaded',
    validation: { errors: [], warnings: [] },
    dirty: false,
    past: [],
    future: [],
  } as unknown as MenuDoc
  store.state = {
    doc,
    selectedMenu: { pageId: 'p', entryId: 'm' },
    pages: [{ pageId: 'p', entries: [{ entryId: 'm', name: 'Menu', type: 'open_gui' }, { entryId: 'n', name: 'Other', type: 'open_gui' }] }],
    assets: buildRegistry({ assets: [], glyphWidths: {} }),
    entrySchema: { id: 'omnigui:menu', name: 'menu', extension: 'omnigui', dataBlueprint: blueprint },
    buttonTypes: [],
    vocabulary: null,
    vocabularyStatus: 'failed',
    liveCompile: null,
    activeViewId: null,
    activeStateId: null,
    selectedLayerId: null,
    selectedPoolItemId: null,
    selectedLayoutId: null,
    poolPagePreview: {},
    poolScrollPreview: {},
    testFacts: {},
    testPermissions: [],
    ...overrides,
  }
}

/** Visible words: the text nodes and the attributes a reader sees (titles, placeholders, labels). */
function visibleText(markup: string): string {
  const attributes = [...markup.matchAll(/\b(?:title|placeholder|aria-label|alt)="([^"]*)"/g)].map((match) => match[1])
  const texts = markup.split(/<[^>]*>/).filter((part) => part.trim() !== '')
  return [...attributes, ...texts].join('\n')
}

const ACCENTED = /[àâäçéèêëîïôöùûüœÀÉÈÊÇ«»]/
const FRENCH_WORDS = /(^|[^A-Za-z])(le|la|les|des|une|du|pour|avec|dans|sans|pas|est|sur|aucun|aucune|ou|et|un)([^A-Za-z]|$)/i

function frenchIn(markup: string): string[] {
  return visibleText(markup)
    .split('\n')
    .filter((line) => ACCENTED.test(line) || FRENCH_WORDS.test(line))
}

/** The condition list sits in the editor of one state, opened by a click the static render cannot make. */
function renderStateEditor(): string {
  const menuState = {
    ...states.hovered,
    layerOverrides: { text1: { text: 'Hi', color: '#FF0000' } },
    layoutOverrides: { hiddenSlots: [1] },
  }
  return renderToStaticMarkup(
    <StateEditor
      menuState={menuState}
      allStates={[menuState, { ...states.hovered, id: 'other', name: 'Other' }]}
      selectedLayerId="text1"
      selectedSlotKey="2:1"
      layerName={(id) => id}
      onChange={() => {}}
      onSetOverride={() => {}}
    />,
  )
}

interface Case {
  name: string
  render: () => string
  seeds?: Record<string, unknown>
}

const cases: Case[] = [
  { name: 'EntryFieldsPanel (no schema)', render: () => renderToStaticMarkup(<EntryFieldsPanel />), seeds: { entrySchema: null } },
  { name: 'EntryFieldsPanel (vocabulary failed)', render: () => renderToStaticMarkup(<EntryFieldsPanel />) },
  { name: 'EntryFieldsPanel (vocabulary loading)', render: () => renderToStaticMarkup(<EntryFieldsPanel />), seeds: { vocabularyStatus: 'loading' } },
  { name: 'StatesPanel', render: () => renderToStaticMarkup(<StatesPanel />), seeds: { activeStateId: 'hovered' } },
  { name: 'StateEditor', render: () => renderStateEditor() },
  { name: 'LayoutsPanel', render: () => renderToStaticMarkup(<LayoutsPanel />) },
  { name: 'LayoutsPanel (paginated selected)', render: () => renderToStaticMarkup(<LayoutsPanel />), seeds: { selectedLayoutId: pool[1].value.editorId } },
  { name: 'LayoutsPanel (scrollable selected)', render: () => renderToStaticMarkup(<LayoutsPanel />), seeds: { selectedLayoutId: pool[2].value.editorId } },
  { name: 'PropertiesPanel (nothing selected)', render: () => renderToStaticMarkup(<PropertiesPanel />) },
  { name: 'PropertiesPanel (text)', render: () => renderToStaticMarkup(<PropertiesPanel />), seeds: { selectedLayerId: 'text1' } },
  { name: 'PropertiesPanel (image)', render: () => renderToStaticMarkup(<PropertiesPanel />), seeds: { selectedLayerId: 'img1' } },
  { name: 'PropertiesPanel (viewport)', render: () => renderToStaticMarkup(<PropertiesPanel />), seeds: { selectedLayerId: 'vp1' } },
  { name: 'PropertiesPanel (tilemap)', render: () => renderToStaticMarkup(<PropertiesPanel />), seeds: { selectedLayerId: 'tm1' } },
  { name: 'PropertiesPanel (ninepatch)', render: () => renderToStaticMarkup(<PropertiesPanel />), seeds: { selectedLayerId: 'np1' } },
  { name: 'PropertiesPanel (container)', render: () => renderToStaticMarkup(<PropertiesPanel />), seeds: { selectedLayerId: 'box' } },
  { name: 'PoolItemPanel (nothing selected)', render: () => renderToStaticMarkup(<PoolItemPanel />) },
  { name: 'PoolItemPanel (slot)', render: () => renderToStaticMarkup(<PoolItemPanel />), seeds: { selectedPoolItemId: slot.editorId } },
  { name: 'LayerTreePanel', render: () => renderToStaticMarkup(<LayerTreePanel />) },
  { name: 'LayerTreePanel (empty)', render: () => renderToStaticMarkup(<LayerTreePanel />), seeds: { doc: { layers: [] } } },
  { name: 'MenuSettingsPanel', render: () => renderToStaticMarkup(<MenuSettingsPanel />) },
  { name: 'MenuSettingsPanel (template)', render: () => renderToStaticMarkup(<MenuSettingsPanel />), seeds: { doc: { rawEntry: { baseMenuId: null } } } },
  { name: 'BookPagesPanel', render: () => renderToStaticMarkup(<BookPagesPanel />) },
]

function render(profile: EditorProfile, item: Case): string {
  setProfile(profile)
  seed()
  // Seeds that rebuild the document keep the shared fixture as their base.
  const base = store.state
  store.state = { ...base, ...(item.seeds && Object.fromEntries(Object.entries(item.seeds).map(([key, value]) => [key, key === 'doc' ? { ...(base.doc as object), ...(value as object) } : value]))) }
  return item.render()
}

describe('profil public : aucun texte français dans les panneaux (L5e)', () => {
  it.each(cases)('$name', (item) => {
    const markup = render(PUBLIC, item)
    expect(markup.length).toBeGreaterThan(0)
    expect(frenchIn(markup)).toEqual([])
  })

  it('le balayage voit bien du français quand il y en a (profil hérité)', () => {
    const all = cases.map((item) => frenchIn(render(LEGACY_PROFILE, item)).length)
    // Every case but a couple of near-empty ones shows French in the inherited profile.
    expect(all.filter((count) => count > 0).length).toBeGreaterThanOrEqual(cases.length - 4)
  })

  it('le profil hérité garde ses libellés français', () => {
    expect(render(LEGACY_PROFILE, cases.find((item) => item.name === 'MenuSettingsPanel')!)).toContain('Réglages du menu')
    expect(render(LEGACY_PROFILE, cases.find((item) => item.name === 'LayerTreePanel')!)).toContain('Supprimer')
    expect(render(LEGACY_PROFILE, cases.find((item) => item.name === 'PoolItemPanel (slot)')!)).toContain('Comportement')
  })

  it('le profil public dit la même chose en anglais', () => {
    expect(render(PUBLIC, cases.find((item) => item.name === 'MenuSettingsPanel')!)).toContain('Menu settings')
    expect(render(PUBLIC, cases.find((item) => item.name === 'LayerTreePanel')!)).toContain('Delete')
    expect(render(PUBLIC, cases.find((item) => item.name === 'PoolItemPanel (slot)')!)).toContain('Behavior')
  })
})

describe('PropertiesPanel : mention « sans effet en jeu » visible sous le champ (3.10)', () => {
  const imageCase = cases.find((item) => item.name === 'PropertiesPanel (image)')!
  const hintOf = (text: string) => `<small class="prop-inert-hint">${text}</small>`

  it('dit en anglais, sous l’opacité et sous le nom, ce que le jeu ignore', () => {
    const markup = render(PUBLIC, imageCase)
    expect(markup).toContain(hintOf('no effect in game'))
    expect(markup).toContain(hintOf('editor only: the game does not read this setting'))
  })

  it('reste en français en profil hérité', () => {
    const markup = render(LEGACY_PROFILE, imageCase)
    expect(markup).toContain(hintOf('sans effet en jeu'))
    expect(markup).toContain(hintOf('éditeur seulement : le jeu ne lit pas ce réglage'))
  })
})

describe('StatesPanel : un opérateur qui n’est pas du texte (L5e)', () => {
  const statesCase = cases.find((item) => item.name === 'StateEditor')!

  it('s’affiche comme un opérateur inconnu en public, pas comme « 7 »', () => {
    const markup = render(PUBLIC, statesCase)
    expect(markup).toContain('unknown operator')
    expect(markup).not.toMatch(/<option[^>]*>7<\/option>/)
  })

  it('reste inchangé en profil hérité', () => {
    expect(render(LEGACY_PROFILE, statesCase)).not.toContain('unknown operator')
  })
})
