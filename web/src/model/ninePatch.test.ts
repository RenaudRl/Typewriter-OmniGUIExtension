import { describe, expect, test } from 'vitest'
import { ninePatchMinimumSize, type GuiLayer } from './layers'
import {
  ninePatchCenterTiles,
  ninePatchChar,
  ninePatchCharEscaped,
  ninePatchCodepoint,
  ninePatchKey,
  ninePatchTextureFile,
  titleBandsAfterLayers,
} from './ninePatch'

function ninePatch(overrides: Partial<GuiLayer> = {}): GuiLayer {
  return {
    id: 'l1',
    type: 'ninepatch',
    name: 'fond',
    visible: true,
    locked: false,
    x: 0,
    y: 0,
    width: 72,
    height: 36,
    alignment: 'left',
    children: [],
    lockToViewport: false,
    opacity: 1,
    src: 'gui/panel.png',
    ninePatchInsets: { top: 4, right: 4, bottom: 4, left: 4 },
    ...overrides,
  } as GuiLayer
}

describe('ninePatchKey', () => {
  test('rend la même clé pour une géométrie identique', () => {
    expect(ninePatchKey(ninePatch())).toBe(ninePatchKey(ninePatch()))
  })

  test('change de clé quand une marge change', () => {
    const autre = ninePatch({ ninePatchInsets: { top: 6, right: 4, bottom: 4, left: 4 } })
    expect(ninePatchKey(autre)).not.toBe(ninePatchKey(ninePatch()))
  })

  test('change de clé quand la taille change', () => {
    expect(ninePatchKey(ninePatch({ width: 90 }))).not.toBe(ninePatchKey(ninePatch()))
  })

  test('change de clé quand la texture source change', () => {
    expect(ninePatchKey(ninePatch({ src: 'gui/autre.png' }))).not.toBe(ninePatchKey(ninePatch()))
  })

  test('rend une clé hexadécimale de huit caractères', () => {
    expect(ninePatchKey(ninePatch())).toMatch(/^[0-9a-f]{8}$/)
  })

  /**
   * Goldens PARTAGÉS avec `NinePatchAssetGeneratorTest` (Kotlin) : les deux côtés doivent rendre
   * exactement ces clés, sinon la police pointe vers une texture que le serveur n'a pas générée (F2.6).
   */
  test('golden commun : largeur fractionnaire tronquée, marge négative à 0, marges absentes à 4', () => {
    const layer = ninePatch({
      src: 'minecraft:gui/a.png',
      width: 12.5,
      height: 20,
      ninePatchInsets: { top: 3, right: -1 } as GuiLayer['ninePatchInsets'],
      ninePatchEdgeMode: 'repeat',
    })
    expect(ninePatchKey(layer)).toBe('d8ce88e7')
  })

  test('golden commun : taille et marges absentes prennent les défauts du serveur', () => {
    // Une couche lue d'un JSON incomplet : les champs manquent vraiment, le type ne le sait pas.
    const sansTaille = {
      ...ninePatch({ src: 'minecraft:gui/a.png', ninePatchInsets: undefined }),
      width: undefined,
      height: undefined,
    } as unknown as GuiLayer
    expect(ninePatchKey(sansTaille)).toBe('0bb37a0f')
  })
})

describe('ninePatchTextureFile', () => {
  test('range la texture sous gui/ninepatch et la nomme par sa clé', () => {
    const layer = ninePatch()
    expect(ninePatchTextureFile(layer)).toBe(`gui/ninepatch/${ninePatchKey(layer)}.png`)
  })
})

/**
 * Le point resté ouvert du chantier V3 : les codepoints de 9-slice ne doivent pas tomber dans la
 * zone d'usage privé du plan de base, où vivent les glyphes CraftEngine (`GLYPH_UNICODE_BASE`
 * = 0xE000) et les space fonts MagicDigit. Une collision produit un carré blanc en jeu.
 */
describe('ninePatchCodepoint', () => {
  test('reste dans le plan supplémentaire d’usage privé, hors de la zone BMP', () => {
    const codepoint = ninePatchCodepoint(ninePatch())
    expect(codepoint).toBeGreaterThanOrEqual(0xf0000)
    expect(codepoint).toBeLessThan(0x100000)
  })

  test('n’entre jamais dans la zone d’usage privé du plan de base', () => {
    for (let width = 18; width < 200; width += 7) {
      const codepoint = ninePatchCodepoint(ninePatch({ width }))
      expect(codepoint < 0xe000 || codepoint > 0xf8ff).toBe(true)
    }
  })

  test('le caractère rendu correspond au codepoint', () => {
    const layer = ninePatch()
    expect(ninePatchChar(layer)).toBe(String.fromCodePoint(ninePatchCodepoint(layer)))
  })

  test('la forme échappée tient sur cinq chiffres hexadécimaux majuscules', () => {
    expect(ninePatchCharEscaped(ninePatch())).toMatch(/^\\u[0-9A-F]{5}$/)
  })
})

// Référence : `NinePatchAssetGenerator.drawFit` appliqué à la cellule centrale (T7, BD-05). Recette :
// texture 32 × 32, marges 4 (centre source 24 × 24), calque 40 × 30 (centre 32 × 22).
describe('ninePatchCenterTiles', () => {
  const source = { width: 32, height: 32 }
  const insets = { top: 4, right: 4, bottom: 4, left: 4 }
  const tiles = (center: Parameters<typeof ninePatchCenterTiles>[0], fill = true, target = { width: 40, height: 30 }) =>
    ninePatchCenterTiles(center, fill, source, insets, target)

  test('none laisse le centre creux', () => {
    expect(tiles('none')).toEqual([])
  })

  test('« Remplir le centre » décoché laisse le centre creux, quel que soit le mode', () => {
    expect(tiles('repeat', false)).toEqual([])
    expect(tiles('stretch', false)).toEqual([])
  })

  test('stretch étire une seule tuile sur tout le centre', () => {
    expect(tiles('stretch')).toEqual([{ x: 0, y: 0, width: 32, height: 22 }])
  })

  test('repeat tuile depuis le coin haut gauche et laisse le débord à découper', () => {
    expect(tiles('repeat')).toEqual([
      { x: 0, y: 0, width: 24, height: 24 },
      { x: 24, y: 0, width: 24, height: 24 },
    ])
  })

  test('round arrondit le nombre de tuiles et les ajuste à la cellule', () => {
    expect(tiles('round')).toEqual([{ x: 0, y: 0, width: 32, height: 22 }])
    // Centre de 60 : 2,5 tuiles de 24 → 3 tuiles de 20.
    expect(tiles('round', true, { width: 68, height: 30 }).map((t) => [t.x, t.width])).toEqual([[0, 20], [20, 20], [40, 20]])
  })

  test('ne pose rien quand les marges avalent la texture ou le calque', () => {
    expect(ninePatchCenterTiles('repeat', true, { width: 8, height: 32 }, insets, { width: 40, height: 30 })).toEqual([])
    expect(ninePatchCenterTiles('repeat', true, source, insets, { width: 8, height: 30 })).toEqual([])
  })

  test('une cellule 1×1 sur un grand calque retombe sur une tuile étirée au lieu de milliers de div', () => {
    const one = { top: 1, right: 1, bottom: 1, left: 1 }
    expect(ninePatchCenterTiles('repeat', true, { width: 3, height: 3 }, one, { width: 176, height: 166 }))
      .toEqual([{ x: 0, y: 0, width: 174, height: 164 }])
  })
})

describe('titleBandsAfterLayers', () => {
  const np = (id: string, overrides: Partial<GuiLayer> = {}) => ninePatch({ id, ...overrides })
  const container = (children: GuiLayer[]) => ({ ...ninePatch({ id: 'c', type: 'container' }), children })

  test('numérote les bandes dans l’ordre de l’arbre, après le calque qui porte le ninepatch', () => {
    const layers = [np('a'), ninePatch({ id: 'img', type: 'image' }), np('b')]
    expect(titleBandsAfterLayers(layers)).toEqual([[1], [], [2]])
  })

  test('compte un ninepatch imbriqué pour son calque racine et ignore les calques cachés', () => {
    const layers = [container([np('a'), np('b')]), np('caché', { visible: false }), np('c')]
    expect(titleBandsAfterLayers(layers)).toEqual([[1, 2], [], [3]])
  })

  test('ne rend aucune bande sans ninepatch', () => {
    expect(titleBandsAfterLayers([ninePatch({ id: 'img', type: 'image' })])).toEqual([[]])
  })
})

// Référence : `NinePatchAssetGenerator` écarte un calque plus petit que ses marges, lues par
// `Insets.from` (défaut 4, jamais négatives). L'éditeur ne doit pas laisser descendre en dessous.
describe('ninePatchMinimumSize', () => {
  test('somme des marges opposées, 4 par défaut', () => {
    expect(ninePatchMinimumSize({})).toEqual({ width: 8, height: 8 })
    expect(ninePatchMinimumSize({ ninePatchInsets: { top: 3, right: 5, bottom: 2, left: 6 } })).toEqual({ width: 11, height: 5 })
  })

  test('une marge négative compte pour 0, une marge absente pour 4, comme au serveur', () => {
    const insets = { top: -2, right: 5, left: -3 } as unknown as GuiLayer['ninePatchInsets']
    expect(ninePatchMinimumSize({ ninePatchInsets: insets })).toEqual({ width: 5, height: 4 })
  })

  test('jamais moins de 1 px', () => {
    expect(ninePatchMinimumSize({ ninePatchInsets: { top: 0, right: 0, bottom: 0, left: 0 } })).toEqual({ width: 1, height: 1 })
  })
})
