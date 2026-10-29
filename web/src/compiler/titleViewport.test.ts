import { describe, expect, it } from 'vitest'
import type { AssetInfo, AssetRegistry } from '../assets/assetRegistry'
import type { GuiLayer } from '../model/layers'
import { isDynamicViewportText, overlayFits, viewportGeometry, viewportOffset } from '../model/viewport'
import { compileViewport } from './titleViewport'

function layer(id: string, type: GuiLayer['type'], extra: Partial<GuiLayer> = {}): GuiLayer {
  return {
    id, type, name: id, visible: true, locked: false, x: 0, y: 0, width: 18, height: 18,
    alignment: 'left', children: [], lockToViewport: false, opacity: 1, ...extra,
  }
}

const TILE: AssetInfo = {
  id: 'btc:tile', name: 'tile', path: 'btc:gui/tile.png', unicode: '\\uE901', previewUrl: '', width: 16, height: 16, ascent: 7,
}

const REGISTRY: AssetRegistry = {
  assets: [TILE],
  byUnicode: new Map(),
  byId: new Map([[TILE.id, TILE]]),
  glyphWidths: new Map(),
}

/** Positions en pixels de GUI : le viewport en (10, 6), ses enfants à leur place, sans défilement. */
const rects: Record<string, { x: number; y: number }> = { a: { x: 10, y: 6 }, b: { x: 46, y: 24 }, t: { x: 12, y: 8 } }
const rectOf = (id: string) => rects[id] ?? null

function world(extra: Partial<GuiLayer> = {}): GuiLayer {
  return layer('carte', 'viewport', {
    width: 36,
    height: 18,
    children: [layer('a', 'image', { src: TILE.id }), layer('b', 'image', { src: TILE.id, x: 36, y: 18 })],
    ...extra,
  })
}

describe('viewportGeometry', () => {
  it('prend le monde jusqu’au bord de l’enfant le plus éloigné, puis compte les positions du pas', () => {
    // Enfant b : 36 + 18 = 54 de large, 18 + 18 = 36 de haut. Parcours 18 et 18, pas 18 : 2 × 2 positions.
    expect(viewportGeometry(world())).toEqual({ contentWidth: 54, contentHeight: 36, stepX: 18, stepY: 18, columns: 2, rows: 2 })
    // Pas fin de 4 : ceil(18 / 4) + 1 = 6 positions, la dernière collée au bord.
    expect(viewportGeometry(world({ scrollStepX: 4 })).columns).toBe(6)
    expect(viewportOffset(5, 4, 54, 36)).toBe(18)
  })

  it('respecte un monde réglé plus grand que les enfants', () => {
    expect(viewportGeometry(world({ scrollContentWidth: 90 })).columns).toBe(4)
  })

  it('compte les positions sur la fenêtre arrondie, comme le serveur', () => {
    // 35,6 → 36 : parcours 54 - 36 = 18, deux colonnes. Non arrondi, 18,4 / 18 en donnerait trois.
    expect(viewportGeometry(world({ width: 35.6 })).columns).toBe(2)
    expect(compileViewport(world({ width: 35.6 }), { x: 10, y: 6 }, 13, REGISTRY, rectOf).viewport?.width).toBe(36)
  })
})

describe('compileViewport', () => {
  it('avertit des cases de tilemap à asset introuvable, absentes du viewport (3.10)', () => {
    const tiles = layer('t', 'tilemap', { tileCols: 2, tileSize: 16, tiles: [TILE.id, 'btc:disparu', null, 'btc:autre'] })
    const result = compileViewport(world({ children: [tiles] }), { x: 10, y: 6 }, 13, REGISTRY, rectOf)
    expect(result.warnings).toEqual(['Tilemap "t" : 2 case(s) avec un asset introuvable — absentes du viewport en jeu.'])
    expect(result.viewport?.items).toHaveLength(1)
  })

  it('rapporte les images en coordonnées du contenu et produit une clé stable', () => {
    const first = compileViewport(world(), { x: 10, y: 6 }, 13, REGISTRY, rectOf)
    expect(first.warnings).toEqual([])
    expect(first.viewport).toMatchObject({
      name: 'carte', width: 36, height: 18, ascent: 7, stepX: 18, stepY: 18, contentWidth: 54, contentHeight: 36,
      items: [
        { asset: TILE.id, x: 0, y: 0, width: 16, height: 16 },
        { asset: TILE.id, x: 36, y: 18, width: 16, height: 16 },
      ],
    })
    expect(first.viewport?.key).toMatch(/^[0-9a-f]{8}$/)
    expect(compileViewport(world(), { x: 10, y: 6 }, 13, REGISTRY, rectOf).viewport?.key).toBe(first.viewport?.key)
    // Le pas change les trames cuites : la clé suit.
    expect(compileViewport(world({ scrollStepX: 4 }), { x: 10, y: 6 }, 13, REGISTRY, rectOf).viewport?.key).not.toBe(first.viewport?.key)
  })

  it('arrondit x et y des items : un calque fractionnaire ne fait pas refuser le viewport', () => {
    // Calque en (10,4 ; 3,6) relatif au contenu : origine (10, 6) + (10,4 ; 3,6) en pixels de GUI.
    const fractional = (id: string) => (id === 'b' ? { x: 10 + 10.4, y: 6 + 3.6 } : rectOf(id))
    const result = compileViewport(world(), { x: 10, y: 6 }, 13, REGISTRY, fractional)
    expect(result.warnings).toEqual([])
    expect(result.viewport?.items).toEqual([
      { asset: TILE.id, x: 0, y: 0, width: 16, height: 16 },
      { asset: TILE.id, x: 10, y: 4, width: 16, height: 16 },
    ])
  })

  it('renvoie le texte pour une compilation ordinaire, avec un avertissement', () => {
    const withText = world({ children: [...world().children, layer('t', 'text', { text: 'Nord' })] })
    const result = compileViewport(withText, { x: 10, y: 6 }, 13, REGISTRY, rectOf)
    expect(result.texts.map((t) => t.id)).toEqual(['t'])
    expect(result.viewport?.items).toHaveLength(2)
    expect(result.warnings).toHaveLength(1)
  })

  it('refuse comme le serveur : ascent plus haut que la fenêtre, trop de positions', () => {
    const tooHigh = compileViewport(world(), { x: 10, y: 6 }, 30, REGISTRY, rectOf)
    expect(tooHigh.viewport).toBeUndefined()
    expect(tooHigh.warnings[0]).toContain('ascent 24 > hauteur 18')

    const tooMany = compileViewport(world({ scrollStepX: 1, scrollStepY: 1 }), { x: 10, y: 6 }, 13, REGISTRY, rectOf)
    expect(tooMany.viewport).toBeUndefined()
    expect(tooMany.warnings[0]).toContain('361 positions de défilement, maximum 128')
  })

  it('refuse un élément hors de ±4096 px du viewport, comme le serveur', () => {
    const far = (x: number) => (id: string) => (id === 'b' ? { x, y: 24 } : rectOf(id))
    const outside = compileViewport(world(), { x: 10, y: 6 }, 13, REGISTRY, far(10 + 4097))
    expect(outside.viewport).toBeUndefined()
    expect(outside.warnings[0]).toContain('hors de ±4096 px')
    expect(compileViewport(world(), { x: 10, y: 6 }, 13, REGISTRY, far(10 + 4096)).warnings.join()).not.toContain('±4096')
    expect(compileViewport(world(), { x: 10, y: 6 }, 13, REGISTRY, far(10 - 4097)).viewport).toBeUndefined()
  })

  it('refuse un viewport sans image', () => {
    const empty = compileViewport(layer('vide', 'viewport'), { x: 10, y: 6 }, 13, REGISTRY, rectOf)
    expect(empty.viewport).toBeUndefined()
    expect(empty.warnings[0]).toContain('aucune image')
  })
})

describe('compileViewport — textes (limite 1)', () => {
  const ALPHABET = 'uicore:text/d0'
  const WITH_ALPHABET: AssetRegistry = { ...REGISTRY, textAlphabets: [ALPHABET], textAlphabetMaxAscent: { [ALPHABET]: 5 } }
  const withText = (extra: Partial<GuiLayer>) =>
    world({ children: [...world().children, layer('t', 'text', { text: 'Nord', width: 30, height: 8, ...extra })] })

  it('cuit un texte fixe dans les trames : en coordonnées du contenu, avec son alphabet, sa couleur et son alignement', () => {
    const result = compileViewport(withText({ color: '#ffaa00', alignment: 'center' }), { x: 10, y: 6 }, 13, WITH_ALPHABET, rectOf)
    expect(result.warnings).toEqual([])
    expect(result.texts).toEqual([])
    expect(result.lineLayerIds).toEqual(['t'])
    expect(result.viewport?.texts).toEqual([{ text: 'Nord', alphabet: ALPHABET, color: '#FFAA00', x: 2, y: 2, width: 30, height: 8, align: 'center' }])
    expect(result.viewport).not.toHaveProperty('overlays')
    // Le texte entre dans la clé ; sans texte, la clé d'avant (la spécification n'a pas de champ vide).
    expect(result.viewport?.key).not.toBe(compileViewport(world(), { x: 10, y: 6 }, 13, WITH_ALPHABET, rectOf).viewport?.key)
    expect(compileViewport(world(), { x: 10, y: 6 }, 13, WITH_ALPHABET, rectOf).viewport).not.toHaveProperty('texts')
  })

  it('retient le rang d’un texte cuit entre deux images, et rien quand il est au-dessus de tout', () => {
    const [a, b] = world().children
    const between = (text: GuiLayer) => world({ children: [a, text, b] })
    const mid = compileViewport(between(layer('t', 'text', { text: 'Nord', width: 30, height: 8 })), { x: 10, y: 6 }, 13, WITH_ALPHABET, rectOf)
    expect(mid.viewport?.texts?.[0]).toMatchObject({ text: 'Nord', order: 1 })
    // Au-dessus de toutes les images : pas de champ, donc la clé d'avant.
    const top = compileViewport(withText({}), { x: 10, y: 6 }, 13, WITH_ALPHABET, rectOf)
    expect(top.viewport?.texts?.[0]).not.toHaveProperty('order')
    expect(mid.viewport?.key).not.toBe(top.viewport?.key)
  })

  it('lit la couleur comme un texte hors viewport : nom MiniMessage, #rgb, #rrggbb ; sinon blanc et avertissement', () => {
    const colorOf = (color: string) =>
      compileViewport(withText({ color }), { x: 10, y: 6 }, 13, WITH_ALPHABET, rectOf)
    expect(colorOf('gold').viewport?.texts?.[0].color).toBe('#FFAA00')
    expect(colorOf('dark_grey').viewport?.texts?.[0].color).toBe('#555555')
    expect(colorOf('#fa0').viewport?.texts?.[0].color).toBe('#FFAA00')
    expect(colorOf('#ffaa00').warnings).toEqual([])
    const bad = colorOf('turquoise')
    expect(bad.viewport?.texts?.[0].color).toBe('#FFFFFF')
    expect(bad.warnings[0]).toContain('turquoise')
  })

  it('pose un texte à balises ou placeholders par-dessus la trame, et prévient qu’il ne se montre qu’entier', () => {
    const result = compileViewport(withText({ text: '<gold>%player_name%', width: 10 }), { x: 10, y: 6 }, 13, WITH_ALPHABET, rectOf)
    expect(result.viewport?.overlays).toEqual([{ text: '<gold>%player_name%', alphabet: ALPHABET, color: '#FFFFFF', x: 2, y: 2, width: 10, height: 8, align: 'left' }])
    expect(result.viewport).not.toHaveProperty('texts')
    expect(result.warnings).toHaveLength(1)
    expect(result.warnings[0]).toContain('seulement quand il tient entier')

    // Ascent 7 - 2 = 5 à la ligne 0 : au-delà du maximum de l'alphabet, le serveur écarte la police.
    const strict = { ...WITH_ALPHABET, textAlphabetMaxAscent: { [ALPHABET]: 4 } }
    expect(compileViewport(withText({ text: '%x%', width: 10 }), { x: 10, y: 6 }, 13, strict, rectOf).warnings.join()).toContain('ascent 5 > maximum 4')
    // Plus large que la fenêtre : jamais entier, jamais montré.
    expect(compileViewport(withText({ text: '%x%', width: 40 }), { x: 10, y: 6 }, 13, WITH_ALPHABET, rectOf).warnings[0]).toContain('à aucune position')
  })

  it('accepte un viewport qui ne porte que du texte', () => {
    const onlyText = layer('mots', 'viewport', { width: 36, height: 18, scrollContentWidth: 72, children: [layer('t', 'text', { text: 'Nord', width: 30, height: 8 })] })
    const result = compileViewport(onlyText, { x: 10, y: 6 }, 13, WITH_ALPHABET, rectOf)
    expect(result.viewport?.items).toEqual([])
    expect(result.viewport?.texts).toHaveLength(1)
  })

  it('viewport refusé : ses textes retombent au titre, à leur place', () => {
    const refused = compileViewport(withText({}), { x: 10, y: 6 }, 30, WITH_ALPHABET, rectOf)
    expect(refused.viewport).toBeUndefined()
    expect(refused.texts.map((t) => t.id)).toEqual(['t'])
    expect(refused.lineLayerIds).toEqual([])
  })

  it('reconnaît un texte dynamique comme le serveur le traitera', () => {
    expect(isDynamicViewportText('Nord')).toBe(false)
    expect(isDynamicViewportText('50 % de 3 < 4')).toBe(false)
    expect(isDynamicViewportText('<red>Nord')).toBe(true)
    expect(isDynamicViewportText('%player_name%')).toBe(true)
    expect(overlayFits({ x: 2, y: 2, width: 10, height: 8 }, { x: 0, y: 0 }, { width: 36, height: 18 })).toBe(true)
    expect(overlayFits({ x: 2, y: 2, width: 10, height: 8 }, { x: 18, y: 0 }, { width: 36, height: 18 })).toBe(false)
  })
})
