import type { GuiLayer } from './layers'

/**
 * Deterministic identity shared with the standalone pack generator.
 * The generated bitmap is keyed by geometry as well as source so changing a
 * margin never reuses an old texture.
 */
export function ninePatchKey(layer: GuiLayer): string {
  const insets = layer.ninePatchInsets
  const value = [
    layer.src ?? layer.unicode ?? '',
    asKotlinInt(layer.width, 1),
    asKotlinInt(layer.height, 1),
    insetOf(insets?.top),
    insetOf(insets?.right),
    insetOf(insets?.bottom),
    insetOf(insets?.left),
    layer.ninePatchEdgeMode ?? 'stretch',
    layer.ninePatchCenterMode ?? 'stretch',
    layer.ninePatchFill === false ? '0' : '1',
  ].join('|')
  return fnv1a(value).toString(16).padStart(8, '0')
}

/**
 * A number as the server reads it (`JsonPrimitive.asInt`): truncated toward zero, [fallback] when
 * absent. The key must be computed from the SAME digits on both sides, or the font points at a
 * texture the server never generated (F2.6: a width of 12.5 gave "12.5" here and "12" there).
 */
function asKotlinInt(value: number | undefined, fallback: number): number {
  return value === undefined || !Number.isFinite(value) ? fallback : Math.trunc(value)
}

/** An inset as the server reads it: default 4, never negative (`Insets.from`). */
export function insetOf(value: number | undefined): number {
  return Math.max(0, asKotlinInt(value, 4))
}

export interface NinePatchTile {
  /** Position et taille de destination, relatives au coin haut gauche de la cellule centrale. */
  x: number
  y: number
  width: number
  height: number
}

/**
 * Tuiles de la cellule centrale, comme `NinePatchAssetGenerator.drawFit` les pose. `border-image` ne
 * sait pas dire « bords en `repeat`, centre en `stretch` », et son `repeat` CENTRE les tuiles quand le
 * générateur les range depuis le coin haut gauche. Une tuile montre toute la cellule centrale de la source.
 *
 * @param center `'none'` ou « Remplir le centre » décoché : aucune tuile, le centre reste creux.
 * @param source taille NATURELLE du PNG (le générateur lit les pixels, pas les métriques de police).
 */
export const MAX_CENTER_TILES = 4096

export function ninePatchCenterTiles(
  center: NonNullable<GuiLayer['ninePatchCenterMode']>,
  fill: boolean,
  source: { width: number; height: number },
  insets: GuiLayer['ninePatchInsets'],
  target: { width: number; height: number },
): NinePatchTile[] {
  const left = insetOf(insets?.left)
  const top = insetOf(insets?.top)
  const sourceWidth = source.width - left - insetOf(insets?.right)
  const sourceHeight = source.height - top - insetOf(insets?.bottom)
  const width = target.width - left - insetOf(insets?.right)
  const height = target.height - top - insetOf(insets?.bottom)
  if (!fill || center === 'none' || sourceWidth <= 0 || sourceHeight <= 0 || width <= 0 || height <= 0) return []

  // shortcut: au-delà de ce plafond, une div par tuile fige le glisser ; l'aperçu étire alors une tuile
  // unique. Passer à un rendu canvas si un vrai menu en a besoin.
  const count = center === 'repeat'
    ? Math.ceil(width / sourceWidth) * Math.ceil(height / sourceHeight)
    : center === 'round' ? Math.max(1, Math.round(width / sourceWidth)) * Math.max(1, Math.round(height / sourceHeight)) : 1
  if (count > MAX_CENTER_TILES) return [{ x: 0, y: 0, width, height }]

  if (center === 'repeat') {
    const tiles: NinePatchTile[] = []
    for (let y = 0; y < height; y += sourceHeight) {
      for (let x = 0; x < width; x += sourceWidth) tiles.push({ x, y, width: sourceWidth, height: sourceHeight })
    }
    return tiles
  }

  if (center === 'round') {
    const columns = Math.max(1, Math.round(width / sourceWidth))
    const rows = Math.max(1, Math.round(height / sourceHeight))
    const tiles: NinePatchTile[] = []
    for (let row = 0; row < rows; row++) {
      for (let column = 0; column < columns; column++) {
        const x = Math.round((column * width) / columns)
        const y = Math.round((row * height) / rows)
        tiles.push({
          x,
          y,
          width: Math.round(((column + 1) * width) / columns) - x,
          height: Math.round(((row + 1) * height) / rows) - y,
        })
      }
    }
    return tiles
  }

  return [{ x: 0, y: 0, width, height }]
}

/** Resource-pack path consumed by a bitmap font provider. */
export function ninePatchTextureFile(layer: GuiLayer): string {
  return `gui/ninepatch/${ninePatchKey(layer)}.png`
}

/** Supplementary private-use codepoint, outside the Magic Digit ranges. */
export function ninePatchCodepoint(layer: GuiLayer): number {
  return 0xf0000 + (fnv1a(`${ninePatchKey(layer)}|char`) % 0xfffe)
}

export function ninePatchChar(layer: GuiLayer): string {
  return String.fromCodePoint(ninePatchCodepoint(layer))
}

/** Aucun calque écarté : le comportement d'un menu dont le titre est celui des calques. */
export const NO_LAYER_IDS: ReadonlySet<string> = new Set()

/**
 * Avance, en jeu, du caractère de chaque ninepatch visible : largeur exacte + 1 px d'espacement.
 * L'aperçu du titre n'a pas le bitmap (généré par le serveur) ; il avance d'autant et laisse le
 * canevas peindre le calque, qui occupe la même place que le glyphe en jeu.
 *
 * @param silentIds calques qui ne sont pas de l'écran affiché (voir `layersForViewTitle`) : leur
 *        caractère n'est pas dans son titre, ils n'avancent rien.
 */
export function ninePatchAdvances(layers: GuiLayer[], silentIds: ReadonlySet<string> = NO_LAYER_IDS): Map<number, number> {
  const advances = new Map<number, number>()
  const walk = (list: GuiLayer[]) => {
    for (const layer of list) {
      if (!layer.visible || silentIds.has(layer.id)) continue
      if (layer.type === 'ninepatch') advances.set(ninePatchCodepoint(layer), layer.width + 1)
      walk(layer.children)
    }
  }
  walk(layers)
  return advances
}

/**
 * Bandes de titre (`Placed.band`) à peindre juste après chaque calque racine, dans l'ordre de l'arbre.
 * Le canevas peint les ninepatch par des calques CSS posés au-dessus du titre ; ce qui suit un
 * ninepatch dans l'arbre doit pourtant le recouvrir, comme en jeu. Le N-ième ninepatch visible
 * ouvre la bande N, comme le N-ième caractère de ninepatch du titre compilé. Les [silentIds] ne
 * comptent pas : ce sont les ninepatch d'un autre écran, absents du titre affiché.
 */
export function titleBandsAfterLayers(layers: GuiLayer[], silentIds: ReadonlySet<string> = NO_LAYER_IDS): number[][] {
  const countVisible = (layer: GuiLayer): number =>
    layer.visible && !silentIds.has(layer.id)
      ? (layer.type === 'ninepatch' ? 1 : 0) + layer.children.reduce((sum, child) => sum + countVisible(child), 0)
      : 0
  let band = 0
  return layers.map((layer) => {
    const count = countVisible(layer)
    const bands = Array.from({ length: count }, (_, index) => band + index + 1)
    band += count
    return bands
  })
}

export function ninePatchCharEscaped(layer: GuiLayer): string {
  return `\\u${ninePatchCodepoint(layer).toString(16).toUpperCase().padStart(5, '0')}`
}

export function fnv1a(value: string): number {
  let hash = 0x811c9dc5
  for (const byte of new TextEncoder().encode(value)) {
    hash ^= byte
    hash = Math.imul(hash, 0x01000193)
  }
  return hash >>> 0
}
