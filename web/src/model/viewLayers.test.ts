import { describe, expect, it } from 'vitest'
import vitrine from '../fixtures/vitrine/gui_vitrine_e0.json'
import { parseLayers, type GuiLayer } from './layers'
import {
  attachableViews,
  attachToView,
  attachedViewIds,
  displayedViewScope,
  hasAttachedLayers,
  layersForAttachedView,
  layersOfScope,
  ownerViewId,
  releasedViewIds,
  titleScopes,
  withLayerView,
} from './viewLayers'

/**
 * Rattachement d'un calque à une vue : sans identifiant, le calque est le décor commun. Un identifiant
 * qui ne désigne plus une vue rattachable (supprimée, héritée) ne fait pas disparaître le calque.
 */

const layer = (id: string, extra: Partial<GuiLayer> = {}): GuiLayer => ({
  id, type: 'image', name: id, visible: true, locked: false, x: 0, y: 0, width: 18, height: 18,
  alignment: 'left', children: [], lockToViewport: false, opacity: 1, ...extra,
})

const VIEWS = new Set(['a', 'b'])
const deco = layer('deco')
const onA = layer('on-a', { viewId: 'a' })
const onB = layer('on-b', { viewId: 'b' })
const top = layer('top')
const all = [deco, onA, onB, top]

describe('ownerViewId', () => {
  it('rend la vue d’un calque rattaché à une vue rattachable', () => {
    expect(ownerViewId(onA, VIEWS)).toBe('a')
  })

  it.each([
    ['sans identifiant', layer('x')],
    ['avec un identifiant vide', layer('x', { viewId: '' })],
    ['avec une vue qui n’existe plus', layer('x', { viewId: 'supprimee' })],
  ])('rend le décor commun %s', (_, candidate) => {
    expect(ownerViewId(candidate, VIEWS)).toBeNull()
  })
})

describe('hasAttachedLayers', () => {
  it('est faux pour une page sans rattachement, même si un identifiant orphelin traîne', () => {
    expect(hasAttachedLayers([deco, top, layer('orphan', { viewId: 'supprimee' })], VIEWS)).toBe(false)
  })

  it('est vrai dès qu’un calque racine est rattaché', () => {
    expect(hasAttachedLayers(all, VIEWS)).toBe(true)
    expect([...attachedViewIds(all, VIEWS)]).toEqual(['a', 'b'])
  })

  it('ignore l’identifiant d’un enfant : il suit la vue de sa racine', () => {
    const container = layer('c', { type: 'container', children: [layer('child', { viewId: 'a' })] })
    expect(hasAttachedLayers([container], VIEWS)).toBe(false)
  })
})

describe('layersOfScope', () => {
  it('garde le décor commun et la vue demandée, dans l’ordre de l’arbre (= z-order)', () => {
    expect(layersOfScope(all, VIEWS, 'a').map((l) => l.id)).toEqual(['deco', 'on-a', 'top'])
    expect(layersOfScope(all, VIEWS, 'b').map((l) => l.id)).toEqual(['deco', 'on-b', 'top'])
  })

  it('sans vue, ne garde que le décor commun', () => {
    expect(layersOfScope(all, VIEWS, null).map((l) => l.id)).toEqual(['deco', 'top'])
  })
})

describe('layersForAttachedView', () => {
  it('garde tous les calques dans l’arbre et rend silencieux ceux des autres vues', () => {
    const { layers, silentIds } = layersForAttachedView(all, VIEWS, 'a')
    expect(layers).toBe(all)
    expect([...silentIds]).toEqual(['on-b'])
  })

  it('ne force pas la visibilité : un calque masqué reste masqué', () => {
    const hidden = layer('hidden', { viewId: 'a', visible: false })
    expect(layersForAttachedView([hidden], VIEWS, 'a').layers[0].visible).toBe(false)
  })
})

describe('displayedViewScope', () => {
  const base = { activeViewId: 'b', defaultViewId: 'a', ownerIds: new Set(['a']), activeOwnsStoredTitle: false }

  it('est la vue active quand elle a ses propres calques : son titre est compilé depuis eux', () => {
    expect(displayedViewScope({ ...base, ownerIds: new Set(['a', 'b']) })).toBe('b')
  })

  it('suit la vue par défaut quand la vue active n’a ni calque ni titre : elle affiche le titre du menu', () => {
    expect(displayedViewScope(base)).toBe('a')
  })

  it('ne garde que le décor commun quand la vue active a un titre écrit à la main', () => {
    expect(displayedViewScope({ ...base, activeOwnsStoredTitle: true })).toBeNull()
  })

  it('ne garde que le décor commun quand la vue par défaut n’a aucun calque', () => {
    expect(displayedViewScope({ ...base, ownerIds: new Set() })).toBeNull()
  })
})

describe('releasedViewIds', () => {
  it('liste les vues qui avaient des calques et n’en ont plus', () => {
    const before = [onA, onB]
    const after = [onA, withLayerView(onB, null)]
    expect(releasedViewIds(before, after, VIEWS)).toEqual(['b'])
  })

  it('ne dit rien d’une vue qui n’a jamais eu de calque', () => {
    expect(releasedViewIds([deco], [deco], VIEWS)).toEqual([])
  })
})

describe('attachToView / withLayerView', () => {
  it('rattache un nouveau calque à la vue active quand elle est rattachable', () => {
    expect(attachToView(layer('n'), 'a', VIEWS).viewId).toBe('a')
  })

  it('laisse le calque commun quand la vue active n’est pas rattachable ou absente', () => {
    expect(attachToView(layer('n'), 'heritee', VIEWS).viewId).toBeUndefined()
    expect(attachToView(layer('n'), null, VIEWS).viewId).toBeUndefined()
  })

  it('retire la clé quand le calque redevient commun, pour que la sauvegarde ne l’écrive pas', () => {
    expect('viewId' in withLayerView(onA, null)).toBe(false)
    expect(withLayerView(onA, 'b').viewId).toBe('b')
  })
})

describe('titleScopes', () => {
  const attachable = [{ id: 'a', name: 'Vue A' }, { id: 'b', name: 'Vue B' }]

  it('une page sans rattachement garde un seul périmètre : tous les calques, comme avant', () => {
    const scopes = titleScopes([deco, top], attachable, 'a')
    expect(scopes.menu).toEqual([deco, top])
    expect(scopes.views).toEqual([])
  })

  it('le menu prend le décor commun et la vue par défaut ; chaque vue rattachée a son périmètre', () => {
    const scopes = titleScopes(all, attachable, 'a')
    expect(scopes.menu.map((l) => l.id)).toEqual(['deco', 'on-a', 'top'])
    expect(scopes.views.map((v) => [v.id, v.label, v.layers.map((l) => l.id)])).toEqual([
      ['a', 'Vue A', ['deco', 'on-a', 'top']],
      ['b', 'Vue B', ['deco', 'on-b', 'top']],
    ])
  })

  it('une vue par défaut sans calque propre laisse au menu le seul décor commun', () => {
    const scopes = titleScopes([deco, onB], attachable, 'a')
    expect(scopes.menu.map((l) => l.id)).toEqual(['deco'])
  })
})

describe('attachableViews', () => {
  it('ne garde que les vues déclarées par l’entrée : ni gabarit, ni vue sans identifiant', () => {
    const entry = {
      views: [{ id: 'a', name: 'Accueil' }, { id: 'b' }, { name: 'sans id' }],
      categoryView: { frames: { f: 'layout' } },
    }
    expect(attachableViews(entry)).toEqual([{ id: 'a', name: 'Accueil' }, { id: 'b', name: 'b' }])
  })

  it('est vide sans vue', () => {
    expect(attachableViews(undefined)).toEqual([])
    expect(attachableViews({})).toEqual([])
  })
})

describe('page de recette sans rattachement', () => {
  const recette = parseLayers(vitrine._visual_layers)
  const ids = new Set(attachableViews(vitrine as Record<string, unknown>).map((view) => view.id))

  it('reste dans le régime hérité : aucun calque rattaché, un seul périmètre de titre', () => {
    expect(ids.size).toBeGreaterThan(1)
    expect(hasAttachedLayers(recette, ids)).toBe(false)
    expect(titleScopes(recette, attachableViews(vitrine as Record<string, unknown>), 'vue_a')).toEqual({
      menu: recette,
      views: [],
    })
  })

  it('l’arbre affiché par le panneau est le document entier', () => {
    expect(layersOfScope(recette, ids, 'vue_b')).toEqual(recette)
  })
})

describe('format', () => {
  it('le rattachement survit à la lecture du serveur, et un identifiant illisible ne fait pas perdre le calque', () => {
    const [kept, garbled] = parseLayers([
      { id: 'k', type: 'image', viewId: 'a' },
      { id: 'g', type: 'image', viewId: 42 },
    ])
    expect(kept.viewId).toBe('a')
    expect(garbled.id).toBe('g')
    expect(garbled.viewId).toBeUndefined()
  })
})
