import { VANILLA_ADVANCES } from '../src/render/vanillaAdvances.ts'

/**
 * Pure core of the OmniGUI fallback pixel font generator (no Node import, so the vitest suite and the
 * `tsc` project of `src/` can both load it). The command line wrapper is `build-fallback-font.mts`.
 *
 * The font is an ORIGINAL drawing: a bitmap sheet built from the matrices of
 * `src/fonts/fallback/glyphs.txt`. It is not a TTF, and nothing was read from Minecraft.ttf, ascii.png
 * or any Mojang asset. The one vanilla datum it honours is [VANILLA_ADVANCES].
 *
 * Advance rule, checked for every glyph by [validateGlyph]:
 *  - `ink width + 1 == advance`, ink width being the index of the rightmost inked column + 1;
 *  - the SPACE is the single exception. It has no ink, so there is nothing for the +1 to apply to:
 *    its advance is `VANILLA_ADVANCES[32]` taken as is, and its matrix is empty;
 *  - a character the table does not list takes the advance of its base letter (NFD), or the entry of
 *    [EXTRA_ADVANCES], then obeys `ink width + 1` like the others.
 */

/** Rows above the baseline a glyph may use (capital 7 + gap + a 3-row ring on a capital). */
export const ASCENT = 11
/** Rows below the baseline a glyph may use (descenders, cedilla). */
export const DESCENT = 2
export const CELL_HEIGHT = ASCENT + DESCENT
/** Wider than the widest glyph (7), so two cells never touch. */
export const CELL_WIDTH = 10
export const COLUMNS = 16
export const SPACE = 0x20

/**
 * Advances the vanilla table does not list and a base letter cannot give: the rest are letters with no
 * NFD base, and the vanilla `i` (advance 2, ink 1) cannot carry an accent, so the stem-only dotless i
 * takes the width of its mark: 2 columns for grave/acute (advance 3), 3 for circumflex/diaeresis (4).
 */
export const EXTRA_ADVANCES: Readonly<Record<number, number>> = {
  0xa1: 2, // ¡ as !
  0xbf: 6, // ¿ as ?
  0xc6: 8, // Æ
  0xe6: 8, // æ
  0xd0: 7, // Ð
  0xf0: 6, // ð
  0xd8: 6, // Ø
  0xf8: 6, // ø
  0xde: 6, // Þ
  0xfe: 6, // þ
  0xdf: 6, // ß
  0xec: 3, // ì
  0xed: 3, // í
  0xee: 4, // î
  0xef: 4, // ï
}

export interface Glyph {
  readonly cp: number
  /** Matrix rows, top to bottom, all of the same width. Empty for the space. */
  readonly rows: readonly string[]
  /** Number of rows above the baseline. */
  readonly above: number
  readonly width: number
}

const hex = (cp: number): string => cp.toString(16).toUpperCase().padStart(4, '0')

/** Advance the font must give to a code point (see the rule in the file header). */
export function expectedAdvance(cp: number): number {
  const direct = VANILLA_ADVANCES[cp] ?? EXTRA_ADVANCES[cp]
  if (direct !== undefined) return direct
  const base = String.fromCodePoint(cp).normalize('NFD').codePointAt(0) ?? cp
  const viaBase = base === cp ? undefined : VANILLA_ADVANCES[base]
  if (viaBase === undefined) throw new Error(`no advance rule for U+${hex(cp)}`)
  return viaBase
}

const HEADER = /^U\+([0-9A-Fa-f]{4,6})\s*(?:\/\/.*)?$/

/** Parses `glyphs.txt`. Throws with the line number on anything malformed. */
export function parseGlyphs(text: string): Glyph[] {
  const glyphs = new Map<number, Glyph>()
  let cp = -1
  let rows: string[] = []
  let baseline = -1

  const flush = (): void => {
    if (cp < 0) return
    if (glyphs.has(cp)) throw new Error(`duplicate glyph U+${hex(cp)}`)
    const width = rows.length === 0 ? 0 : rows[0].length
    const above = baseline < 0 ? rows.length : baseline
    glyphs.set(cp, { cp, rows, above, width })
    cp = -1
    rows = []
    baseline = -1
  }

  text.split(/\r?\n/).forEach((raw, index) => {
    const line = raw.trimEnd()
    const where = `glyphs.txt:${index + 1}`
    if (line === '') return flush()
    if (line.startsWith('//')) return
    const header = HEADER.exec(line)
    if (header) {
      flush()
      cp = parseInt(header[1], 16)
      return
    }
    if (cp < 0) throw new Error(`${where}: row outside a glyph: ${line}`)
    if (line === '--') {
      if (baseline >= 0) throw new Error(`${where}: second baseline marker`)
      baseline = rows.length
      return
    }
    if (!/^[#.]+$/.test(line)) throw new Error(`${where}: unexpected line: ${line}`)
    rows.push(line)
  })
  flush()
  return [...glyphs.values()].sort((a, b) => a.cp - b.cp)
}

/** Throws unless the glyph respects the metrics and the advance rule. Returns its advance. */
export function validateGlyph(glyph: Glyph): number {
  const name = `U+${hex(glyph.cp)}`
  const advance = expectedAdvance(glyph.cp)
  if (glyph.rows.some((row) => row.length !== glyph.width)) {
    throw new Error(`${name}: rows of different widths`)
  }
  if (glyph.above > ASCENT) throw new Error(`${name}: ${glyph.above} rows above the baseline, max ${ASCENT}`)
  if (glyph.rows.length - glyph.above > DESCENT) {
    throw new Error(`${name}: ${glyph.rows.length - glyph.above} rows below the baseline, max ${DESCENT}`)
  }
  if (glyph.width > CELL_WIDTH) throw new Error(`${name}: wider than a cell`)
  if (glyph.cp === SPACE) {
    if (glyph.rows.length > 0) throw new Error('the space must have no ink')
    return advance
  }
  if (glyph.width === 0) throw new Error(`${name}: empty matrix`)
  if (!glyph.rows.some((row) => row.endsWith('#'))) {
    throw new Error(`${name}: rightmost column is blank, the matrix is wider than its ink`)
  }
  if (glyph.width + 1 !== advance) {
    throw new Error(`${name}: ink width ${glyph.width} + 1 != advance ${advance}`)
  }
  return advance
}

export interface GlyphCell {
  readonly x: number
  readonly y: number
  readonly w: number
  readonly advance: number
}

export interface FontTable {
  readonly cellWidth: number
  readonly cellHeight: number
  readonly ascent: number
  readonly descent: number
  readonly sheetWidth: number
  readonly sheetHeight: number
  readonly glyphs: Readonly<Record<string, GlyphCell>>
}

export interface BuiltFont {
  readonly table: FontTable
  /** One byte per sheet pixel, 1 = ink. */
  readonly mask: Uint8Array
  readonly png: Uint8Array
  /** Text of `omnigui-fallback.json`. */
  readonly json: string
}

/** Lays the glyphs out on a grid of cells and encodes the sheet (1-bit PNG) and the table. */
export function buildFallbackFont(glyphsText: string): BuiltFont {
  const glyphs = parseGlyphs(glyphsText)
  const sheetWidth = COLUMNS * CELL_WIDTH
  const sheetHeight = Math.ceil(glyphs.length / COLUMNS) * CELL_HEIGHT
  const mask = new Uint8Array(sheetWidth * sheetHeight)
  const cells: Record<string, GlyphCell> = {}

  glyphs.forEach((glyph, index) => {
    const advance = validateGlyph(glyph)
    const x0 = (index % COLUMNS) * CELL_WIDTH
    const y0 = Math.floor(index / COLUMNS) * CELL_HEIGHT
    glyph.rows.forEach((row, r) => {
      const y = y0 + ASCENT - glyph.above + r
      for (let c = 0; c < row.length; c++) if (row[c] === '#') mask[y * sheetWidth + x0 + c] = 1
    })
    cells[String.fromCodePoint(glyph.cp)] = { x: x0, y: y0, w: glyph.width, advance }
  })

  const table: FontTable = {
    cellWidth: CELL_WIDTH,
    cellHeight: CELL_HEIGHT,
    ascent: ASCENT,
    descent: DESCENT,
    sheetWidth,
    sheetHeight,
    glyphs: cells,
  }
  const png = encodePng({
    width: sheetWidth,
    height: sheetHeight,
    bitDepth: 1,
    colorType: 3,
    data: packBits(mask, sheetWidth, sheetHeight),
    palette: [255, 255, 255, 255, 255, 255],
    transparency: [0, 255],
  })
  return { table, mask, png, json: `${JSON.stringify(table, null, 2)}\n` }
}

// ---------------------------------------------------------------------------------------------
// PNG encoding. Stored (uncompressed) deflate blocks by default: byte-identical on every Node
// version, which is what the sha256 determinism check needs.
// ---------------------------------------------------------------------------------------------

export interface PngInput {
  readonly width: number
  readonly height: number
  readonly bitDepth: 1 | 8
  /** 3 = indexed, 6 = RGBA. */
  readonly colorType: 3 | 6
  /** Scanlines WITHOUT the filter byte. */
  readonly data: Uint8Array
  readonly palette?: readonly number[]
  readonly transparency?: readonly number[]
}

const CRC_TABLE = (() => {
  const table = new Uint32Array(256)
  for (let n = 0; n < 256; n++) {
    let c = n
    for (let k = 0; k < 8; k++) c = c & 1 ? 0xedb88320 ^ (c >>> 1) : c >>> 1
    table[n] = c >>> 0
  }
  return table
})()

function crc32(bytes: Uint8Array): number {
  let c = 0xffffffff
  for (const b of bytes) c = CRC_TABLE[(c ^ b) & 0xff] ^ (c >>> 8)
  return (c ^ 0xffffffff) >>> 0
}

function adler32(bytes: Uint8Array): number {
  let a = 1
  let b = 0
  for (const byte of bytes) {
    a = (a + byte) % 65521
    b = (b + a) % 65521
  }
  return ((b << 16) | a) >>> 0
}

const be32 = (n: number): number[] => [(n >>> 24) & 0xff, (n >>> 16) & 0xff, (n >>> 8) & 0xff, n & 0xff]

/** zlib stream made of stored blocks only. */
export function storedDeflate(raw: Uint8Array): Uint8Array {
  const MAX_BLOCK = 0xffff
  const blocks = Math.max(1, Math.ceil(raw.length / MAX_BLOCK))
  const out = new Uint8Array(2 + raw.length + blocks * 5 + 4)
  let p = 0
  out[p++] = 0x78
  out[p++] = 0x01
  for (let i = 0; i < blocks; i++) {
    const chunk = raw.subarray(i * MAX_BLOCK, (i + 1) * MAX_BLOCK)
    const len = chunk.length
    out[p++] = i === blocks - 1 ? 1 : 0
    out[p++] = len & 0xff
    out[p++] = len >>> 8
    out[p++] = ~len & 0xff
    out[p++] = (~len >>> 8) & 0xff
    out.set(chunk, p)
    p += len
  }
  out.set(be32(adler32(raw)), p)
  return out
}

function chunk(type: string, body: Uint8Array): Uint8Array {
  const name = Uint8Array.from(type, (ch) => ch.charCodeAt(0))
  const typed = new Uint8Array(4 + body.length)
  typed.set(name)
  typed.set(body, 4)
  const out = new Uint8Array(12 + body.length)
  out.set(be32(body.length))
  out.set(typed, 4)
  out.set(be32(crc32(typed)), 8 + body.length)
  return out
}

/** `deflate` may be swapped for a real compressor by the CLI (the sample sheet is large). */
export function encodePng(input: PngInput, deflate: (raw: Uint8Array) => Uint8Array = storedDeflate): Uint8Array {
  const channels = input.colorType === 6 ? 4 : 1
  const rowBytes = Math.ceil((input.width * channels * input.bitDepth) / 8)
  if (input.data.length !== rowBytes * input.height) throw new Error('PNG data length does not match the size')
  const raw = new Uint8Array((rowBytes + 1) * input.height)
  for (let y = 0; y < input.height; y++) {
    raw.set(input.data.subarray(y * rowBytes, (y + 1) * rowBytes), y * (rowBytes + 1) + 1)
  }
  const header = new Uint8Array([...be32(input.width), ...be32(input.height), input.bitDepth, input.colorType, 0, 0, 0])
  const parts: Uint8Array[] = [
    Uint8Array.of(0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a),
    chunk('IHDR', header),
  ]
  if (input.palette) parts.push(chunk('PLTE', Uint8Array.from(input.palette)))
  if (input.transparency) parts.push(chunk('tRNS', Uint8Array.from(input.transparency)))
  parts.push(chunk('IDAT', deflate(raw)), chunk('IEND', new Uint8Array(0)))
  const out = new Uint8Array(parts.reduce((n, part) => n + part.length, 0))
  let p = 0
  for (const part of parts) {
    out.set(part, p)
    p += part.length
  }
  return out
}

function packBits(mask: Uint8Array, width: number, height: number): Uint8Array {
  const rowBytes = Math.ceil(width / 8)
  const out = new Uint8Array(rowBytes * height)
  for (let y = 0; y < height; y++) {
    for (let x = 0; x < width; x++) {
      if (mask[y * width + x]) out[y * rowBytes + (x >> 3)] |= 0x80 >> (x & 7)
    }
  }
  return out
}

export async function sha256Hex(bytes: Uint8Array | string): Promise<string> {
  const data = typeof bytes === 'string' ? new TextEncoder().encode(bytes) : bytes
  const digest = await globalThis.crypto.subtle.digest('SHA-256', data as BufferSource)
  return [...new Uint8Array(digest)].map((b) => b.toString(16).padStart(2, '0')).join('')
}

// ---------------------------------------------------------------------------------------------
// Sample sheet ("planche") for the human validation of the drawing.
// ---------------------------------------------------------------------------------------------

export interface Canvas {
  readonly width: number
  readonly height: number
  /** RGBA, 4 bytes per pixel. */
  readonly rgba: Uint8Array
}

export type Rgb = readonly [number, number, number]

const SHIFT_TAG = /<shift:(-?\d+)>/g

/** Splits a title into glyph runs and `<shift:N>` offsets, as the title compiler does. */
function tokens(text: string): ({ shift: number } | { run: string })[] {
  const out: ({ shift: number } | { run: string })[] = []
  let last = 0
  for (const m of text.matchAll(SHIFT_TAG)) {
    const at = m.index ?? 0
    if (at > last) out.push({ run: text.slice(last, at) })
    out.push({ shift: Number(m[1]) })
    last = at + m[0].length
  }
  if (last < text.length) out.push({ run: text.slice(last) })
  return out
}

function cellOf(table: FontTable, ch: string): GlyphCell {
  const cell = table.glyphs[ch]
  if (!cell) throw new Error(`no glyph for ${JSON.stringify(ch)} (U+${hex(ch.codePointAt(0) ?? 0)})`)
  return cell
}

/** Width of a title in GUI pixels, `<shift:N>` included. */
export function textAdvance(table: FontTable, text: string): number {
  let total = 0
  for (const token of tokens(text)) {
    if ('shift' in token) total += token.shift
    else for (const ch of token.run) total += cellOf(table, ch).advance
  }
  return total
}

export function newCanvas(width: number, height: number, bg: Rgb): Canvas {
  const rgba = new Uint8Array(width * height * 4)
  for (let i = 0; i < width * height; i++) rgba.set([bg[0], bg[1], bg[2], 255], i * 4)
  return { width, height, rgba }
}

/** Draws a title with its top-left cell corner at (x, y); returns the cursor after the last glyph. */
export function drawText(font: BuiltFont, canvas: Canvas, x: number, y: number, text: string, color: Rgb): number {
  const { table, mask } = font
  let cursor = x
  for (const token of tokens(text)) {
    if ('shift' in token) {
      cursor += token.shift
      continue
    }
    for (const ch of token.run) {
      const cell = cellOf(table, ch)
      for (let gy = 0; gy < table.cellHeight; gy++) {
        for (let gx = 0; gx < cell.w; gx++) {
          if (!mask[(cell.y + gy) * table.sheetWidth + cell.x + gx]) continue
          const px = cursor + gx
          const py = y + gy
          if (px < 0 || py < 0 || px >= canvas.width || py >= canvas.height) continue
          canvas.rgba.set([color[0], color[1], color[2], 255], (py * canvas.width + px) * 4)
        }
      }
      cursor += cell.advance
    }
  }
  return cursor
}

/** Nearest-neighbour enlargement. */
export function scaleUp(canvas: Canvas, k: number): Canvas {
  const out = newCanvas(canvas.width * k, canvas.height * k, [0, 0, 0])
  for (let y = 0; y < out.height; y++) {
    for (let x = 0; x < out.width; x++) {
      const src = ((Math.floor(y / k) * canvas.width) + Math.floor(x / k)) * 4
      out.rgba.set(canvas.rgba.subarray(src, src + 4), (y * out.width + x) * 4)
    }
  }
  return out
}

const BG: Rgb = [0x26, 0x2b, 0x33]
const WHITE: Rgb = [0xff, 0xff, 0xff]
const GOLD: Rgb = [0xff, 0xd5, 0x4a]
const DIM: Rgb = [0x8a, 0x93, 0xa0]
const SAMPLE_WIDTH = 340
const SAMPLE_MARGIN = 4
const LABEL_COLUMN = 96
const LINE_PITCH = 15
const SAMPLE_SCALE = 4
/** Extra pixel inserted after each space in the "with shift" variant. */
const SAMPLE_SPACE_SHIFT = 3
const CHARSET_PITCH = 12

/** The glyphs of the finishing pass, followed by the plain letters they must be told apart from. */
const CONTROL_LINE = [...'ßðjæìíîïÃÑÕÅiBodgy'].join('<shift:3>')
const CONTROL_SCALE = 8

const PANGRAMS = [
  'Portez ce vieux whisky au juge blond qui fume.',
  "Où ça? Là-bas, très près de l'église. Noël, Pâques, Été, île.",
  '12 + 34 = 46 (100 %) [a] {b} <c> @ # $ & * / \\ | ~ ^ _ ` " \' , ; : ! ?',
  'À Â Ä É È Ê Ë Î Ï Ô Ö Ù Û Ü Ç Ñ Å Ã Õ Ý Æ Ø Þ Ð ß',
  'à â ä é è ê ë î ï ô ö ù û ü ç ñ å ã õ ý ÿ æ ø þ ð',
  CONTROL_LINE,
]

/**
 * The sample sheet: every title of the showcase three times (plain, with a `<shift>` after each
 * space, and with a `<shift>` back to the start overdrawn 1 px to the right), then the full charset
 * and accented lines. Enlarged 4x.
 */
export function renderSample(font: BuiltFont, titles: readonly string[]): Canvas {
  // Object.keys lists the digit keys first; the dump follows the code points.
  const glyphChars = Object.keys(font.table.glyphs)
    .filter((ch) => ch !== ' ')
    .sort((a, b) => (a.codePointAt(0) ?? 0) - (b.codePointAt(0) ?? 0))
  const charsetRows = Math.ceil(glyphChars.length / COLUMNS)
  const lines = 2 + titles.length * 3 + titles.length + 2 + charsetRows + 1 + PANGRAMS.length
  const canvas = newCanvas(SAMPLE_WIDTH, SAMPLE_MARGIN * 2 + lines * LINE_PITCH, BG)
  let y = SAMPLE_MARGIN
  const label = (text: string): void => {
    drawText(font, canvas, SAMPLE_MARGIN, y, text, DIM)
  }

  label('OmniGUI fallback font - sample sheet')
  y += LINE_PITCH * 2
  for (const title of titles) {
    label(`title: ${title}`)
    y += LINE_PITCH
    label('plain')
    drawText(font, canvas, LABEL_COLUMN, y, title, WHITE)
    y += LINE_PITCH
    label(`+${SAMPLE_SPACE_SHIFT} per space`)
    drawText(font, canvas, LABEL_COLUMN, y, title.replaceAll(' ', ` <shift:${SAMPLE_SPACE_SHIFT}>`), WHITE)
    y += LINE_PITCH
    label('back, +1 px')
    const width = textAdvance(font.table, title)
    drawText(font, canvas, LABEL_COLUMN, y, `${title}<shift:${-width}>`, WHITE)
    drawText(font, canvas, LABEL_COLUMN + 1, y, title, GOLD)
    y += LINE_PITCH
  }
  y += LINE_PITCH
  label('charset')
  y += LINE_PITCH
  glyphChars.forEach((ch, i) => {
    const col = i % COLUMNS
    const row = Math.floor(i / COLUMNS)
    drawText(font, canvas, SAMPLE_MARGIN + col * CHARSET_PITCH, y + row * LINE_PITCH, ch, WHITE)
  })
  y += (charsetRows + 1) * LINE_PITCH
  for (const line of PANGRAMS) {
    drawText(font, canvas, SAMPLE_MARGIN, y, line, WHITE)
    y += LINE_PITCH
  }
  const main = scaleUp(canvas, SAMPLE_SCALE)

  // Enlarged control line, same pixel width as the sheet, appended at the bottom.
  const control = newCanvas(SAMPLE_WIDTH / 2, CELL_HEIGHT + SAMPLE_MARGIN * 2, BG)
  drawText(font, control, SAMPLE_MARGIN, SAMPLE_MARGIN, CONTROL_LINE, WHITE)
  const big = scaleUp(control, CONTROL_SCALE)
  const rgba = new Uint8Array(main.rgba.length + big.rgba.length)
  rgba.set(main.rgba)
  rgba.set(big.rgba, main.rgba.length)
  return { width: main.width, height: main.height + big.height, rgba }
}

export function encodeSample(canvas: Canvas, deflate?: (raw: Uint8Array) => Uint8Array): Uint8Array {
  return encodePng({ width: canvas.width, height: canvas.height, bitDepth: 8, colorType: 6, data: canvas.rgba }, deflate)
}

const GUI_LINE_TEXT = /<gui_line:[^>]*>(?:<color:#[0-9A-Fa-f]+>)?([^<]*)/g

/** Distinct visible texts of the `<gui_line>` of a compiled title, in order of appearance. */
export function extractGuiLineTexts(raw: string): string[] {
  return [...new Set([...raw.matchAll(GUI_LINE_TEXT)].map((m) => m[1]))]
}
