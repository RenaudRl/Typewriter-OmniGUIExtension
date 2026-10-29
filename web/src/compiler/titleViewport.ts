import type { AssetRegistry } from '../assets/assetRegistry'
import type { GuiLayer } from '../model/layers'
import { fnv1a, ninePatchKey } from '../model/ninePatch'
import { defaultTextColor, resolveTextColor } from '../model/textColor'
import { ui } from '../net/text'
import { VIEWPORT_LIMITS, isDynamicViewportText, overlayFits, viewportGeometry, viewportName, viewportOffset } from '../model/viewport'

/**
 * Compilation d'un calque viewport en spécification `_compiled_viewports` : le serveur en cuit une
 * planche de trames (`ViewportPack.kt`), et le titre n'en porte que la balise `<gui_viewport:KEY>`.
 * Mêmes refus que le serveur (`ViewportSpec.parse`) : un viewport refusé ici le serait là-bas.
 */

/** Une image du monde, en coordonnées du CONTENU du viewport. */
export interface CompiledViewportItem {
  asset?: string
  ninepatch?: string
  x: number
  y: number
  width: number
  height: number
}

/** Un texte du viewport, en coordonnées du CONTENU, écrit dans un alphabet (`ViewportText.kt`). */
export interface CompiledViewportText {
  text: string
  alphabet: string
  /** `#RRGGBB`. */
  color: string
  x: number
  y: number
  width: number
  height: number
  align: GuiLayer['alignment']
  /**
   * Texte cuit seulement : nombre d'images dessinées avant lui. Absent = au-dessus de toutes les
   * images (ce qui garde la clé d'un viewport dont les textes sont déjà au premier plan).
   */
  order?: number
}

export interface CompiledViewport {
  key: string
  name: string
  width: number
  height: number
  ascent: number
  stepX: number
  stepY: number
  contentWidth: number
  contentHeight: number
  items: CompiledViewportItem[]
  /** Textes fixes : le serveur les cuit dans les trames, ils défilent et se découpent comme une image. */
  texts?: CompiledViewportText[]
  /** Textes dynamiques (balises, placeholders) : posés par-dessus la trame, montrés quand ils tiennent entiers. */
  overlays?: CompiledViewportText[]
}

export interface ViewportCompile {
  viewport?: CompiledViewport
  /** Textes sans alphabet (ou viewport refusé) : hors planche, compilés à leur place comme un calque ordinaire. */
  texts: GuiLayer[]
  /** Calques texte écrits dans un alphabet par le viewport : largeur et alignement y agissent comme en `<gui_line>`. */
  lineLayerIds: string[]
  warnings: string[]
}

/** Longueur maximale d'un texte de viewport (`ViewportText.MAX_LENGTH`). */
const MAX_TEXT_LENGTH = 256

/**
 * Couleur `#RRGGBB` du texte, lue comme celle d'un texte hors viewport (noms MiniMessage, `#rgb`,
 * `#rrggbb`). Une écriture illisible retombe sur la couleur par défaut du serveur, et l'éditeur le dit.
 */
function textColor(color: string | undefined, fallback: string, onUnreadable: (color: string) => void): string {
  if (!color) return fallback
  const resolved = resolveTextColor(color)
  if (resolved) return resolved
  onUnreadable(color)
  return fallback
}

type Point = { x: number; y: number }

/**
 * @param origin position du viewport, sans défilement, en pixels de GUI.
 * @param rectOf même mesure pour un calque descendant (`compileTitle.resolvedRect`).
 */
export function compileViewport(
  layer: GuiLayer,
  origin: Point,
  baselineY: number,
  registry: AssetRegistry,
  rectOf: (layerId: string) => Point | null,
): ViewportCompile {
  const warnings: string[] = []
  const texts: GuiLayer[] = []
  const items: CompiledViewportItem[] = []
  const baked: CompiledViewportText[] = []
  const overlays: CompiledViewportText[] = []
  const bakedRank = new Map<CompiledViewportText, number>()
  const textLayers: GuiLayer[] = []
  const lineLayerIds: string[] = []
  const label = `Viewport "${layer.name}"`

  const visit = (list: GuiLayer[]) => {
    for (const child of list) {
      if (!child.visible) continue
      if (child.type === 'text') {
        const value = child.text ?? ''
        if (value.length === 0) continue
        textLayers.push(child)
        const alphabet = child.textFont || registry.textAlphabets?.[0]
        const pos = rectOf(child.id)
        if (!alphabet || !pos || value.length > MAX_TEXT_LENGTH) {
          warnings.push(
            ui(
              `${label} : le texte "${child.name}" ne défile pas en jeu — il reste à sa place, hors découpe${alphabet ? ` (plus de ${MAX_TEXT_LENGTH} caractères)` : ' (aucun alphabet de texte)'}.`,
              `${label}: the text "${child.name}" does not scroll in game — it stays in place, outside the clipping${alphabet ? ` (more than ${MAX_TEXT_LENGTH} characters)` : ' (no text alphabet)'}.`,
            ),
          )
          texts.push(child)
          continue
        }
        const color = textColor(child.color, defaultTextColor(registry), (raw) => {
          warnings.push(
            ui(
              `${label} : couleur « ${raw} » du texte "${child.name}" illisible (nom MiniMessage, #rgb ou #rrggbb) — couleur par défaut (${defaultTextColor(registry)}) en jeu.`,
              `${label}: color "${raw}" of the text "${child.name}" is unreadable (MiniMessage name, #rgb or #rrggbb) — default color (${defaultTextColor(registry)}) in game.`,
            ),
          )
        })
        const compiled: CompiledViewportText = {
          text: value,
          alphabet,
          color,
          x: Math.round(pos.x - origin.x),
          y: Math.round(pos.y - origin.y),
          width: Math.round(child.width),
          height: Math.round(child.height),
          align: child.alignment,
        }
        const dynamic = isDynamicViewportText(value)
        // Rang parmi les images : un texte cuit se dessine après les `order` premières images, comme dans
        // l'éditeur. Absent quand il est au-dessus de tout, pour que la clé d'un viewport existant ne change pas.
        if (!dynamic) bakedRank.set(compiled, items.length)
        ;(dynamic ? overlays : baked).push(compiled)
        lineLayerIds.push(child.id)
        continue
      }
      if (child.type === 'viewport') {
        warnings.push(
          ui(
            `${label} : viewport imbriqué "${child.name}" aplati dans le parent (il ne défile pas seul en jeu).`,
            `${label}: nested viewport "${child.name}" is flattened into its parent (it does not scroll on its own in game).`,
          ),
        )
      }
      const pos = rectOf(child.id)
      if (pos) items.push(...itemsOf(child, { x: pos.x - origin.x, y: pos.y - origin.y }, registry, warnings))
      visit(child.children)
    }
  }
  visit(layer.children)
  for (const text of baked) {
    const rank = bakedRank.get(text) ?? items.length
    if (rank < items.length) text.order = rank
  }

  const geometry = viewportGeometry(layer)
  const ascent = baselineY - origin.y
  const refusal = refusalOf(layer, geometry, ascent, items, baselineY, baked.length + overlays.length)
  // Refusé, le viewport n'a pas de trames : tous ses textes retombent au titre, à leur place.
  if (refusal) return { texts: textLayers, lineLayerIds: [], warnings: [...warnings, ui(`${label} : ${refusal} — absent en jeu.`, `${label}: ${refusal} — absent in game.`)] }

  const spec = {
    name: viewportName(layer),
    width: Math.round(layer.width),
    height: Math.round(layer.height),
    ascent,
    stepX: geometry.stepX,
    stepY: geometry.stepY,
    contentWidth: geometry.contentWidth,
    contentHeight: geometry.contentHeight,
    items,
    // Absents quand vides : la clé d'un viewport sans texte ne change pas.
    ...(baked.length > 0 ? { texts: baked } : {}),
    ...(overlays.length > 0 ? { overlays } : {}),
  }
  warnings.push(...overlayWarnings(label, spec, geometry, overlays, registry))
  return { viewport: { key: viewportKey(spec), ...spec }, texts, lineLayerIds, warnings }
}

/** Un texte dynamique ne se montre qu'entier dans la fenêtre, et sa ligne doit rester sous le maximum de son alphabet. */
function overlayWarnings(
  label: string,
  spec: Omit<CompiledViewport, 'key'>,
  geometry: ReturnType<typeof viewportGeometry>,
  overlays: readonly CompiledViewportText[],
  registry: AssetRegistry,
): string[] {
  const offsetsX = Array.from({ length: geometry.columns }, (_, i) => viewportOffset(i, spec.stepX, spec.contentWidth, spec.width))
  const offsetsY = Array.from({ length: geometry.rows }, (_, i) => viewportOffset(i, spec.stepY, spec.contentHeight, spec.height))
  return overlays.flatMap((text) => {
    const shown = offsetsY.flatMap((y) => offsetsX.filter((x) => overlayFits(text, { x, y }, spec)).map(() => y))
    if (shown.length === 0) {
      return [
        ui(
          `${label} : le texte dynamique « ${text.text} » a une boîte qui ne tient entière dans la fenêtre à aucune position — en jeu il n'est montré que si le texte résolu tient (le serveur mesure sa largeur), sans doute jamais ici.`,
          `${label}: the dynamic text "${text.text}" has a box that fits entirely in the window at no position — in game it is only shown if the resolved text fits (the server measures its width), probably never here.`,
        ),
      ]
    }
    const notes = [
      ui(
        `${label} : le texte dynamique « ${text.text} » (balises ou placeholders) s'affiche en jeu seulement quand il tient entier dans la fenêtre, d'après sa largeur une fois résolu.`,
        `${label}: the dynamic text "${text.text}" (tags or placeholders) is only shown in game when it fits entirely in the window, based on its width once resolved.`,
      ),
    ]
    const limit = registry.textAlphabetMaxAscent?.[text.alphabet]
    const highest = Math.max(...shown.map((offsetY) => spec.ascent - (text.y - offsetY)))
    if (limit !== undefined && highest > limit) {
      notes.push(
        ui(
          `${label} : le texte dynamique « ${text.text} » est trop haut pour l'alphabet « ${text.alphabet} » (ascent ${highest} > maximum ${limit}) — le serveur écarte la police, le texte reste sur la ligne du titre.`,
          `${label}: the dynamic text "${text.text}" is too tall for the "${text.alphabet}" alphabet (ascent ${highest} > maximum ${limit}) — the server drops the font, the text stays on the title line.`,
        ),
      )
    }
    return notes
  })
}

/** Clé de police et de fichiers : empreinte du contenu, nom compris. Deux viewports identiques la partagent. */
export function viewportKey(spec: Omit<CompiledViewport, 'key'>): string {
  return fnv1a(JSON.stringify(spec)).toString(16).padStart(8, '0')
}

function itemsOf(layer: GuiLayer, at: Point, registry: AssetRegistry, warnings: string[]): CompiledViewportItem[] {
  if (layer.type === 'image') {
    const assetId = layer.src ?? (layer.unicode ? registry.byUnicode.get(layer.unicode)?.id : undefined)
    const asset = assetId ? registry.byId.get(assetId) : undefined
    if (!assetId || !asset) {
      warnings.push(
        ui(`Layer "${layer.name}" : aucun asset — absent du viewport en jeu.`, `Layer "${layer.name}": no asset — absent from the viewport in game.`),
      )
      return []
    }
    return [{ asset: assetId, x: Math.round(at.x), y: Math.round(at.y), width: Math.round(asset.width ?? layer.width), height: Math.round(asset.height ?? layer.height) }]
  }
  if (layer.type === 'tilemap') {
    const size = layer.tileSize ?? 18
    const cols = layer.tileCols ?? 1
    const missing = (layer.tiles ?? []).filter((assetId) => assetId && !registry.byId.has(assetId)).length
    if (missing > 0) {
      warnings.push(
        ui(
          `Tilemap "${layer.name}" : ${missing} case(s) avec un asset introuvable — absentes du viewport en jeu.`,
          `Tilemap "${layer.name}": ${missing} cell(s) with a missing asset — absent from the viewport in game.`,
        ),
      )
    }
    return (layer.tiles ?? []).flatMap((assetId, index) =>
      assetId && registry.byId.has(assetId)
        ? [{ asset: assetId, x: Math.round(at.x + (index % cols) * size), y: Math.round(at.y + Math.floor(index / cols) * size), width: size, height: size }]
        : [])
  }
  if (layer.type === 'ninepatch') {
    return [{ ninepatch: ninePatchKey(layer), x: Math.round(at.x), y: Math.round(at.y), width: Math.round(layer.width), height: Math.round(layer.height) }]
  }
  return []
}

function refusalOf(
  layer: GuiLayer,
  geometry: ReturnType<typeof viewportGeometry>,
  ascent: number,
  items: readonly CompiledViewportItem[],
  baselineY: number,
  textCount: number,
): string | null {
  const limits = VIEWPORT_LIMITS
  // Mêmes entiers que le serveur : la fenêtre y est un Int, les trames et pixels se comptent dessus.
  const width = Math.round(layer.width)
  const height = Math.round(layer.height)
  const itemCount = items.length
  const oversized = items.find((item) => item.width > limits.maxSourceSide || item.height > limits.maxSourceSide)
  if (oversized) {
    return ui(
      `image ${oversized.asset ?? oversized.ninepatch} plus grande que ${limits.maxSourceSide} px`,
      `image ${oversized.asset ?? oversized.ninepatch} larger than ${limits.maxSourceSide} px`,
    )
  }
  // Le serveur refuse tout le viewport pour un seul élément hors du monde (ViewportSpec.item).
  const outside = items.find((item) => Math.abs(item.x) > limits.maxContentSide || Math.abs(item.y) > limits.maxContentSide)
  if (outside) {
    return ui(
      `image ${outside.asset ?? outside.ninepatch} en (${outside.x}, ${outside.y}), hors de ±${limits.maxContentSide} px du viewport`,
      `image ${outside.asset ?? outside.ninepatch} at (${outside.x}, ${outside.y}), outside ±${limits.maxContentSide} px of the viewport`,
    )
  }
  if (width < 1 || height < 1 || width > limits.maxSide || height > limits.maxSide) {
    return ui(
      `fenêtre ${width}×${height} hors de 1..${limits.maxSide} px (taille maximale d'un glyphe)`,
      `window ${width}×${height} outside 1..${limits.maxSide} px (maximum size of a glyph)`,
    )
  }
  if (ascent > height) {
    return ui(
      `trop haut (ascent ${ascent} > hauteur ${height}), le client refuserait la police ; descendre son bord bas à y = ${baselineY} au moins`,
      `too tall (ascent ${ascent} > height ${height}), the client would reject the font; lower its bottom edge to y = ${baselineY} at least`,
    )
  }
  if (geometry.contentWidth > limits.maxContentSide || geometry.contentHeight > limits.maxContentSide) {
    return ui(
      `monde ${geometry.contentWidth}×${geometry.contentHeight} au-delà de ${limits.maxContentSide} px`,
      `world ${geometry.contentWidth}×${geometry.contentHeight} beyond ${limits.maxContentSide} px`,
    )
  }
  if (geometry.contentWidth < width || geometry.contentHeight < height) {
    return ui(
      `monde ${geometry.contentWidth}×${geometry.contentHeight} plus petit que la fenêtre`,
      `world ${geometry.contentWidth}×${geometry.contentHeight} smaller than the window`,
    )
  }
  if (geometry.stepX > limits.maxSide || geometry.stepY > limits.maxSide) {
    return ui(`pas au-delà de ${limits.maxSide} px`, `step beyond ${limits.maxSide} px`)
  }
  if (itemCount > limits.maxItems) return ui(`${itemCount} images, maximum ${limits.maxItems}`, `${itemCount} images, maximum ${limits.maxItems}`)
  if (textCount > limits.maxItems) return ui(`${textCount} textes, maximum ${limits.maxItems}`, `${textCount} texts, maximum ${limits.maxItems}`)
  if (itemCount === 0 && textCount === 0) return ui('aucune image ni aucun texte à faire défiler', 'no image or text to scroll')
  const frames = geometry.columns * geometry.rows
  if (frames > limits.maxFrames) {
    return ui(
      `${frames} positions de défilement, maximum ${limits.maxFrames} — agrandir le pas ou réduire le monde`,
      `${frames} scroll positions, maximum ${limits.maxFrames} — increase the step or shrink the world`,
    )
  }
  if (frames * width * height > limits.maxPixels) {
    return ui(
      `${frames * width * height} pixels de trames, maximum ${limits.maxPixels} — agrandir le pas ou réduire la fenêtre`,
      `${frames * width * height} frame pixels, maximum ${limits.maxPixels} — increase the step or shrink the window`,
    )
  }
  return null
}
