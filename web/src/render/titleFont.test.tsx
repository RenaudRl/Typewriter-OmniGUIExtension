import { Fragment } from 'react'
import { renderToStaticMarkup } from 'react-dom/server'
import { afterEach, beforeAll, describe, expect, it, vi } from 'vitest'
import { buildRegistry } from '../assets/assetRegistry'
import { LoadedClientJar } from '../clientjar/clientAssets'
import { FONT_PROVIDERS_PATH } from '../clientjar/extractWhitelisted'
import { pngHeader } from '../clientjar/syntheticZip'
import styles from '../styles.css?raw'
import { LEGACY_PROFILE, type EditorProfile } from '../net/health'
import { layoutTitle } from './TitleRenderer'
import { FALLBACK_TITLE_FONT, selectTitleFont, TTF_TITLE_FONT, type TitleFont } from './titleFont'
import { VANILLA_ADVANCES } from './vanillaAdvances'

/** Les URL d'aperçu lisent le jeton de session dans localStorage, absent sous Node. */
beforeAll(() => vi.stubGlobal('localStorage', { getItem: () => null, setItem: () => {}, removeItem: () => {} }))

const PUBLIC: EditorProfile = { kind: 'public', capabilities: new Set() }
const SHEETS = 'assets/minecraft/textures/font/'

/** ASCII 0x20-0x7F in rows of 16, then nothing: the layout of a vanilla `ascii.png`, minus its pixels. */
const ASCII_ROWS = [0x20, 0x30, 0x40, 0x50, 0x60, 0x70].map((first) =>
  Array.from({ length: 16 }, (_, i) => String.fromCodePoint(first + i)).join(''),
)

const encode = (value: unknown) => new TextEncoder().encode(JSON.stringify(value))

/** A jar made up here: sheets are bare PNG headers (the renderer reads sizes, never pixels), no Mojang file anywhere. */
function syntheticJar(providers: unknown[] = defaultProviders()): LoadedClientJar {
  return new LoadedClientJar({
    version: '0.0.0-synthetic',
    assets: new Map([
      [FONT_PROVIDERS_PATH, encode({ providers })],
      [`${SHEETS}ascii.png`, pngHeader(128, 48)],
      [`${SHEETS}accented.png`, pngHeader(36, 12)],
    ]),
  })
}

function defaultProviders(): unknown[] {
  return [
    { type: 'bitmap', file: 'minecraft:font/ascii.png', ascent: 7, chars: ASCII_ROWS },
    { type: 'bitmap', file: 'minecraft:font/accented.png', height: 12, ascent: 10, chars: ['éàè'] },
    { type: 'space', advances: { ' ': 4 } },
  ]
}

const jars: LoadedClientJar[] = []
const jarOf = (providers?: unknown[]) => {
  const jar = syntheticJar(providers)
  jars.push(jar)
  return jar
}
afterEach(() => jars.splice(0).forEach((jar) => jar.dispose()))

const registry = buildRegistry({ assets: [], glyphWidths: {} })
const propsOf = (node: unknown) => (node as { props: { style: { left: number; top: number } } }).props
const lefts = (title: string, font: TitleFont) => layoutTitle(title, registry, undefined, font).placed.map((p) => propsOf(p.node).style.left)

describe('selectTitleFont: B first, then the bundled sheet, then the TTF of the inherited profile', () => {
  it('draws from the imported jar when there is one', () => {
    const jar = jarOf()
    for (const profile of [PUBLIC, LEGACY_PROFILE]) {
      const font = selectTitleFont(jar, profile)
      expect(font.source).toBe('client')
      expect(font.glyph(0x41)?.sheetUrl).toBe(jar.imageUrl(`${SHEETS}ascii.png`))
    }
  })

  it('reads cells off the grid of default.json, scaled by the provider height', () => {
    const font = selectTitleFont(jarOf(), PUBLIC)
    // 'A' = 0x41: row 2, column 1 of an 8 x 8 grid.
    expect(font.glyph(0x41)).toMatchObject({ x: 8, y: 16, cellWidth: 8, cellHeight: 8, scale: 1, ascent: 7 })
    expect(font.glyph(0xe9)).toMatchObject({ x: 0, y: 0, cellWidth: 12, cellHeight: 12, scale: 1, ascent: 10 })
  })

  it('falls back to the bundled sheet when no jar was imported (public) and keeps the TTF (inherited)', () => {
    const publicFont = selectTitleFont(null, PUBLIC)
    expect(publicFont).toBe(FALLBACK_TITLE_FONT)
    expect(publicFont.glyph(0x41)?.sheetUrl).toMatch(/^data:image\/png;base64,/)
    expect(selectTitleFont(null, LEGACY_PROFILE)).toBe(TTF_TITLE_FONT)
  })

  it('takes a character the jar lacks from the bundled sheet, not from nowhere', () => {
    const font = selectTitleFont(jarOf([defaultProviders()[0]]), PUBLIC) // no accented sheet
    expect(font.glyph(0x41)?.sheetUrl).toMatch(/^blob:/)
    expect(font.glyph(0xe9)?.sheetUrl).toMatch(/^data:image\/png/)
  })

  it('lets the first provider keep a character it shares with a later one', () => {
    const dup = { type: 'bitmap', file: 'minecraft:font/accented.png', height: 12, ascent: 10, chars: ['A'] }
    const font = selectTitleFont(jarOf([defaultProviders()[0], dup]), PUBLIC)
    expect(font.glyph(0x41)).toMatchObject({ cellWidth: 8, ascent: 7 })
  })

  it('ignores a jar without usable sheets: public falls back, inherited keeps its TTF', () => {
    const noProviders = new LoadedClientJar({ version: '0', assets: new Map() })
    expect(selectTitleFont(noProviders, PUBLIC).source).toBe('fallback')
    expect(selectTitleFont(noProviders, LEGACY_PROFILE).source).toBe('ttf')
  })

  it('refuses a sheet named outside textures/font and a damaged sheet', () => {
    const hostile = [
      { type: 'bitmap', file: 'minecraft:../gui/container/generic_54.png', ascent: 7, chars: ['A'] },
      { type: 'bitmap', file: 'other:font/ascii.png', ascent: 7, chars: ['A'] },
      { type: 'bitmap', file: 'minecraft:font/missing.png', ascent: 7, chars: ['A'] },
    ]
    const jar = jarOf(hostile)
    expect(selectTitleFont(jar, PUBLIC).source).toBe('fallback')
  })
})

describe('selectTitleFont: a hostile default.json never reaches the render', () => {
  const ascii = (chars: string[]) => ({ type: 'bitmap', file: 'minecraft:font/ascii.png', ascent: 7, chars })

  it('survives 349 000 empty rows (a 1 MiB file), which used to overflow Math.max(...rows)', () => {
    const jar = jarOf([ascii(Array.from({ length: 349_000 }, () => ''))])
    expect(() => selectTitleFont(jar, PUBLIC)).not.toThrow()
    expect(selectTitleFont(jar, PUBLIC).source).toBe('fallback')
    expect(selectTitleFont(jar, LEGACY_PROFILE).source).toBe('ttf')
  })

  it('refuses more than 256 rows or a row of more than 256 code points, and takes a row of exactly 256', () => {
    const row = (columns: number) => Array.from({ length: columns }, (_, c) => String.fromCodePoint(0x4e00 + c)).join('')
    /** A jar whose single sheet is big enough for cells to exist even past the bounds: only the bounds can refuse. */
    const wideJar = (chars: string[]) => {
      const jar = new LoadedClientJar({
        version: '0',
        assets: new Map([
          [FONT_PROVIDERS_PATH, encode({ providers: [ascii(chars)] })],
          [`${SHEETS}ascii.png`, pngHeader(512, 512)],
        ]),
      })
      jars.push(jar)
      return jar
    }
    expect(selectTitleFont(wideJar(Array.from({ length: 257 }, () => 'A')), PUBLIC).source).toBe('fallback')
    expect(selectTitleFont(wideJar([row(257)]), PUBLIC).source).toBe('fallback')
    expect(selectTitleFont(wideJar([row(256)]), PUBLIC).source).toBe('client')
    // 200 astral code points are 400 UTF-16 units: counted in code points, not units.
    expect(selectTitleFont(wideJar(['\u{1F600}'.repeat(200)]), PUBLIC).source).toBe('client')
  })

  it('falls back to the profile font when reading the jar throws', () => {
    const jar = jarOf()
    vi.spyOn(jar, 'bytes').mockImplementation(() => {
      throw new RangeError('boom')
    })
    expect(selectTitleFont(jar, PUBLIC).source).toBe('fallback')
    vi.restoreAllMocks()
  })
})

describe('layoutTitle: the same x for B, the bundled sheet and the TTF', () => {
  const fonts = (): Record<string, TitleFont> => ({
    client: selectTitleFont(jarOf(), PUBLIC),
    fallback: FALLBACK_TITLE_FONT,
    ttf: TTF_TITLE_FONT,
  })

  /** The compiled title the editor reads (`<shift>` tags) and the text the client received (spacing characters). */
  interface Golden {
    game?: { title?: string }
    payload?: { entry?: { title?: string } }
  }
  const titles = Object.values(import.meta.glob<Golden>('../fixtures/game/*.json', { eager: true, import: 'default' }))
    .flatMap((fixture) => [fixture.payload?.entry?.title, fixture.game?.title])
    .filter((title): title is string => typeof title === 'string' && title.length > 0)

  it('covers every title of fixtures/game, shifts included', () => {
    expect(titles.length).toBeGreaterThan(120)
    expect(titles.some((title) => title.includes('<shift:'))).toBe(true)
  })

  it('puts every letter of every fixture title at the same x whatever the source', () => {
    const { client, fallback, ttf } = fonts()
    for (const title of titles) {
      const expected = lefts(title, ttf)
      expect(lefts(title, client), title).toEqual(expected)
      expect(lefts(title, fallback), title).toEqual(expected)
      const advances = [client, fallback, ttf].map((font) => layoutTitle(title, registry, undefined, font).advance)
      expect(new Set(advances).size, title).toBe(1)
    }
  })

  it('does the same for accents, bold and gradients', () => {
    const { client, fallback, ttf } = fonts()
    const title = '<bold>Héro</bold> <gradient:#ff0000:#0000ff>Ténèbres à</gradient><shift:-9>Z'
    expect(lefts(title, client)).toEqual(lefts(title, ttf))
    expect(lefts(title, fallback)).toEqual(lefts(title, ttf))
  })
})

describe('layoutTitle: <shift> and advances', () => {
  it('moves the cursor by exactly N and takes each letter advance from VANILLA_ADVANCES', () => {
    const font = FALLBACK_TITLE_FONT
    const advance = (char: string) => VANILLA_ADVANCES[char.codePointAt(0) ?? 0]
    expect(lefts('Ai<shift:7>l<shift:-20>W', font)).toEqual([
      0,
      advance('A'),
      advance('A') + advance('i') + 7,
      advance('A') + advance('i') + 7 + advance('l') - 20,
    ])
    expect(layoutTitle('Ai<shift:7>l<shift:-20>W', registry, undefined, font).advance).toBe(
      advance('A') + advance('i') + 7 + advance('l') - 20 + advance('W'),
    )
  })

  it('adds one pixel per bold letter, as the client does', () => {
    expect(lefts('<bold>AA', FALLBACK_TITLE_FONT)).toEqual([0, 7])
  })

  it('draws a cell whose sheet is wider than its advance without moving the cursor', () => {
    // The bundled cell is 10 wide and "i" advances 2: ink never decides where the next letter goes.
    expect(lefts('ii', FALLBACK_TITLE_FONT)).toEqual([0, 2])
  })

  it('hangs a glyph from its ascent: the provider ascent decides the top, 7 being the baseline', () => {
    const font = selectTitleFont(jarOf(), PUBLIC)
    const topOf = (title: string, titleFont: TitleFont) => propsOf(layoutTitle(title, registry, undefined, titleFont).placed[0].node).style.top
    expect(topOf('A', font)).toBe(0) // ascent 7
    expect(topOf('é', font)).toBe(-3) // ascent 10
    expect(topOf('A', FALLBACK_TITLE_FONT)).toBe(-4) // bundled cell: baseline 11 rows down
  })

  it('draws a character no sheet has as the client does: a box, never text', () => {
    const { placed } = layoutTitle('\u{1F600}', registry, undefined, FALLBACK_TITLE_FONT)
    const html = renderToStaticMarkup(<>{placed[0].node}</>)
    expect(html).not.toContain('\u{1F600}')
    expect(html).not.toMatch(/font-family/i)
  })
})

describe('public profile: no system font, no FontFace', () => {
  const STYLED = '<bold><italic><underlined><strikethrough><gradient:#ff0000:#00ff00>Menu é</gradient></strikethrough></underlined></italic></bold><red>Rouge</red>'

  it.each([
    ['bundled sheet', () => FALLBACK_TITLE_FONT],
    ['client sheet', () => selectTitleFont(jarOf(), PUBLIC)],
  ])('paints a title from the %s without any font-family', (_name, font) => {
    const { placed } = layoutTitle(`${STYLED}\u{1F600}`, registry, undefined, font())
    const html = renderToStaticMarkup(<>{placed.map((p) => <Fragment key={p.key}>{p.node}</Fragment>)}</>)
    expect(html.length).toBeGreaterThan(0)
    expect(html).not.toMatch(/font-family/i)
  })

  it('the inherited TTF path does name its font (control: the check above can fail)', () => {
    const { placed } = layoutTitle('Menu', registry, undefined, TTF_TITLE_FONT)
    expect(renderToStaticMarkup(<>{placed.map((p) => <Fragment key={p.key}>{p.node}</Fragment>)}</>)).toMatch(/font-family/i)
  })

  it('the stylesheet declares no @font-face and names no TTF', () => {
    expect(styles).not.toMatch(/@font-face/)
    expect(styles).not.toMatch(/\.ttf/i)
  })

  describe('initMcFont', () => {
    const faces: string[] = []

    afterEach(() => {
      vi.unstubAllGlobals()
      faces.length = 0
    })

    /** A fresh copy of `mcfont` and `health` (the profile and the "already requested" flag are module state). */
    async function freshModules(profile: EditorProfile) {
      vi.resetModules()
      class FakeFontFace {
        constructor(family: string, source: string) {
          faces.push(`${family} ${source}`)
        }
        load() {
          return new Promise<never>(() => {}) // never settles: the test only counts constructions
        }
      }
      vi.stubGlobal('FontFace', FakeFontFace)
      vi.stubGlobal('document', { fonts: { add: () => {} }, createElement: () => ({ getContext: () => null }) })
      const health = await import('../net/health')
      health.setProfile(profile)
      return import('./mcfont')
    }

    it('registers no FontFace in the public profile', async () => {
      const { initMcFont } = await freshModules(PUBLIC)
      initMcFont()
      expect(faces).toEqual([])
    })

    it('still loads the TTF once in the inherited profile', async () => {
      const { initMcFont } = await freshModules(LEGACY_PROFILE)
      initMcFont()
      initMcFont()
      expect(faces).toEqual(['MinecraftPreview url(./fonts/Minecraft.ttf)'])
    })
  })
})
