import { describe, expect, it } from 'vitest'
import type { AssetInfo, AssetRegistry } from '../assets/assetRegistry'
import { EDITOR_ONLY, FOLLOWS_FLEX_FLOW, GUI_LINE_ONLY, inertHints, NO_EFFECT_IN_GAME } from './inertProperties'
import type { GuiLayer } from './layers'

const measured: AssetInfo = { id: 'btc:panel', name: 'panel', path: '', unicode: '', previewUrl: '', width: 10, height: 18 }
const unmeasured: AssetInfo = { id: 'btc:raw', name: 'raw', path: '', unicode: '', previewUrl: '' }

const registry = {
  assets: [measured, unmeasured],
  byId: new Map([measured, unmeasured].map((a) => [a.id, a])),
  byUnicode: new Map(),
  glyphWidths: new Map(),
} as AssetRegistry

const layer = (type: GuiLayer['type'], extra: Partial<GuiLayer> = {}): GuiLayer => ({
  id: 'l', type, name: 'l', visible: true, locked: false, x: 0, y: 0, width: 18, height: 18,
  alignment: 'left', children: [], lockToViewport: false, opacity: 1, ...extra,
})

describe('inertHints', () => {
  it('désactive l’opacité de tous les types : le jeu ne l’applique jamais', () => {
    for (const type of ['image', 'text', 'container', 'viewport', 'tilemap', 'ninepatch'] as const) {
      expect(inertHints(layer(type), registry, null).opacity).toEqual({ hint: NO_EFFECT_IN_GAME, disabled: true })
    }
  })

  it('grise la taille d’une image dont l’asset est mesuré, pas celle d’un asset non mesuré', () => {
    const fixed = inertHints(layer('image', { src: measured.id }), registry, null)
    expect(fixed.width?.disabled).toBe(true)
    expect(fixed.height?.disabled).toBe(true)

    const free = inertHints(layer('image', { src: unmeasured.id }), registry, null)
    expect(free.width).toBeUndefined()
    expect(free.height).toBeUndefined()
  })

  it('un ninepatch garde sa taille éditable : le serveur génère le bitmap à cette taille', () => {
    const hints = inertHints(layer('ninepatch', { src: measured.id }), registry, null)
    expect(hints.width).toBeUndefined()
    expect(hints.height).toBeUndefined()
  })

  it('texte en chemin historique : alignement et largeur signalés, champs gardés actifs', () => {
    const hints = inertHints(layer('text'), registry, [])
    expect(hints.alignment).toEqual({ hint: GUI_LINE_ONLY, disabled: false })
    expect(hints.width).toEqual({ hint: GUI_LINE_ONLY, disabled: false })
    expect(hints.height).toEqual({ hint: NO_EFFECT_IN_GAME, disabled: false })
  })

  it('texte en <gui_line> : seule la hauteur est sans effet', () => {
    const hints = inertHints(layer('text'), registry, ['l'])
    expect(hints.alignment).toBeUndefined()
    expect(hints.width).toBeUndefined()
    expect(hints.height).toBeDefined()
  })

  it('l’enfant d’un conteneur flex n’a ni X ni Y : le flux les décide', () => {
    const box = layer('container')
    for (const type of ['image', 'text', 'container', 'viewport', 'tilemap', 'ninepatch'] as const) {
      const hints = inertHints(layer(type), registry, null, box)
      expect(hints.x).toEqual({ hint: FOLLOWS_FLEX_FLOW, disabled: true })
      expect(hints.y).toEqual({ hint: FOLLOWS_FLEX_FLOW, disabled: true })
    }
  })

  it('X et Y restent actifs pour une racine et pour un enfant de viewport', () => {
    expect(inertHints(layer('image'), registry, null, null).x).toBeUndefined()
    expect(inertHints(layer('image'), registry, null, layer('viewport')).y).toBeUndefined()
  })

  it('le nom est dit éditeur seulement, sans être désactivé', () => {
    expect(inertHints(layer('image'), registry, null).name).toEqual({ hint: EDITOR_ONLY, disabled: false })
  })

  it('sans compilation, le chemin du texte n’est pas deviné', () => {
    const hints = inertHints(layer('text'), registry, null)
    expect(hints.alignment).toBeUndefined()
    expect(hints.width).toBeUndefined()
  })
})
