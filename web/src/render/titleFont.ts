import { z } from 'zod'
import type { FontTable } from '../../tools/fallback-font-core.mts'
import type { LoadedClientJar } from '../clientjar/clientAssets'
import { FONT_PROVIDERS_PATH } from '../clientjar/extractWhitelisted'
import { readPngSize } from '../clientjar/pngHeader'
import fallbackTable from '../fonts/fallback/omnigui-fallback.json'
import fallbackSheetUrl from '../fonts/fallback/omnigui-fallback.png?inline'
import type { EditorProfile } from '../net/health'

/**
 * Where the glyphs of a menu title come from.
 *
 * Sources, in order of preference:
 *  1. the font sheets of the client jar the user imported (`client`), read through `font/include/default.json`;
 *  2. the sheet that ships with the editor (`fallback`), an original drawing;
 *  3. the bundled Minecraft.ttf (`ttf`), inherited BTC profile only — and it stays the source there until a
 *     jar is imported, so that profile renders as it always did.
 *
 * A sheet only decides what a glyph LOOKS like. Where it lands is never read from a sheet: the cursor
 * moves by `charAdvance` (`VANILLA_ADVANCES`), the same table the server lays titles out with.
 */

export type TitleFontSource = 'client' | 'fallback' | 'ttf'

/** One cell of a font sheet, with what it takes to put it on the page. */
export interface BitmapGlyph {
  readonly sheetUrl: string
  /** Size of the whole sheet in sheet pixels. */
  readonly sheetWidth: number
  readonly sheetHeight: number
  /** Top-left corner and size of the glyph's cell, in sheet pixels. */
  readonly x: number
  readonly y: number
  readonly cellWidth: number
  readonly cellHeight: number
  /** GUI pixels per sheet pixel (`height` of the provider over the cell height). */
  readonly scale: number
  /** GUI pixels between the top of the glyph and the baseline. */
  readonly ascent: number
}

export interface TitleFont {
  readonly source: TitleFontSource
  /** The glyph of a code point, or `undefined` when no sheet has it (always, for `ttf`). */
  glyph(codepoint: number): BitmapGlyph | undefined
}

const noGlyph = (): undefined => undefined

export const TTF_TITLE_FONT: TitleFont = { source: 'ttf', glyph: noGlyph }

// ─── The sheet that ships with the editor ───────────────────────────────

let fallbackGlyphs: ReadonlyMap<number, BitmapGlyph> | null = null

function fallbackCells(): ReadonlyMap<number, BitmapGlyph> {
  if (fallbackGlyphs) return fallbackGlyphs
  const table: FontTable = fallbackTable
  const cells = new Map<number, BitmapGlyph>()
  for (const [char, cell] of Object.entries(table.glyphs)) {
    cells.set(char.codePointAt(0) ?? 0, {
      sheetUrl: fallbackSheetUrl,
      sheetWidth: table.sheetWidth,
      sheetHeight: table.sheetHeight,
      x: cell.x,
      y: cell.y,
      cellWidth: table.cellWidth,
      cellHeight: table.cellHeight,
      scale: 1,
      ascent: table.ascent,
    })
  }
  fallbackGlyphs = cells
  return cells
}

export const FALLBACK_TITLE_FONT: TitleFont = { source: 'fallback', glyph: (codepoint) => fallbackCells().get(codepoint) }

// ─── The sheets of the imported client jar ──────────────────────────────

const ProvidersDocument = z.object({ providers: z.array(z.unknown()) })

const BitmapProvider = z.object({
  type: z.literal('bitmap'),
  file: z.string(),
  height: z.number().positive().default(8),
  ascent: z.number(),
  chars: z.array(z.string()),
})
type BitmapProvider = z.infer<typeof BitmapProvider>

/** `minecraft:font/ascii.png`, with or without the namespace: the only place a sheet is taken from. */
const SHEET_FILE = /^(?:minecraft:)?(font\/[a-z0-9_./-]+\.png)$/
const TEXTURES_ROOT = 'assets/minecraft/textures/'
/** A provider cannot name more cells than the code point space of a plane. */
const MAX_CELLS = 65_536
/** Rows of a provider and code points per row: a sheet is a grid of at most 256 x 256, checked BEFORE any row is spread. */
const MAX_ROWS = 256
const MAX_ROW_CODEPOINTS = 256

function addProvider(glyphs: Map<number, BitmapGlyph>, provider: BitmapProvider, jar: LoadedClientJar): void {
  const match = SHEET_FILE.exec(provider.file)
  if (!match || match[1].includes('..')) return
  const path = TEXTURES_ROOT + match[1]
  const bytes = jar.bytes(path)
  const sheetUrl = jar.imageUrl(path)
  if (!bytes || !sheetUrl) return

  let sheet: { width: number; height: number }
  try {
    sheet = readPngSize(bytes, path)
  } catch {
    return // a damaged sheet costs its own glyphs, not the whole title
  }

  // A code point is one or two UTF-16 units, so a row longer than twice the bound cannot be within it: no need to spread it.
  if (provider.chars.length > MAX_ROWS || provider.chars.some((row) => row.length > 2 * MAX_ROW_CODEPOINTS)) return
  const rows = provider.chars.map((row) => [...row])
  let columns = 0
  for (const row of rows) columns = Math.max(columns, row.length) // not Math.max(...rows): spread arguments are capped
  if (rows.length === 0 || columns === 0 || columns > MAX_ROW_CODEPOINTS || rows.length * columns > MAX_CELLS) return
  const cellWidth = Math.floor(sheet.width / columns)
  const cellHeight = Math.floor(sheet.height / rows.length)
  if (cellWidth < 1 || cellHeight < 1) return

  rows.forEach((row, rowIndex) => {
    row.forEach((char, columnIndex) => {
      const codepoint = char.codePointAt(0) ?? 0
      // NUL marks an empty cell; and the first provider that has a character keeps it, as in the client.
      if (codepoint === 0 || glyphs.has(codepoint)) return
      glyphs.set(codepoint, {
        sheetUrl,
        sheetWidth: sheet.width,
        sheetHeight: sheet.height,
        x: columnIndex * cellWidth,
        y: rowIndex * cellHeight,
        cellWidth,
        cellHeight,
        scale: provider.height / cellHeight,
        ascent: provider.ascent,
      })
    })
  })
}

function clientGlyphs(jar: LoadedClientJar): ReadonlyMap<number, BitmapGlyph> {
  const glyphs = new Map<number, BitmapGlyph>()
  const raw = jar.bytes(FONT_PROVIDERS_PATH)
  if (!raw) return glyphs

  let document: unknown
  try {
    document = JSON.parse(new TextDecoder().decode(raw))
  } catch {
    return glyphs
  }
  const parsed = ProvidersDocument.safeParse(document)
  if (!parsed.success) return glyphs

  for (const candidate of parsed.data.providers) {
    const provider = BitmapProvider.safeParse(candidate)
    if (provider.success) addProvider(glyphs, provider.data, jar)
  }
  return glyphs
}

const clientFonts = new WeakMap<LoadedClientJar, TitleFont | null>()

/** The font drawn from the jar's sheets, or `null` when the jar holds none (an old import, an unreadable `default.json`). */
function clientTitleFont(jar: LoadedClientJar): TitleFont | null {
  if (clientFonts.has(jar)) return clientFonts.get(jar) ?? null
  let glyphs: ReadonlyMap<number, BitmapGlyph>
  try {
    glyphs = clientGlyphs(jar)
  } catch {
    glyphs = new Map() // whatever a hostile default.json does, the title keeps a font: the jar just contributes none
  }
  // A character the jar's sheets lack is drawn from the bundled sheet rather than left blank.
  const font: TitleFont | null =
    glyphs.size === 0 ? null : { source: 'client', glyph: (codepoint) => glyphs.get(codepoint) ?? FALLBACK_TITLE_FONT.glyph(codepoint) }
  clientFonts.set(jar, font)
  return font
}

/** The font a title is drawn with, given the imported jar (if any) and the editor profile. */
export function selectTitleFont(jar: LoadedClientJar | null, profile: EditorProfile): TitleFont {
  const fromJar = jar ? clientTitleFont(jar) : null
  if (fromJar) return fromJar
  return profile.kind === 'legacy' ? TTF_TITLE_FONT : FALLBACK_TITLE_FONT
}
