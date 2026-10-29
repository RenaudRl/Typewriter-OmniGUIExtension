import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { AssetPayloadSchema, buildRegistry, glyphFor, resolveLayerSrc, withAscentOrigins, type AssetInfo } from './assetRegistry'

const asset = (id: string, unicode: string, font?: string): AssetInfo => ({ id, name: id, path: '', unicode, previewUrl: '', font })

describe('AssetPayloadSchema', () => {
  it("garde l'avance du curseur envoyée à côté de la case dessinée", () => {
    const payload = AssetPayloadSchema.parse({
      assets: [{ id: 'a', name: 'a', path: '', unicode: '', previewUrl: '', width: 128, height: 128, advance: 101 }],
      glyphWidths: {},
    })
    expect(payload.assets[0]).toMatchObject({ width: 128, height: 128, advance: 101 })
  })
})

describe('buildRegistry — codepoints hors plan de base (2.2)', () => {
  it.each([['\\ue800', 0xe800], ['\\uF0001', 0xf0001], ['\\u10FFFD', 0x10fffd]])('relit %s en un seul caractère', (unicode, codepoint) => {
    const registry = buildRegistry({ assets: [asset('a', unicode)], glyphWidths: {} })
    expect([...registry.byUnicode.keys()]).toEqual([String.fromCodePoint(codepoint)])
  })
})

describe('glyphFor', () => {
  const woodcutting = asset('skills:woodcutting', '\\ue013', 'skills:skills')
  const registry = buildRegistry({ assets: [woodcutting], glyphWidths: {} })
  const char = String.fromCodePoint(0xe013)

  it('rend le glyphe dans sa propre police', () => {
    expect(glyphFor(registry, char, 'skills:skills')).toBe(woodcutting)
  })

  it("ne le prend pas pour le même codepoint écrit dans la police par défaut", () => {
    // En jeu, `` sans police est l'emoji de minecraft:default, pas la bannière.
    expect(glyphFor(registry, char, undefined)).toBeUndefined()
    expect(glyphFor(registry, char, 'minecraft:default')).toBeUndefined()
  })

  it('le garde dans une police gui:ascent_N, qui recopie le glyphe à une autre hauteur', () => {
    expect(glyphFor(registry, char, 'gui:ascent_5')).toBe(woodcutting)
  })

  // CE-01 : `flags:flag1` et `grades_v2:es/ascendant_bois` sont tous deux U+E031, chacun dans sa police.
  // Rangés à une hauteur, ils passent dans `gui:ascent_<n>` : la police ne dit plus d'où ils viennent,
  // seul le titre compilé le sait. Sans lui, le dernier asset du registre l'emportait.
  describe('dans une police gui:ascent_N, deux assets au même codepoint', () => {
    const flag = asset('flags:flag1', '\\ue031', 'flags:flags')
    const ascendant = asset('grades_v2:es/ascendant_bois', '\\ue031', 'grades_v2:grades_v2')
    const twin = buildRegistry({ assets: [flag, ascendant], glyphWidths: {} })
    const flagChar = String.fromCodePoint(0xe031)

    it("se départagent par l'asset que le titre compilé y a rangé", () => {
      const registry = withAscentOrigins(twin, [{ assetId: 'flags:flag1', char: '\\uE031', ascent: -37 }])
      expect(glyphFor(registry, flagChar, 'gui:ascent_neg37')).toBe(flag)
    })

    it("ne confondent pas deux hauteurs : l'origine est propre à la police", () => {
      const registry = withAscentOrigins(twin, [{ assetId: 'flags:flag1', char: flagChar, ascent: -37 }])
      expect(glyphFor(registry, flagChar, 'gui:ascent_neg77')).toBe(ascendant)
    })
  })

  it('garde un asset sans police déclarée, quelle que soit la police du texte', () => {
    const bare = asset('standalone:icone', '\\ue100')
    expect(glyphFor(buildRegistry({ assets: [bare], glyphWidths: {} }), String.fromCodePoint(0xe100), undefined)).toBe(bare)
  })

  it("retrouve le glyphe de la bonne police quand deux polices partagent le codepoint", () => {
    const emoji = asset('emoji:rire', '\\ue013', 'minecraft:default')
    const shared = buildRegistry({ assets: [emoji, woodcutting], glyphWidths: {} })
    expect(glyphFor(shared, char, undefined)).toBe(emoji)
    expect(glyphFor(shared, char, 'skills:skills')).toBe(woodcutting)
  })
})

describe('resolveLayerSrc - jeton de l\'editeur', () => {
  const registry = buildRegistry({ assets: [], glyphWidths: {} })

  beforeEach(() => vi.stubGlobal('localStorage', { getItem: () => 'secret-token', setItem: () => {}, removeItem: () => {} }))
  afterEach(() => vi.unstubAllGlobals())

  it.each(['https://evil.test/x.png', 'http://evil.test/x.png', '//evil.test/x.png', '/\\evil.test/x.png', '/\t/evil.test/x.png'])(
    'n\'envoie pas le jeton a l\'URL externe %s',
    (src) => {
      const url = resolveLayerSrc(src, registry)
      expect(url).toBe(src)
      expect(url).not.toContain('token=')
    },
  )

  it('attache le jeton a un chemin relatif a l\'origine de l\'editeur', () => {
    expect(resolveLayerSrc('/textures?id=a', registry)).toBe('/textures?id=a&token=secret-token')
  })

  it('attache le jeton a un asset custom', () => {
    expect(resolveLayerSrc('logo.png', registry)).toBe('/assets/custom/logo.png?token=secret-token')
  })
})
