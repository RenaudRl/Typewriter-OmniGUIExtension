import { describe, expect, it } from 'vitest'
import type { AssetInfo, AssetRegistry } from '../assets/assetRegistry'
import type { ContainerMeta } from '../model/container'
import { parseLayers, type GuiLayer } from '../model/layers'
import { titleScopes } from '../model/viewLayers'
import { applyPatch } from '../model/jsonPatch'
import { buildSavePatch, viewTitleEdits, type SavableDoc } from '../state/savePatch'
import { compileTitle } from './titleCompiler'
import { compileScopes, indistinguishableTitleWarnings, legacyTitle } from './viewTitles'

/**
 * Menu à deux vues dont les calques sont rattachés : chaque vue reçoit son titre compilé, mesuré sur
 * le DOM unique du canevas — les calques d'une autre vue y restent (silencieux), leurs rects aussi.
 */

function fakeCanvas(positions: Record<string, { x: number; y: number }>): HTMLElement {
  const origin = { left: 100, top: 50 }
  return {
    getBoundingClientRect: () => origin,
    querySelector: (selector: string) => {
      const id = /data-layer-id="([^"]+)"/.exec(selector)?.[1]
      const pos = id ? positions[id] : undefined
      if (!pos) return null
      return { getBoundingClientRect: () => ({ left: origin.left + pos.x, top: origin.top + pos.y }), parentElement: null }
    },
  } as unknown as HTMLElement
}

const asset = (id: string, codepoint: number): AssetInfo => ({
  id, name: id, path: `btc:gui/${id}.png`, unicode: `\\u${codepoint.toString(16).toUpperCase()}`,
  previewUrl: '', width: 10, height: 18, ascent: 7,
})
const FRAME = asset('frame', 0xe900)
const ICON = asset('icon', 0xe901)

const registry: AssetRegistry = {
  assets: [FRAME, ICON],
  byUnicode: new Map([FRAME, ICON].map((a) => [String.fromCodePoint(Number.parseInt(a.unicode.slice(2), 16)), a])),
  byId: new Map([FRAME, ICON].map((a) => [a.id, a])),
  glyphWidths: new Map(),
}
// Coffre : titre en (8, 6), ligne de base à y = 13.
const META = { titleOrigin: { x: 8, y: 6 } } as ContainerMeta

const raw = (id: string, src: string, extra: Record<string, unknown> = {}) => ({ id, type: 'image', src, ...extra })
const attachable = [{ id: 'a', name: 'Vue A' }, { id: 'b', name: 'Vue B' }]
const positions = {
  deco: { x: 8, y: 6 },
  'on-a': { x: 40, y: 6 },
  'on-b': { x: 60, y: 6 },
}
const attachedLayers = parseLayers([
  raw('deco', 'frame'),
  raw('on-a', 'icon', { viewId: 'a' }),
  raw('on-b', 'icon', { viewId: 'b' }),
])
const char = (asset: AssetInfo) => String.fromCodePoint(Number.parseInt(asset.unicode.slice(2), 16))

describe('compileScopes — menu à deux vues', () => {
  const compiled = compileScopes(fakeCanvas(positions), titleScopes(attachedLayers, attachable, 'a'), registry, META, 1)

  it('compile un titre distinct par vue : le décor commun plus les calques de la vue', () => {
    const { a, b } = compiled.views
    expect(a.title).not.toBe(b.title)
    for (const view of [a, b]) {
      expect(view.title.startsWith(`<color:#FFFFFF>${char(FRAME)}</color>`)).toBe(true)
      expect(view.elementCount).toBe(2)
    }
    expect(a.title).toContain(char(ICON))
    expect(b.title).toContain(char(ICON))
  })

  it('une vue ne contient pas les calques d’une autre', () => {
    expect(compiled.views.a.compiledLayerIds).toEqual(['deco', 'on-a'])
    expect(compiled.views.b.compiledLayerIds).toEqual(['deco', 'on-b'])
  })

  it('le titre du menu reste celui du décor commun et de la vue par défaut', () => {
    expect(compiled.merged.title).toBe(compiled.views.a.title)
  })

  it('le résultat fusionné sert la sauvegarde : fournisseurs et calques de toutes les portées, titre du menu', () => {
    expect(compiled.merged.compiledLayerIds).toEqual(['deco', 'on-a', 'on-b'])
  })

  // Il décide qui possède le titre du menu : les éléments des autres vues ne le lui donnent pas.
  it('le nombre d’éléments fusionné est celui du seul périmètre du menu (décor commun compté une fois)', () => {
    expect(compiled.merged.elementCount).toBe(2)
  })

  it('mesure sans fausser : la position d’un calque ne dépend pas des calques des autres vues', () => {
    const alone = compileTitle(fakeCanvas(positions), attachedLayers.filter((l) => l.id !== 'on-a'), registry, META, 1)
    expect(compiled.views.b.title).toBe(alone.title)
  })
})

describe('compileScopes — page sans rattachement', () => {
  const legacy = parseLayers([raw('deco', 'frame'), raw('other', 'icon')])
  const legacyPositions = { deco: { x: 8, y: 6 }, other: { x: 30, y: 6 } }

  it('rend exactement la compilation d’avant : un seul périmètre, aucun titre de vue', () => {
    const before = compileTitle(fakeCanvas(legacyPositions), legacy, registry, META, 1)
    const after = compileScopes(fakeCanvas(legacyPositions), titleScopes(legacy, attachable, 'a'), registry, META, 1)
    expect(after.merged).toEqual(before)
    expect(after.views).toEqual({})
  })
})

describe('F7 — deux vues qui ne diffèrent que par la police', () => {
  it('legacyTitle retire les polices et la hauteur des gui_line, pas le texte', () => {
    expect(legacyTitle('<color:#FFFFFF><font:gui:ascent_8>X</font></color><gui_line:-9:center:160:uicore:text/d0>t</gui_line>'))
      .toBe('<color:#FFFFFF>X</color><gui_line:center:160:uicore:text/d0>t</gui_line>')
  })

  it('avertit pour deux titres distincts au même texte legacy, nomme les vues', () => {
    const warnings = indistinguishableTitleWarnings([
      { label: 'Vue A', title: '<color:#FFFFFF>X</color>' },
      { label: 'Vue B', title: '<color:#FFFFFF><font:gui:ascent_8>X</font></color>' },
      { label: 'Vue C', title: '<color:#FFFFFF>Y</color>' },
    ])
    expect(warnings).toHaveLength(1)
    expect(warnings[0]).toContain('« Vue A »')
    expect(warnings[0]).toContain('« Vue B »')
    expect(warnings[0]).not.toContain('Vue C')
  })

  it('ne dit rien de deux titres identiques ni de titres différents', () => {
    expect(indistinguishableTitleWarnings([{ label: 'A', title: 'x' }, { label: 'B', title: 'x' }])).toEqual([])
    expect(indistinguishableTitleWarnings([{ label: 'A', title: 'x' }, { label: 'B', title: 'y' }])).toEqual([])
  })

  it('remonte dans les avertissements de la compilation quand deux vues ne diffèrent que par la hauteur d’un glyphe', () => {
    const layers = parseLayers([raw('on-a', 'frame', { viewId: 'a' }), raw('on-b', 'frame', { viewId: 'b' })])
    // Même glyphe, une ligne plus haut dans la vue B : ascent 8, donc police gui:ascent_8 — même texte legacy.
    const { merged, views } = compileScopes(
      fakeCanvas({ 'on-a': { x: 8, y: 6 }, 'on-b': { x: 8, y: 5 } }),
      titleScopes(layers, attachable, 'a'),
      registry,
      META,
      1,
    )
    expect(views.a.title).not.toBe(views.b.title)
    expect(legacyTitle(views.a.title)).toBe(legacyTitle(views.b.title))
    expect(merged.warnings.some((w) => w.includes('« Vue A »') && w.includes('« Vue B »'))).toBe(true)
  })
})

describe('de bout en bout — de la compilation à l’entrée enregistrée', () => {
  const baselineRawEntry = {
    id: 'menu', type: 'open_gui', title: '',
    views: [{ id: 'a', name: 'Vue A' }, { id: 'b', name: 'Vue B', title: 'écrit à la main' }],
  }

  const savable = (layers: GuiLayer[], baselineLayers: GuiLayer[]): SavableDoc => ({
    rawEntry: baselineRawEntry, baselineRawEntry, layers, baselineLayers, pool: [], baselinePool: [],
    mainLayoutId: null, baselineMainLayoutId: null,
    settings: { guiType: null, containerType: null, size: null, autoRefreshTicks: null, baseMenuId: null },
    baselineSettings: { guiType: null, containerType: null, size: null, autoRefreshTicks: null, baseMenuId: null },
    states: {}, baselineStates: {}, statesStatus: 'pending', hadServerStates: false,
  })

  it('écrit le titre de chaque vue rattachée, le titre du menu et le reçu des polices', () => {
    const { merged, views } = compileScopes(fakeCanvas(positions), titleScopes(attachedLayers, attachable, 'a'), registry, META, 1)
    const patch = buildSavePatch(savable(attachedLayers, attachedLayers), merged, '', viewTitleEdits(views, [], baselineRawEntry))
    const saved = applyPatch(baselineRawEntry, patch) as { title: string; views: { id: string; title: string }[]; _compiled_font_providers: unknown[] }

    expect(saved.views.map((view) => view.title)).toEqual([views.a.title, views.b.title])
    expect(saved.views[0].title).not.toBe(saved.views[1].title)
    expect(saved.title).toBe(views.a.title)
    expect(saved._compiled_font_providers).toEqual([])
  })

  it('retire le titre d’une vue qui a perdu tous ses calques, mais pas celui d’une vue qui n’en a jamais eu', () => {
    const lost = attachedLayers.filter((l) => l.id !== 'on-b')
    const { merged, views } = compileScopes(fakeCanvas(positions), titleScopes(lost, attachable, 'a'), registry, META, 1)
    const edits = viewTitleEdits(views, ['b'], baselineRawEntry)
    const saved = applyPatch(baselineRawEntry, buildSavePatch(savable(lost, attachedLayers), merged, '', edits)) as { views: { id: string; title?: string }[] }

    expect(saved.views[1].title).toBeUndefined()
    expect(saved.views[0].title).toBe(views.a.title)
  })

  // V.6 : des calques sur une autre vue que la vue par défaut ne donnent pas la propriété du titre du menu.
  it('garde le titre du menu écrit à la main quand seule une autre vue que la vue par défaut a des calques', () => {
    const handWritten = { ...baselineRawEntry, title: 'À la main', views: [{ id: 'a', name: 'Vue A' }, { id: 'b', name: 'Vue B' }] }
    const onlyB = attachedLayers.filter((l) => l.id === 'on-b')
    const { merged, views } = compileScopes(fakeCanvas(positions), titleScopes(onlyB, attachable, 'a'), registry, META, 1)
    const patch = buildSavePatch(
      { ...savable(onlyB, onlyB), rawEntry: handWritten, baselineRawEntry: handWritten },
      merged,
      'À la main',
      viewTitleEdits(views, [], handWritten),
    )
    expect(patch.filter((op) => op.path === '/title' || op.path === '/_compiled_font_providers')).toEqual([])
    const saved = applyPatch(handWritten, patch) as { title: string; views: { title?: string }[] }
    expect(saved.title).toBe('À la main')
    expect(saved.views[1].title).toBe(views.b.title)
  })

  // Limite 2 du viewport (a) : un viewport dans le titre d'une vue, menu au titre écrit à la main.
  it('cuit le viewport d’une vue même quand le titre du menu est écrit à la main, et le retire avec lui', () => {
    const handWritten = { ...baselineRawEntry, title: 'À la main', views: [{ id: 'a', name: 'Vue A' }, { id: 'b', name: 'Vue B' }] }
    const onB = parseLayers([{
      id: 'carte', type: 'viewport', viewId: 'b', width: 36, height: 18,
      children: [raw('t1', 'frame'), raw('t2', 'frame', { x: 36, y: 18 })],
    }])
    const at = { carte: { x: 8, y: 6 }, t1: { x: 8, y: 6 }, t2: { x: 44, y: 24 } }
    const { merged, views } = compileScopes(fakeCanvas(at), titleScopes(onB, attachable, 'a'), registry, META, 1)
    const key = merged.viewports?.[0]?.key
    expect(key).toMatch(/^[0-9a-f]{8}$/)
    expect(views.b.title).toContain(`<gui_viewport:${key}>`)

    const doc = { ...savable(onB, onB), rawEntry: handWritten, baselineRawEntry: handWritten }
    const saved = applyPatch(handWritten, buildSavePatch(doc, merged, 'À la main', viewTitleEdits(views, [], handWritten))) as
      { title: string; views: { title?: string }[]; _compiled_viewports?: unknown[] }
    expect(saved.title).toBe('À la main')
    expect(saved.views[1].title).toBe(views.b.title)
    expect(saved._compiled_viewports).toEqual(merged.viewports)

    // Le viewport retiré : sa planche et le titre de vue qui ne portait que lui partent ensemble.
    const empty = compileScopes(fakeCanvas(at), titleScopes([], attachable, 'a'), registry, META, 1)
    const after = { ...savable([], onB), rawEntry: saved, baselineRawEntry: saved }
    const cleaned = applyPatch(saved, buildSavePatch(after, empty.merged, 'À la main', viewTitleEdits(empty.views, ['b'], saved))) as
      { views: { title?: string }[]; _compiled_viewports?: unknown[] }
    expect(cleaned._compiled_viewports).toBeUndefined()
    expect(cleaned.views[1].title).toBeUndefined()
  })

  it('ne réécrit rien quand les titres de vue sont déjà ceux de la compilation', () => {
    const { merged, views } = compileScopes(fakeCanvas(positions), titleScopes(attachedLayers, attachable, 'a'), registry, META, 1)
    const edits = viewTitleEdits(views, [], baselineRawEntry)
    const first = applyPatch(baselineRawEntry, buildSavePatch(savable(attachedLayers, attachedLayers), merged, '', edits))
    const again = { ...savable(attachedLayers, attachedLayers), rawEntry: first, baselineRawEntry: first }
    expect(buildSavePatch(again, merged, first.title, edits)).toEqual([])
  })
})
