import { describe, expect, it } from 'vitest'
import {
  buildSavePatch,
  compiledEntryOverride,
  compiledTitleOps,
  referencedViewports,
  settingsOps,
  unreferencedViewportWarnings,
  viewTitleEdits,
  withViewTitles,
  type SavableDoc,
} from './savePatch'
import type { CompileResult } from '../compiler/titleCompiler'
import vitrine from '../fixtures/vitrine/gui_vitrine_e0.json'
import { applyPatch } from '../model/jsonPatch'
import { parseLayers } from '../model/layers'

/**
 * Un patch trop large écrase le travail d'un autre client ; un patch trop étroit perd une édition
 * sans le dire. Les deux se voient ici, pas en production.
 */

const NO_SETTINGS = {
  guiType: null, containerType: null, size: null, autoRefreshTicks: null, baseMenuId: null,
}

const doc = (overrides: Partial<SavableDoc> = {}): SavableDoc => ({
  rawEntry: {},
  baselineRawEntry: {},
  layers: [],
  baselineLayers: [],
  pool: [],
  baselinePool: [],
  mainLayoutId: null,
  baselineMainLayoutId: null,
  settings: { ...NO_SETTINGS },
  baselineSettings: { ...NO_SETTINGS },
  states: {},
  baselineStates: {},
  statesStatus: 'pending',
  hadServerStates: false,
  ...overrides,
})

// `elementCount` décide si la compilation possède le titre : à zéro, elle n'a rien à dire.
const compile = (title: string, elementCount = 1): CompileResult =>
  ({ title, elementCount, fontProviders: [], warnings: [], compiledLayerIds: [] }) as unknown as CompileResult

describe('buildSavePatch', () => {
  it('ne produit rien quand rien n a changé', () => {
    expect(buildSavePatch(doc(), null, undefined)).toEqual([])
  })

  it('émet le changement de layout principal', () => {
    const patch = buildSavePatch(doc({ mainLayoutId: 'root' }), null, undefined)
    expect(patch).toContainEqual({ op: 'add', path: '/mainLayoutId', value: 'root' })
  })

  it('n émet les états que lorsqu ils ont été chargés', () => {
    expect(buildSavePatch(doc({ states: { a: {} } }), null, undefined)).toEqual([])
    expect(buildSavePatch(doc({ states: { a: {} }, statesStatus: 'loaded' }), null, undefined)).not.toEqual([])
  })

  it('réécrit _visual_layers en entier quand parseLayers a écarté un élément du tableau du serveur', () => {
    const ghostSlot = { id: 'fantome', type: 'slot' }
    const rawBase = [ghostSlot, { id: 'a', x: 0 }, { id: 'b', x: 0 }]
    const baselineLayers = [{ id: 'a', x: 0 }, { id: 'b', x: 0 }]
    const layers = [{ id: 'a', x: 0 }, { id: 'b', x: 9 }]
    const patch = buildSavePatch(
      doc({ baselineRawEntry: { _visual_layers: rawBase }, rawEntry: { _visual_layers: rawBase }, baselineLayers, layers }),
      null,
      undefined,
    )
    // Un index du tableau filtré ne vise pas le même élément du tableau brut (1 → `a`, pas `b`).
    expect(patch).toEqual([{ op: 'replace', path: '/_visual_layers', value: layers }])
    expect(applyPatch({ _visual_layers: rawBase }, patch)).toEqual({ _visual_layers: layers })
  })

  it('ne touche pas _visual_layers quand rien n a changé, même si le tableau brut contient un slot fantôme', () => {
    const baselineLayers = [{ id: 'a', x: 0 }]
    const raw = [{ id: 'fantome', type: 'slot' }, ...baselineLayers]
    const patch = buildSavePatch(
      doc({ baselineRawEntry: { _visual_layers: raw }, rawEntry: { _visual_layers: raw }, baselineLayers, layers: baselineLayers }),
      null,
      undefined,
    )
    expect(patch).toEqual([])
  })

  it('garde les opérations ciblées quand le tableau brut et les calques ont la même taille', () => {
    const baselineLayers = [{ id: 'a', x: 0 }, { id: 'b', x: 0 }]
    const patch = buildSavePatch(
      doc({ baselineRawEntry: { _visual_layers: baselineLayers }, baselineLayers, layers: [baselineLayers[0], { id: 'b', x: 9 }] }),
      null,
      undefined,
    )
    expect(patch).toEqual([{ op: 'replace', path: '/_visual_layers/1/x', value: 9 }])
  })

  it('n émet jamais les états quand leur chargement a échoué, même vides', () => {
    expect(buildSavePatch(doc({ statesStatus: 'failed' }), null, undefined)).toEqual([])
    expect(buildSavePatch(doc({ states: { a: {} }, statesStatus: 'failed' }), null, undefined)).toEqual([])
  })
})

describe('viewports référencés par un titre écrit à la main', () => {
  const keyed = (key: string) => ({ key, name: `carte_${key}` })
  const viewportCompile = (keys: string[], elementCount = 0): CompileResult =>
    ({ ...compile('', elementCount), viewports: keys.map(keyed) }) as unknown as CompileResult
  const handWritten = (title: string, extra: Record<string, unknown> = {}) => ({ title, ...extra })

  it('ne cuit pas un viewport que le titre écrit à la main n affiche pas, et le signale', () => {
    const entry = handWritten('À la main')
    const d = doc({ rawEntry: entry, baselineRawEntry: entry })
    const compiled = viewportCompile(['0a1b2c3d'])
    expect(buildSavePatch(d, compiled, 'À la main')).toEqual([])
    expect(referencedViewports(d, compiled)?.viewports).toBeUndefined()
    const warnings = unreferencedViewportWarnings(d, compiled)
    expect(warnings).toHaveLength(1)
    expect(warnings[0]).toContain('<gui_viewport:0a1b2c3d>')
  })

  it('cuit celui dont la balise est dans le titre, et pas l autre', () => {
    const entry = handWritten('Carte <gui_viewport:0a1b2c3d>')
    const d = doc({ rawEntry: entry, baselineRawEntry: entry })
    const patch = buildSavePatch(d, viewportCompile(['0a1b2c3d', 'ffffffff']), 'Carte <gui_viewport:0a1b2c3d>')
    expect(patch).toEqual([{ op: 'add', path: '/_compiled_viewports', value: [keyed('0a1b2c3d')] }])
    expect(unreferencedViewportWarnings(d, viewportCompile(['0a1b2c3d', 'ffffffff']))).toHaveLength(1)
  })

  it('cuit un viewport affiché par le titre compilé d une vue', () => {
    const entry = { title: 'À la main', views: [{ id: 'vue_b', title: '' }] }
    const d = doc({ rawEntry: entry, baselineRawEntry: entry })
    const titles = { vue_b: 'Vue <gui_viewport:0a1b2c3d>' }
    const patch = buildSavePatch(d, viewportCompile(['0a1b2c3d']), 'À la main', titles)
    expect(patch.map((op) => op.path)).toContain('/_compiled_viewports')
    expect(unreferencedViewportWarnings(d, viewportCompile(['0a1b2c3d']), titles)).toEqual([])
  })

  it('retire le champ déjà enregistré quand plus aucun titre n affiche le viewport', () => {
    const entry = handWritten('À la main', { _compiled_viewports: [keyed('0a1b2c3d')] })
    const d = doc({ rawEntry: entry, baselineRawEntry: entry })
    expect(buildSavePatch(d, viewportCompile(['0a1b2c3d']), 'À la main')).toEqual([{ op: 'remove', path: '/_compiled_viewports' }])
  })

  it('laisse la compilation qui possède le titre cuire tous ses viewports, et rend la même compilation', () => {
    const owned = viewportCompile(['0a1b2c3d'], 1)
    expect(referencedViewports({ rawEntry: {} }, owned)).toBe(owned)
    expect(unreferencedViewportWarnings({ rawEntry: {} }, owned)).toEqual([])
    // Page sans viewport : la compilation n est même pas relue.
    const plain = compile('Titre')
    expect(referencedViewports({ rawEntry: {} }, plain)).toBe(plain)
    expect(referencedViewports({ rawEntry: {} }, null)).toBeNull()
  })
})

describe('settingsOps', () => {
  it('ajoute un réglage posé et retire un réglage vidé', () => {
    expect(settingsOps({ settings: { ...NO_SETTINGS, guiType: 'ANVIL' }, baselineSettings: { ...NO_SETTINGS } }))
      .toEqual([{ op: 'add', path: '/guiType', value: 'ANVIL' }])
    expect(settingsOps({ settings: { ...NO_SETTINGS }, baselineSettings: { ...NO_SETTINGS, guiType: 'ANVIL' } }))
      .toEqual([{ op: 'remove', path: '/guiType' }])
  })

  it('ne touche pas un réglage inchangé', () => {
    const settings = { ...NO_SETTINGS, size: '54' }
    expect(settingsOps({ settings, baselineSettings: { ...settings } })).toEqual([])
  })
})

describe('compiledTitleOps', () => {
  it('ne réécrit pas un titre déjà identique', () => {
    expect(compiledTitleOps({ rawEntry: {}, baselineRawEntry: {} }, compile('Titre'), 'Titre')).toEqual([])
  })

  it('émet le titre compilé et ses fournisseurs de police', () => {
    const ops = compiledTitleOps({ rawEntry: {}, baselineRawEntry: {} }, compile('Titre'), 'Ancien')
    expect(ops.map((op) => op.path)).toEqual(['/title', '/_compiled_font_providers'])
  })

  it('écrit _compiled_viewports quand il change, le retire quand plus aucun viewport ne compile', () => {
    const spec = { key: '0000abcd', name: 'carte' }
    const withViewport = { ...compile('Titre'), viewports: [spec] } as unknown as CompileResult
    // Titre inchangé : seul le champ des viewports bouge.
    expect(compiledTitleOps({ rawEntry: {}, baselineRawEntry: {} }, withViewport, 'Titre'))
      .toEqual([{ op: 'add', path: '/_compiled_viewports', value: [spec] }])
    const saved = { _compiled_viewports: [spec] }
    expect(compiledTitleOps({ rawEntry: saved, baselineRawEntry: saved }, withViewport, 'Titre')).toEqual([])
    expect(compiledTitleOps({ rawEntry: saved, baselineRawEntry: saved }, compile('Titre'), 'Titre'))
      .toEqual([{ op: 'remove', path: '/_compiled_viewports' }])
    // Recopie après sauvegarde : la clé à `undefined` n'appelle aucun retrait.
    expect(compiledTitleOps({ rawEntry: {}, baselineRawEntry: { _compiled_viewports: undefined } }, compile('Titre'), 'Titre')).toEqual([])
    expect(compiledEntryOverride({ rawEntry: {} }, withViewport)._compiled_viewports).toEqual([spec])
  })

  it('ne produit rien sans compilation', () => {
    expect(compiledTitleOps({ rawEntry: {}, baselineRawEntry: {} }, null, 'Ancien')).toEqual([])
    expect(compiledEntryOverride({ rawEntry: {} }, null)).toEqual({})
  })

  // BD-04 : un menu dont le dernier calque ne demandait aucun fournisseur de police porte un reçu `[]`.
  it('vide le titre et retire le reçu quand le dernier calque compilable disparaît', () => {
    const entry = { title: 'texte seul', _compiled_font_providers: [] }
    const ops = compiledTitleOps({ rawEntry: entry, baselineRawEntry: entry }, compile('', 0), 'texte seul')
    expect(ops).toEqual([
      { op: 'add', path: '/title', value: '' },
      { op: 'remove', path: '/_compiled_font_providers' },
    ])
    expect(compiledEntryOverride({ rawEntry: entry }, compile('', 0)))
      .toEqual({ title: '', _compiled_font_providers: undefined })
  })

  it('après ce nettoyage, un titre saisi à la main n est plus écrasé', () => {
    const released = { title: 'À la main' }
    expect(compiledTitleOps({ rawEntry: released, baselineRawEntry: released }, compile('', 0), 'À la main')).toEqual([])
  })

  it('laisse un titre écrit à la main quand la compilation est vide', () => {
    expect(compiledTitleOps({ rawEntry: { title: 'À la main' }, baselineRawEntry: {} }, compile('Compilé', 0), 'À la main'))
      .toEqual([])
  })

  const withProvider = {
    ...compile('Titre'),
    fontProviders: [{ assetId: 'a', file: 'x:y.png', charEscaped: '\\uE900', height: 18, ascent: 9 }],
  } as unknown as CompileResult

  it('réécrit le reçu quand seuls les glyphes d un titre de vue ont changé, titre du menu identique', () => {
    const entry = { title: 'Titre', _compiled_font_providers: [] }
    const ops = compiledTitleOps({ rawEntry: entry, baselineRawEntry: entry }, withProvider, 'Titre', { vue_b: 'compilé B' })
    expect(ops.map((op) => op.path)).toEqual(['/title', '/_compiled_font_providers'])
    expect(ops[1].value).toEqual([{ assetId: 'a', file: 'x:y.png', char: '\\uE900', height: 18, ascent: 9 }])
  })

  // Sans titre de vue, le reçu ne dit rien de plus que le titre : l'ancien patch (titre égal ⇒ rien) fait foi.
  it('ne produit rien pour une page sans vue à calques quand le titre est déjà celui de la compilation, reçu absent', () => {
    expect(compiledTitleOps({ rawEntry: {}, baselineRawEntry: { title: 'Titre' } }, withProvider, 'Titre')).toEqual([])
  })

  it('ne produit aucun patch pour la page vitrine non modifiée, reçu absent', () => {
    const layers = parseLayers(vitrine._visual_layers)
    const entry = vitrine as Record<string, unknown>
    const compiled = { ...withProvider, title: vitrine.title } as unknown as CompileResult
    expect(buildSavePatch(doc({ rawEntry: entry, baselineRawEntry: entry, layers, baselineLayers: layers }), compiled, vitrine.title))
      .toEqual([])
  })

  // Le menu n'a plus de calque propre, mais une autre vue porte encore un glyphe à hauteur propre :
  // le reçu doit continuer à le lister, sinon le serveur ne trouve plus le glyphe du titre de cette vue.
  it('garde le reçu des vues quand le périmètre du menu est vide', () => {
    const entry = { title: 'ancien', _compiled_font_providers: [] }
    const emptyMenu = { ...withProvider, title: '', elementCount: 0 } as unknown as CompileResult
    const ops = compiledTitleOps({ rawEntry: entry, baselineRawEntry: entry }, emptyMenu, 'ancien', { vue_b: 'compilé B' })
    expect(ops).toEqual([
      { op: 'add', path: '/title', value: '' },
      { op: 'add', path: '/_compiled_font_providers', value: [{ assetId: 'a', file: 'x:y.png', char: '\\uE900', height: 18, ascent: 9 }] },
    ])
    expect(compiledEntryOverride({ rawEntry: entry }, emptyMenu)).toEqual({
      title: '',
      _compiled_font_providers: [{ assetId: 'a', file: 'x:y.png', char: '\\uE900', height: 18, ascent: 9 }],
    })
  })
})

describe('withViewTitles', () => {
  const entry = {
    id: 'm',
    views: [{ id: 'a', name: 'A', frames: { content: 'a_content' } }, { id: 'b', name: 'B', title: 'à la main' }, { id: 'c', name: 'C', title: 'vieux' }],
  }

  it('pose le titre compilé sur la vue et garde ses autres champs', () => {
    const next = withViewTitles(entry, { a: 'compilé A' }) as typeof entry
    expect(next.views[0]).toEqual({ id: 'a', name: 'A', frames: { content: 'a_content' }, title: 'compilé A' })
    expect(entry.views[0]).not.toHaveProperty('title')
  })

  it('retire le titre d’une vue qui n’a plus de source, sans toucher à celles qu’on ne mentionne pas', () => {
    const next = withViewTitles(entry, { c: null }) as typeof entry
    expect(next.views[2]).toEqual({ id: 'c', name: 'C' })
    expect(next.views[1]).toBe(entry.views[1])
  })

  it('rend l’entrée elle-même quand rien ne change', () => {
    expect(withViewTitles(entry, { b: 'à la main', a: null })).toBe(entry)
    expect(withViewTitles(entry, {})).toBe(entry)
  })

  it('ignore une vue qui n’est pas déclarée par l’entrée (héritée) et une entrée sans vues', () => {
    expect(withViewTitles(entry, { heritee: 'x' })).toBe(entry)
    const bare = { id: 'm' }
    expect(withViewTitles(bare, { a: 'x' })).toBe(bare)
  })
})

describe('viewTitleEdits', () => {
  const compiledTitle = `<color:#FFFFFF>${String.fromCodePoint(0xe900)}</color>`
  const entry = {
    views: [
      { id: 'a', name: 'A', title: compiledTitle },
      { id: 'b', name: 'B', title: 'écrit à la main' },
      { id: 'c', name: 'C', title: compiledTitle },
    ],
  }

  it('une vue libérée perd son titre, même face à une compilation périmée', () => {
    expect(viewTitleEdits({ a: compile('A'), c: compile('périmé') }, ['c'], entry)).toEqual({ a: 'A', c: null })
  })

  // Un glyphe privé n'est écrit que par le compilateur : c'est ce qui prouve qu'il possédait ce titre.
  it('une vue sans élément compilable perd un titre compilé, mais garde celui écrit à la main', () => {
    expect(viewTitleEdits({ a: compile('', 0), b: compile('', 0) }, [], entry)).toEqual({ a: null })
  })

  it('laisse intacte une vue sans élément compilable qui n’a pas de titre', () => {
    expect(viewTitleEdits({ z: compile('', 0) }, [], entry)).toEqual({})
  })
})
