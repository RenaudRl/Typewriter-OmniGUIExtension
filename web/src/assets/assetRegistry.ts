import { z } from 'zod'
import type { GuiLayer } from '../model/layers'
import { ascentFont } from '../compiler/titleFonts'
import { getProfile } from '../net/health'
import { wsClient } from '../net/wsClient'

/**
 * Glyph/asset registry fed by the backend's `fetchGuiAssets` request.
 *
 * Assets are custom textures registered in the resource pack providers
 * (Standalone, CraftEngine, ItemsAdder, Nexo). Each is mapped to a unicode
 * character; menus reference them either by unicode char or asset id.
 */

export const AssetInfoSchema = z.object({
  id: z.string(),
  name: z.string(),
  path: z.string().catch(''),
  unicode: z.string().catch(''),
  previewUrl: z.string().catch(''),
  // Glyph metrics, merged from the font providers when available. Contrat du client Minecraft :
  // `width`/`height` = la case DESSINÉE ; `advance` = de combien le curseur avance (dernière colonne
  // opaque mise à l'échelle + 1 px d'espacement), indépendant de la taille dessinée.
  width: z.number().optional(),
  height: z.number().optional(),
  advance: z.number().optional(),
  ascent: z.number().optional(),
  // Police qui définit `unicode` ; absente = police du texte environnant.
  font: z.string().optional(),
})
export type AssetInfo = z.infer<typeof AssetInfoSchema>

export const AssetPayloadSchema = z.object({
  assets: z.array(AssetInfoSchema).catch([]),
  glyphWidths: z.record(z.string(), z.number()).catch({}),
  // Alphabets de texte trouvés dans le pack (`GuiConfigEntry.textAlphabets`), le premier par défaut.
  textAlphabets: z.array(z.string()).catch([]).optional(),
  // Par alphabet : plus grand ascent de `<gui_line>` que le serveur dérive sans écarter de bitmap (L-12).
  // Absent = limite inconnue, aucune garde (le serveur n'envoie pas encore ce champ).
  textAlphabetMaxAscent: z.record(z.string(), z.number()).catch({}).optional(),
  // Réglage serveur `gui_config.buttonText` : couleur d'un calque texte sans couleur. Absent = repli de l'éditeur.
  textStyle: z.object({ color: z.string() }).optional().catch(undefined),
})
export type AssetPayload = z.infer<typeof AssetPayloadSchema>

export interface AssetRegistry {
  /** All known assets. */
  assets: AssetInfo[]
  /** unicode char → asset (for glyph chars embedded in MiniMessage strings). */
  byUnicode: Map<string, AssetInfo>
  /** asset id → asset (for layers referencing `src`). */
  byId: Map<string, AssetInfo>
  /** codepoint → advance width in GUI pixels. */
  glyphWidths: Map<number, number>
  /** Alphabets des calques texte hors de la ligne du titre (`<gui_line>`) ; le premier par défaut. */
  textAlphabets?: string[]
  /** Alphabet → plus grand ascent de `<gui_line>` accepté par le serveur ; absent = non vérifié. */
  textAlphabetMaxAscent?: Record<string, number>
  /** Couleur des calques texte sans couleur propre, telle que le serveur la règle ; lire par `defaultTextColor`. */
  textStyle?: { color: string }
  /** (police `gui:ascent_<n>`, caractère) → id de l'asset que le titre compilé y a rangé ; voir [withAscentOrigins]. */
  ascentOrigins?: ReadonlyMap<string, string>
}

export interface AscentProvider {
  assetId: string
  char: string
  ascent: number
}

export const EMPTY_REGISTRY: AssetRegistry = {
  assets: [],
  byUnicode: new Map(),
  byId: new Map(),
  glyphWidths: new Map(),
}

/**
 * Providers emit `unicode` either as the actual character (adapters) or as a
 * literal escape sequence like "" (standalone provider). Normalize both
 * to the real character.
 */
function decodeUnicode(raw: string): string {
  const match = /^\\u([0-9A-Fa-f]{4,6})$/.exec(raw)
  if (match) {
    const codepoint = Number.parseInt(match[1], 16)
    if (Number.isFinite(codepoint)) return String.fromCodePoint(codepoint)
  }
  return raw
}

export function buildRegistry(payload: AssetPayload): AssetRegistry {
  const byUnicode = new Map<string, AssetInfo>()
  const byId = new Map<string, AssetInfo>()
  for (const asset of payload.assets) {
    const char = decodeUnicode(asset.unicode)
    if (char) byUnicode.set(char, asset)
    byId.set(asset.id, asset)
  }
  const glyphWidths = new Map<number, number>()
  for (const [codepoint, width] of Object.entries(payload.glyphWidths)) {
    const cp = Number.parseInt(codepoint, 10)
    if (Number.isFinite(cp)) glyphWidths.set(cp, width)
  }
  return {
    assets: payload.assets,
    byUnicode,
    byId,
    glyphWidths,
    textAlphabets: payload.textAlphabets ?? [],
    textAlphabetMaxAscent: payload.textAlphabetMaxAscent ?? {},
    textStyle: payload.textStyle,
  }
}

const DEFAULT_FONT = 'minecraft:default'

/**
 * Glyphe que le client dessine pour [char] écrit dans la police [font] (absente = police par
 * défaut), ou `undefined` s'il n'en connaît aucun.
 *
 * Un codepoint n'identifie un glyphe qu'AVEC sa police : `` est `skills:woodcutting` dans
 * `skills:skills` et un emoji dans `minecraft:default`. Prendre le glyphe sur le seul caractère
 * dessinait la bannière là où le joueur voit l'emoji (R4.9, 28/09). Deux cas gardent l'ancien
 * comportement : un asset sans police déclarée, et une police `gui:ascent_<n>`, qui recopie à une
 * autre hauteur le glyphe d'une autre police.
 */
export function glyphFor(registry: AssetRegistry, char: string, font: string | undefined): AssetInfo | undefined {
  const candidate = registry.byUnicode.get(char)
  if (!candidate) return undefined
  const effective = font ?? DEFAULT_FONT
  if (/^gui:ascent_/.test(effective)) {
    const origin = registry.ascentOrigins?.get(ascentOriginKey(effective, char))
    return (origin ? registry.byId.get(origin) : undefined) ?? candidate
  }
  if (!candidate.font || candidate.font === effective) return candidate
  return registry.assets.find((asset) => asset.font === effective && decodeUnicode(asset.unicode) === char)
}

/**
 * Le registre, enrichi de ce qu'un titre compilé a rangé dans ses polices `gui:ascent_<n>`.
 *
 * Deux assets de polices CraftEngine distinctes peuvent porter le même codepoint (`flags:flag1` et
 * `grades_v2:es/ascendant_bois` sont tous deux U+E031). Rangés à une hauteur, ils passent dans
 * `gui:ascent_<n>` sous ce même caractère : la police n'indique plus leur origine, seul le
 * compilateur la connaît (`FontProviderOverride.assetId`, recopié dans `_compiled_font_providers`).
 */
export function withAscentOrigins(registry: AssetRegistry, providers: readonly AscentProvider[]): AssetRegistry {
  if (providers.length === 0) return registry
  const ascentOrigins = new Map(registry.ascentOrigins)
  for (const { assetId, char, ascent } of providers) {
    ascentOrigins.set(ascentOriginKey(ascentFont(ascent), decodeUnicode(char)), assetId)
  }
  return { ...registry, ascentOrigins }
}

function ascentOriginKey(font: string, char: string): string {
  return `${font}|${char}`
}

export async function fetchAssetRegistry(): Promise<AssetRegistry> {
  const raw = await wsClient.request('fetchGuiAssets')
  return buildRegistry(AssetPayloadSchema.parse(raw))
}

/**
 * Builds an authenticated texture URL. The backend guards `/textures` and
 * `/assets` with the editor token, which <img> tags can only pass via query.
 * The token goes only to paths on the editor's own origin: an absolute (`http…`) or
 * protocol-relative (`//…`) URL, which may come from imported staging data, is left untouched.
 */
export function textureUrl(pathOrUrl: string): string {
  // A public host authenticates by cookie, which <img> sends by itself: its URLs never carry a token, and the
  // token of an earlier BTC session in localStorage is not even read.
  if (getProfile().kind !== 'legacy') return pathOrUrl
  const token = isEditorOriginPath(pathOrUrl) ? localStorage.getItem('gui-editor-token') : null
  if (!token) return pathOrUrl
  const sep = pathOrUrl.includes('?') ? '&' : '?'
  return `${pathOrUrl}${sep}token=${encodeURIComponent(token)}`
}

/**
 * Chemin relatif que le navigateur résout bien vers l'origine de l'éditeur. Un préfixe ne suffit
 * pas : le parseur d'URL lit `\` comme `/` et saute tabulations et retours, donc `/\evil.com/x`
 * part chez evil.com. On juge sur l'URL résolue.
 */
function isEditorOriginPath(path: string): boolean {
  if (!path.startsWith('/')) return false
  // Hors navigateur (tests), une origine fictive suffit : seul compte de rester dessus.
  const origin = globalThis.location?.origin ?? 'http://editor.invalid'
  try {
    return new URL(path, origin).origin === origin
  } catch {
    return false
  }
}

/** Resolves the preview URL for an asset, with auth token attached. */
export function assetPreviewUrl(asset: AssetInfo): string {
  // Ids carry ':' and '/', so they go in a query param — folding them into path
  // segments made every nested id 404 (and `replace` only swapped the first ':').
  const url = asset.previewUrl || `/textures?id=${encodeURIComponent(asset.id)}`
  return textureUrl(url)
}

/** Asset d'un calque image, qu'il le désigne par id ou par caractère unicode. */
export function imageAsset(layer: GuiLayer, registry: AssetRegistry): AssetInfo | undefined {
  const id = layer.src ?? (layer.unicode ? registry.byUnicode.get(layer.unicode)?.id : undefined)
  return id ? registry.byId.get(id) : undefined
}

/**
 * Resolves a layer `src` reference: either a known asset id, a custom asset
 * name (served from /assets/custom/), or a direct URL.
 */
export function resolveLayerSrc(src: string, registry: AssetRegistry): string {
  const asset = registry.byId.get(src)
  if (asset) return assetPreviewUrl(asset)
  if (src.startsWith('/') || src.startsWith('http')) return textureUrl(src)
  return textureUrl(`/assets/custom/${encodeURIComponent(src)}`)
}
