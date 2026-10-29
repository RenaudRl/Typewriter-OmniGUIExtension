import { z } from 'zod'
import { insetOf } from './ninePatch'

/**
 * Visual layer tree stored in the `_visual_layers` field of `open_gui` entries
 * (exposed as `layers` by EntryBridgeService). Mirrors the legacy editor's
 * GuiLayer model so existing menus render without migration.
 */

export const FlexPropsSchema = z.object({
  direction: z.enum(['row', 'column']).catch('row'),
  justify: z.enum(['start', 'center', 'end', 'space-between', 'space-evenly']).catch('start'),
  align: z.enum(['start', 'center', 'end', 'stretch']).catch('start'),
  wrap: z.enum(['nowrap', 'wrap']).catch('nowrap'),
  rowGap: z.number().catch(4),
  columnGap: z.number().catch(4),
  grow: z.number().catch(0),
  shrink: z.number().catch(1),
  basis: z.number().catch(-1),
})
export type FlexProps = z.infer<typeof FlexPropsSchema>

/**
 * Flexbox d'un conteneur sans réglage enregistré (fichier écrit à la main) : ce que le canevas
 * applique, donc ce que le jeu reproduit. Pas d'écart entre les cases, contrairement à un conteneur
 * neuf (`newLayer`), qui enregistre un écart de 4.
 */
export const UNSET_FLEX: FlexProps = {
  direction: 'row', justify: 'start', align: 'start', wrap: 'nowrap',
  rowGap: 0, columnGap: 0, grow: 0, shrink: 1, basis: -1,
}

export type LayerType = 'image' | 'text' | 'container' | 'viewport' | 'tilemap' | 'ninepatch'
export type NinePatchRepeat = 'stretch' | 'repeat' | 'round'

export interface NinePatchInsets {
  top: number
  right: number
  bottom: number
  left: number
}

export interface GuiLayer {
  id: string
  type: LayerType
  name: string
  visible: boolean
  locked: boolean
  x: number
  y: number
  width: number
  height: number
  src?: string
  unicode?: string
  text?: string
  color?: string
  /** Text layers: alphabet (font key, ex. `uicore:btc/d0`) of `<gui_line>` ; absent = the server's default. */
  textFont?: string
  alignment: 'left' | 'center' | 'right'
  criteriaKey?: string
  /**
   * Vue du menu (`MenuView.id`) dont ce calque racine fait le décor ; absent = décor commun à toutes
   * les vues. Un calque imbriqué suit la vue de sa racine. Donnée d'éditeur : le serveur lit
   * `_visual_layers` sans en tenir compte, seul le titre compilé de chaque vue part en jeu.
   */
  viewId?: string
  flexProps?: FlexProps
  children: GuiLayer[]
  lockToViewport: boolean
  opacity: number
  // Tilemap layers: a cols×rows matrix of asset ids (null = empty cell).
  tileCols?: number
  tileRows?: number
  tileSize?: number
  tiles?: (string | null)[]
  /** Nine-patch: fixed source margins, in source texture pixels. */
  ninePatchInsets?: NinePatchInsets
  /** How the four edge strips are fitted into the destination rectangle. */
  ninePatchEdgeMode?: NinePatchRepeat
  /** How the center cell is filled; none keeps it transparent. */
  ninePatchCenterMode?: NinePatchRepeat | 'none'
  ninePatchFill?: boolean
  /** Viewport : nom ciblé par `gui:viewport <nom> <dx> <dy>` ; absent = identifiant du calque. */
  scrollId?: string
  /** Viewport : pas de défilement en pixels, par axe ; absent = 18 (une case). */
  scrollStepX?: number
  scrollStepY?: number
  /** Viewport : taille du monde ; absente = jusqu'au bord de l'enfant le plus éloigné. */
  scrollContentWidth?: number
  scrollContentHeight?: number
}

// z.lazy for the recursive children field.
export const GuiLayerSchema: z.ZodType<GuiLayer, z.ZodTypeDef, unknown> = z.lazy(() =>
  z
    .object({
      id: z.string().catch(() => crypto.randomUUID()),
      type: z.enum(['image', 'text', 'container', 'viewport', 'tilemap', 'ninepatch']).catch('image'),
      name: z.string().catch('Layer'),
      visible: z.boolean().catch(true),
      locked: z.boolean().catch(false),
      x: z.number().catch(0),
      y: z.number().catch(0),
      width: z.number().catch(18),
      height: z.number().catch(18),
      src: z.string().optional(),
      unicode: z.string().optional(),
      text: z.string().optional(),
      color: z.string().optional(),
      textFont: z.string().optional(),
      alignment: z.enum(['left', 'center', 'right']).catch('left'),
      criteriaKey: z.string().optional(),
      viewId: z.string().optional().catch(undefined),
      flexProps: FlexPropsSchema.optional(),
      children: z.array(GuiLayerSchema).catch([]),
      lockToViewport: z.boolean().catch(false),
      opacity: z.number().catch(1),
      tileCols: z.number().optional(),
      tileRows: z.number().optional(),
      tileSize: z.number().optional(),
      tiles: z.array(z.string().nullable()).optional(),
      ninePatchInsets: z
        .object({
          top: z.number().catch(4),
          right: z.number().catch(4),
          bottom: z.number().catch(4),
          left: z.number().catch(4),
        })
        .optional(),
      ninePatchEdgeMode: z.enum(['stretch', 'repeat', 'round']).catch('stretch').optional(),
      ninePatchCenterMode: z.enum(['stretch', 'repeat', 'round', 'none']).catch('stretch').optional(),
      ninePatchFill: z.boolean().catch(true).optional(),
      scrollId: z.string().optional().catch(undefined),
      scrollStepX: z.number().optional().catch(undefined),
      scrollStepY: z.number().optional().catch(undefined),
      scrollContentWidth: z.number().optional().catch(undefined),
      scrollContentHeight: z.number().optional().catch(undefined),
    })
    .transform((raw) => raw as GuiLayer),
)

/** Factory helpers for the "add layer" toolbar. */
export function newLayer(type: LayerType, name: string, x: number, y: number): GuiLayer {
  const base: GuiLayer = {
    id: crypto.randomUUID(),
    type,
    name,
    visible: true,
    locked: false,
    x,
    y,
    width: 18,
    height: 18,
    alignment: 'left',
    children: [],
    lockToViewport: false,
    opacity: 1,
  }
  switch (type) {
    case 'text':
      // No colour: the text takes the server's configured default (`defaultTextColor`) until its author picks one.
      return { ...base, width: 60, height: 8, text: 'Texte' }
    case 'container':
      return {
        ...base,
        width: 72,
        height: 36,
        flexProps: { direction: 'row', justify: 'start', align: 'start', wrap: 'nowrap', rowGap: 4, columnGap: 4, grow: 0, shrink: 1, basis: -1 },
      }
    case 'viewport':
      return { ...base, width: 90, height: 54 }
    case 'tilemap': {
      const cols = 6
      const rows = 4
      const size = 18
      return {
        ...base,
        width: cols * size,
        height: rows * size,
        tileCols: cols,
        tileRows: rows,
        tileSize: size,
        tiles: Array<string | null>(cols * rows).fill(null),
      }
    }
    case 'ninepatch':
      return {
        ...base,
        name,
        width: 90,
        height: 54,
        ninePatchInsets: { top: 4, right: 4, bottom: 4, left: 4 },
        ninePatchEdgeMode: 'stretch',
        ninePatchCenterMode: 'stretch',
        ninePatchFill: true,
      }
    default:
      return base
  }
}

/**
 * Minimum legal destination size: fixed corners must remain fixed. Below it,
 * `NinePatchAssetGenerator` skips the layer and the ninepatch is missing in game. Insets are read
 * as the server reads them (`insetOf`): default 4, never negative.
 */
export function ninePatchMinimumSize(layer: Pick<GuiLayer, 'ninePatchInsets'>): { width: number; height: number } {
  const insets = layer.ninePatchInsets
  return {
    width: Math.max(1, insetOf(insets?.left) + insetOf(insets?.right)),
    height: Math.max(1, insetOf(insets?.top) + insetOf(insets?.bottom)),
  }
}

/**
 * Parses the raw `layers` array from the backend, dropping malformed entries.
 * Legacy ghost `slot` layers are skipped: real slots now live in the layoutPool
 * (unified model) and old entries are converted via the migration flow.
 */
export function parseLayers(raw: unknown[]): GuiLayer[] {
  const layers: GuiLayer[] = []
  for (const item of raw) {
    if (typeof item === 'object' && item !== null && (item as { type?: unknown }).type === 'slot') {
      continue
    }
    const parsed = GuiLayerSchema.safeParse(item)
    if (parsed.success) layers.push(parsed.data)
    else console.warn('[layers] Dropped malformed layer:', parsed.error.issues[0]?.message, item)
  }
  return layers
}
