/**
 * Generator of the OmniGUI fallback pixel font.
 *
 *   node tools/build-fallback-font.mts [--sample <planche.png>]
 *
 * Reads `src/fonts/fallback/glyphs.txt` (hand-drawn matrices) and writes, next to it,
 * `omnigui-fallback.png` (the 1-bit sheet) and `omnigui-fallback.json` (character -> cell table).
 * Deterministic: the same glyphs give the same bytes (stored deflate, no timestamp, sorted keys).
 * `--sample` also writes the human validation sheet, built from the real titles of the showcase.
 *
 * The logic is in `fallback-font-core.mts`, which the vitest suite loads.
 */
import { createHash } from 'node:crypto'
import { mkdirSync, readFileSync, writeFileSync } from 'node:fs'
import { dirname, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'
import { deflateSync } from 'node:zlib'
import { buildFallbackFont, encodeSample, extractGuiLineTexts, renderSample } from './fallback-font-core.mts'

const root = resolve(dirname(fileURLToPath(import.meta.url)), '..')
const fontDir = resolve(root, 'src/fonts/fallback')
const showcase = resolve(root, 'src/fixtures/vitrine/gui_vitrine_e0.json')
const sha256 = (bytes: Uint8Array | string): string => createHash('sha256').update(bytes).digest('hex')

const font = buildFallbackFont(readFileSync(resolve(fontDir, 'glyphs.txt'), 'utf8'))
writeFileSync(resolve(fontDir, 'omnigui-fallback.png'), font.png)
writeFileSync(resolve(fontDir, 'omnigui-fallback.json'), font.json)
console.log(`${Object.keys(font.table.glyphs).length} glyphs`)
console.log(`omnigui-fallback.png  ${font.png.length} bytes  sha256 ${sha256(font.png)}`)
console.log(`omnigui-fallback.json ${font.json.length} bytes  sha256 ${sha256(font.json)}`)

const sampleAt = process.argv.indexOf('--sample')
if (sampleAt >= 0) {
  const out = resolve(process.argv[sampleAt + 1] ?? '')
  const titles = extractGuiLineTexts(readFileSync(showcase, 'utf8'))
  mkdirSync(dirname(out), { recursive: true })
  // The sample is large and not committed: a real compressor is fine here.
  writeFileSync(out, encodeSample(renderSample(font, titles), (raw) => deflateSync(raw)))
  console.log(`sample sheet ${out} (${titles.length} titles)`)
}
