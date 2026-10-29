import { afterEach, describe, expect, test, vi } from 'vitest'
import { buildRegistry, EMPTY_REGISTRY, type AssetRegistry } from './assetRegistry'
import { glyphAdvance, knownAssetSize, measureAsset } from './assetSize'

const ASSET = { id: 'a', name: 'a', path: '', unicode: '', previewUrl: '' }

/** `Image` factice : charge ou échoue au prochain tour de boucle, selon `outcome`. */
function stubImage(outcome: { loads: boolean; width?: number; height?: number }) {
  vi.stubGlobal('localStorage', { getItem: () => null })
  vi.stubGlobal(
    'Image',
    class {
      onload: (() => void) | null = null
      onerror: (() => void) | null = null
      naturalWidth = outcome.width ?? 0
      naturalHeight = outcome.height ?? 0
      set src(_value: string) {
        queueMicrotask(() => (outcome.loads ? this.onload?.() : this.onerror?.()))
      }
    },
  )
}

describe('measureAsset — repli de taille (F-07)', () => {
  afterEach(() => vi.unstubAllGlobals())
  const registry = buildRegistry({ assets: [{ ...ASSET, id: 'btc:photo' }], glyphWidths: {} })

  test('une image qui ne charge pas se signale et n’est pas mémorisée', async () => {
    stubImage({ loads: false })
    const warn = vi.spyOn(console, 'warn').mockImplementation(() => {})
    const failed = await measureAsset('btc:photo', registry)
    expect(failed).toMatchObject({ width: 16, height: 16, failed: true })
    expect(warn).toHaveBeenCalledWith(expect.stringContaining('btc:photo'))

    stubImage({ loads: true, width: 128, height: 64 })
    const retried = await measureAsset('btc:photo', registry)
    expect(retried).toMatchObject({ width: 128, height: 64 })
    expect(retried.failed).toBeUndefined()
    warn.mockRestore()
  })
})

describe('glyphAdvance', () => {
  // F-06 / S-04 : le client dessine la case entière (`width`) mais n'avance que de la partie opaque.
  const wide = { ...ASSET, width: 128, height: 128 }

  test("l'avance mesurée par le serveur fait foi, espacement compris", () => {
    expect(glyphAdvance({ ...wide, advance: 101 }, EMPTY_REGISTRY, 0xe900)).toBe(101)
  })

  test("une case vide n'avance que de l'espacement", () => {
    expect(glyphAdvance({ ...wide, advance: 1 }, EMPTY_REGISTRY, 0xe900)).toBe(1)
  })

  test('sans avance mesurée, une texture opaque avance de sa largeur plus un', () => {
    expect(glyphAdvance(wide, EMPTY_REGISTRY, 0xe900)).toBe(129)
  })

  test("sans avance, la largeur mesurée par codepoint prime sur la case dessinée", () => {
    const registry: AssetRegistry = { ...EMPTY_REGISTRY, glyphWidths: new Map([[0xe900, 7]]) }
    expect(glyphAdvance(wide, registry, 0xe900)).toBe(8)
  })

  test("un glyphe sans aucune mesure avance de 16 plus un", () => {
    expect(glyphAdvance(ASSET, EMPTY_REGISTRY, 0xe900)).toBe(17)
  })
})

describe('knownAssetSize', () => {
  test('les métriques du provider font foi : c’est la taille de rendu en jeu', () => {
    expect(knownAssetSize({ ...ASSET, width: 44, height: 18, ascent: 8 })).toEqual({
      width: 44,
      height: 18,
      fromGlyphMetrics: true,
    })
  })

  test('sans métriques, seule la mesure du PNG peut répondre', () => {
    expect(knownAssetSize(ASSET)).toBeNull()
  })

  test('une largeur sans hauteur ne suffit pas', () => {
    expect(knownAssetSize({ ...ASSET, width: 44 })).toBeNull()
  })

  test('un asset absent ne prétend à aucune taille', () => {
    expect(knownAssetSize(undefined)).toBeNull()
  })
})
