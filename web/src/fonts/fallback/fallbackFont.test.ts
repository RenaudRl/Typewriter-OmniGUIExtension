import { describe, expect, it } from 'vitest'
import { VANILLA_ADVANCES } from '../../render/vanillaAdvances'
import {
  buildFallbackFont,
  EXTRA_ADVANCES,
  extractGuiLineTexts,
  parseGlyphs,
  renderSample,
  sha256Hex,
  textAdvance,
  validateGlyph,
} from '../../../tools/fallback-font-core.mts'
import glyphsText from './glyphs.txt?raw'
import committedJson from './omnigui-fallback.json?raw'
import committedPngUrl from './omnigui-fallback.png?inline'
import vitrineRaw from '../../fixtures/vitrine/gui_vitrine_e0.json?raw'

const glyphs = parseGlyphs(glyphsText)
const byCp = new Map(glyphs.map((g) => [g.cp, g]))
const font = buildFallbackFont(glyphsText)

/** Rightmost inked column + 1, measured on the raw matrix (independent of the generator). */
const inkWidth = (rows: readonly string[]): number =>
  Math.max(0, ...rows.map((row) => row.lastIndexOf('#') + 1))

const NOT_DRAWN = 0xd7 // the multiplication sign

describe('fallback font: advances', () => {
  it('draws every printable ASCII character', () => {
    for (let cp = 0x20; cp <= 0x7e; cp++) expect(byCp.has(cp), `U+${cp.toString(16)}`).toBe(true)
  })

  it('draws every character of VANILLA_ADVANCES that lives in Latin-1', () => {
    const latin1 = Object.keys(VANILLA_ADVANCES).map(Number).filter((cp) => cp <= 0xff)
    expect(latin1.length).toBeGreaterThan(95)
    for (const cp of latin1) expect(byCp.has(cp), `U+${cp.toString(16)}`).toBe(true)
  })

  it('has ink width + 1 == VANILLA_ADVANCES for every inked character of the table', () => {
    for (const [key, advance] of Object.entries(VANILLA_ADVANCES)) {
      const glyph = byCp.get(Number(key))
      if (!glyph || Number(key) === 0x20) continue
      expect(inkWidth(glyph.rows) + 1, `U+${Number(key).toString(16)}`).toBe(advance)
      expect(font.table.glyphs[String.fromCodePoint(glyph.cp)].advance).toBe(advance)
    }
  })

  it('gives the space no ink and the table advance as is (the +1 rule does not apply)', () => {
    const space = byCp.get(0x20)
    expect(space?.rows).toEqual([])
    expect(font.table.glyphs[' ']).toMatchObject({ w: 0, advance: VANILLA_ADVANCES[0x20] })
  })

  it('gives every other character ink width + 1 == its advance, the base letter advance for accents', () => {
    for (const glyph of glyphs) {
      if (glyph.cp === 0x20 || VANILLA_ADVANCES[glyph.cp] !== undefined) continue
      const advance = font.table.glyphs[String.fromCodePoint(glyph.cp)].advance
      expect(inkWidth(glyph.rows) + 1, `U+${glyph.cp.toString(16)}`).toBe(advance)
      if (EXTRA_ADVANCES[glyph.cp] !== undefined) continue
      const base = String.fromCodePoint(glyph.cp).normalize('NFD').codePointAt(0) ?? 0
      expect(advance, `U+${glyph.cp.toString(16)} follows its base letter`).toBe(VANILLA_ADVANCES[base])
    }
  })

  it('covers the accented Latin-1 letters', () => {
    for (let cp = 0xc0; cp <= 0xff; cp++) {
      if (cp === NOT_DRAWN) continue
      expect(byCp.has(cp), `U+${cp.toString(16)}`).toBe(true)
    }
  })

  it('refuses a matrix wider than its ink or breaking the rule', () => {
    expect(() => validateGlyph({ cp: 0x41, rows: ['##', '##'], above: 2, width: 2 })).toThrow(/advance/)
    expect(() => validateGlyph({ cp: 0x41, rows: ['#.', '#.'], above: 2, width: 2 })).toThrow(/rightmost column/)
  })
})

describe('fallback font: generation', () => {
  it('is deterministic: two builds give the same sha256', async () => {
    const again = buildFallbackFont(glyphsText)
    expect(await sha256Hex(again.png)).toBe(await sha256Hex(font.png))
    expect(await sha256Hex(again.json)).toBe(await sha256Hex(font.json))
  })

  it('matches the committed sheet and table (regenerate with tools/build-fallback-font.mts)', async () => {
    expect(committedJson).toBe(font.json)
    const committedPng = Uint8Array.from(atob(committedPngUrl.split(',')[1]), (c) => c.charCodeAt(0))
    expect(await sha256Hex(committedPng)).toBe(await sha256Hex(font.png))
  })

  it('writes a bitmap sheet, not a vector font', () => {
    expect([...font.png.subarray(1, 4)]).toEqual([0x50, 0x4e, 0x47])
    expect(font.table.sheetWidth * font.table.sheetHeight).toBe(font.mask.length)
    expect(font.mask.some((px) => px === 1)).toBe(true)
  })
})

describe('fallback font: sample sheet', () => {
  const titles = extractGuiLineTexts(vitrineRaw)

  it('reads the real titles of the showcase', () => {
    expect(titles).toEqual([
      'Vue A sur 4',
      'nine-patch + glyphes 32 et 16',
      'Vue B sur 4',
      'Vue C sur 4',
      'Vue D sur 4',
    ])
  })

  it('measures a title with the vanilla advances, <shift> included', () => {
    const expected = [...'Vue A sur 4'].reduce((sum, ch) => sum + VANILLA_ADVANCES[ch.codePointAt(0) ?? 0], 0)
    expect(textAdvance(font.table, 'Vue A sur 4')).toBe(expected)
    expect(textAdvance(font.table, 'Vue<shift:-3>A')).toBe(textAdvance(font.table, 'VueA') - 3)
  })

  it('renders the same sheet twice', async () => {
    const a = renderSample(font, titles)
    const b = renderSample(font, titles)
    expect(a.width).toBeGreaterThan(0)
    expect(await sha256Hex(a.rgba)).toBe(await sha256Hex(b.rgba))
  })
})
