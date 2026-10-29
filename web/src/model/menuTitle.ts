/**
 * Effective title of a menu — the string it will actually open with.
 *
 * Two spellings coexist: `open_gui` entries carry `title`, extension menus carry `inventoryTitle`.
 * Reading only `title` left the canvas of every extension menu without a title bar.
 *
 * The live compilation of the decorative layers owns the title as soon as the stored one was itself
 * produced by the compiler — `_compiled_font_providers` is that receipt, even when empty. Gating on
 * "the compilation produced something" instead left a menu whose last texture was deleted showing,
 * and saving, the glyphs of the textures that no longer exist.
 *
 * A hand-written title carries no receipt and is never overwritten, however many decorative layers
 * the menu happens to hold.
 */

import type { AscentProvider } from '../assets/assetRegistry'

export interface CompiledTitle {
  title: string
  titleEscaped: string
  elementCount: number
}

export interface EffectiveTitle {
  /** Real glyph characters — what the canvas renders and the server stores. */
  raw: string
  /** PUA characters escaped — what a human can read and paste. */
  display: string
  fromLayers: boolean
}

export function storedTitle(rawEntry: Record<string, unknown> | undefined): string {
  if (!rawEntry) return ''
  const candidates = [rawEntry.title, rawEntry.inventoryTitle]
  return candidates.find((value): value is string => typeof value === 'string' && value.length > 0) ?? ''
}

/**
 * True when the stored title was produced by the layer compiler and must follow it.
 *
 * The receipt is the array's *presence*, not its content: a title made of one text, or of glyphs left
 * at their own height, needs no font provider and is stamped `[]`. A hand-written title has no receipt.
 * When the layers disappear the compiler hands authority back by removing the receipt
 * (`compiledTitleOps`), so a title typed afterwards is not wiped by the now-empty compilation.
 */
export function titleOwnedByLayers(rawEntry: Record<string, unknown> | undefined): boolean {
  return Array.isArray(rawEntry?._compiled_font_providers)
}

/**
 * Glyphes que le compilateur a rangés dans les polices `gui:ascent_<n>` du titre enregistré : le
 * reçu `_compiled_font_providers`, réduit à ce que l'aperçu doit savoir (quel asset, quel caractère,
 * quelle hauteur). Une ligne mal formée est ignorée.
 */
export function storedAscentProviders(rawEntry: Record<string, unknown> | undefined): AscentProvider[] {
  const providers = rawEntry?._compiled_font_providers
  if (!Array.isArray(providers)) return []
  return providers.flatMap((provider): AscentProvider[] => {
    const { assetId, char, ascent } = (provider ?? {}) as Record<string, unknown>
    return typeof assetId === 'string' && typeof char === 'string' && typeof ascent === 'number'
      ? [{ assetId, char, ascent }]
      : []
  })
}

/** True when the compilation, empty or not, is the authority on the title. */
export function compilationOwnsTitle(
  rawEntry: Record<string, unknown> | undefined,
  compiled: CompiledTitle | null,
): boolean {
  if (!compiled) return false
  return compiled.elementCount > 0 || titleOwnedByLayers(rawEntry)
}

export function effectiveTitle(
  rawEntry: Record<string, unknown> | undefined,
  compiled: CompiledTitle | null,
): EffectiveTitle {
  if (compiled && compilationOwnsTitle(rawEntry, compiled)) {
    return { raw: compiled.title, display: compiled.titleEscaped, fromLayers: true }
  }
  const stored = storedTitle(rawEntry)
  return { raw: stored, display: stored, fromLayers: false }
}
