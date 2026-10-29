import { VANILLA_ADVANCES } from './vanillaAdvances'

/**
 * Minecraft font metrics.
 *
 * The vanilla font renders at 8px line height. Advances come first from the table extracted from
 * the client ([VANILLA_ADVANCES]) — the same one the server lays text out with. A canvas measurement
 * of the bundled Minecraft.ttf only covers what the sheet does not declare: the TTF is an
 * approximation, and the hand-typed table it replaced gave `"`, `(`, `)`, `*` one pixel too many
 * (F3.3, 27/09) — every `<shift>` compiled after such a character was off by as much.
 */

const DEFAULT_ADVANCE = 6

let canvasCtx: CanvasRenderingContext2D | null = null
let fontReady = false

/** Starts loading the bundled Minecraft.ttf; measurements upgrade once ready. */
export function initMcFont(): void {
  if (typeof document === 'undefined') return
  const face = new FontFace('MinecraftPreview', 'url(./fonts/Minecraft.ttf)')
  face
    .load()
    .then((loaded) => {
      document.fonts.add(loaded)
      const canvas = document.createElement('canvas')
      canvasCtx = canvas.getContext('2d')
      if (canvasCtx) {
        canvasCtx.font = '8px MinecraftPreview'
        fontReady = true
      }
    })
    .catch(() => {
      // Fallback table is used; nothing to do.
    })
}

/** Advance width of a single character in GUI pixels. */
export function charAdvance(char: string): number {
  const extracted = VANILLA_ADVANCES[char.codePointAt(0) ?? -1]
  if (extracted !== undefined) return extracted
  if (fontReady && canvasCtx) {
    const measured = canvasCtx.measureText(char).width
    if (measured > 0) return Math.round(measured) + 1
  }
  return DEFAULT_ADVANCE
}

/** Advance width of a plain string (no format codes) in GUI pixels. */
export function textAdvance(text: string): number {
  let total = 0
  for (const char of text) total += charAdvance(char)
  return total
}

/** CSS font-family stack used to render preview text. */
export const MC_FONT_FAMILY = "'MinecraftPreview', 'Courier New', monospace"
