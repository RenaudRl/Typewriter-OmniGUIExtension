import { beforeAll, describe, expect, it, vi } from 'vitest'
import e0 from '../fixtures/vitrine/gui_vitrine_e0.json'
import { buildRegistry, type AssetInfo } from '../assets/assetRegistry'
import { containerMeta } from '../model/container'
import { flattenLayers } from '../model/layerOps'
import { parseLayers } from '../model/layers'
import { ninePatchAdvances, titleBandsAfterLayers } from '../model/ninePatch'
import { layersForViewTitle } from '../model/viewLayers'
import { layoutTitle } from './TitleRenderer'

/**
 * `gui_vitrine_e0` (page de recette du 17/10) : quatre vues de même taille, chacune avec SON titre
 * compilé. Les calques de la vue A sont visibles, ceux de B, C et D masqués — l'éditeur n'a pas
 * d'autre moyen de les départager. Le jeu ne dessine que le titre de la vue ouverte.
 */
beforeAll(() => vi.stubGlobal('localStorage', { getItem: () => null, setItem: () => {}, removeItem: () => {} }))

const layers = parseLayers(e0._visual_layers)
const titleOf = (viewId: string) => e0.views.find((view) => view.id === viewId)!.title
const NOTHING_ELSE_DRAWN = () => false

/** Premier glyphe image du titre de chaque vue : sa texture, son codepoint et le calque qu'il dessine. */
const FIRST_GLYPH = {
  vue_a: { codepoint: 0xec84, size: { width: 32, height: 32 }, layerId: 'vit-e0-vue_a-2' },
  vue_b: { codepoint: 0xe8ab, size: { width: 64, height: 64 }, layerId: 'vit-e0-vue_b-2' },
  vue_c: { codepoint: 0xea8f, size: { width: 96, height: 32 }, layerId: 'vit-e0-vue_c-2' },
} as const

function registryFor(viewId: keyof typeof FIRST_GLYPH) {
  const { codepoint, size } = FIRST_GLYPH[viewId]
  const asset: AssetInfo = {
    id: `recette:${viewId}`,
    name: viewId,
    path: `recette:${viewId}.png`,
    unicode: `\\u${codepoint.toString(16).toUpperCase()}`,
    previewUrl: '',
    ...size,
    advance: size.width + 1,
    ascent: 7,
  }
  return buildRegistry({ assets: [asset], glyphWidths: {} })
}

const paintedIds = (viewId: string) => {
  const { layers: rendered, silentIds } = layersForViewTitle(layers, titleOf(viewId), NOTHING_ELSE_DRAWN)
  return flattenLayers(rendered).filter((layer) => layer.visible && !silentIds.has(layer.id)).map((layer) => layer.id)
}

describe('vitrine E0 — la seule vue active est rendue', () => {
  it.each([
    ['vue_a', 'vit-e0-vue_a-1'],
    ['vue_b', 'vit-e0-vue_b-1'],
    ['vue_c', 'vit-e0-vue_c-1'],
  ])('%s : seul son panneau ninepatch est peint, même quand le calque est masqué', (viewId, panelId) => {
    expect(paintedIds(viewId)).toEqual([panelId])
  })

  it('vue_d, sans ninepatch dans son titre : aucun panneau des autres vues ne reste', () => {
    expect(paintedIds('vue_d')).toEqual([])
  })

  it('un calque que le titre dessine déjà reste en place, pour que le canevas et la compilation le retrouvent', () => {
    const { silentIds } = layersForViewTitle(layers, titleOf('vue_b'), (layer) => layer.id === 'vit-e0-vue_b-2')
    expect(silentIds.has('vit-e0-vue_b-2')).toBe(false)
    expect(silentIds.has('vit-e0-vue_a-2')).toBe(true)
  })
})

describe('vitrine E0 — placement des images du titre, comparé à ce que la page déclare', () => {
  const origin = containerMeta('CHEST_6_ROW').titleOrigin.x

  it.each(['vue_a', 'vue_b', 'vue_c'] as const)(
    '%s : la première image est à la place de son calque (x du calque − origine du titre)',
    (viewId) => {
      const { layers: rendered, silentIds } = layersForViewTitle(layers, titleOf(viewId), NOTHING_ELSE_DRAWN)
      const advances = ninePatchAdvances(rendered, silentIds)

      const { placed } = layoutTitle(titleOf(viewId), registryFor(viewId), advances)

      const declared = layers.find((layer) => layer.id === FIRST_GLYPH[viewId].layerId)!
      const image = placed.find((item) => (item.node as { props: { style: { width?: number } } }).props.style.width === declared.width)
      expect((image!.node as { props: { style: { left: number } } }).props.style.left).toBe(declared.x - origin)
    },
  )

  it('le N-ième ninepatch du titre ouvre la bande N, sans compter ceux des autres vues', () => {
    const { layers: rendered, silentIds } = layersForViewTitle(layers, titleOf('vue_b'), NOTHING_ELSE_DRAWN)
    const bands = titleBandsAfterLayers(rendered, silentIds)
    const rootIds = rendered.map((layer) => layer.id)

    expect(bands[rootIds.indexOf('vit-e0-vue_b-1')]).toEqual([1])
    expect(bands[rootIds.indexOf('vit-e0-vue_a-1')]).toEqual([])
  })
})
