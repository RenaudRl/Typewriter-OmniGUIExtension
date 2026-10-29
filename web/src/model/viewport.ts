import type { GuiLayer } from './layers'

/**
 * Géométrie d'un viewport défilant, commune à l'aperçu du canevas et au compilateur : en jeu, le
 * serveur précuit une trame par position (`ViewportSpec.kt`) avec exactement ces règles.
 */

/** Pas d'une case de coffre, valeur d'un viewport qui n'a pas réglé le sien (`ViewportSpec.DEFAULT_STEP`). */
export const DEFAULT_VIEWPORT_STEP = 18

/** Bornes du serveur (`ViewportLimits.kt`) : un viewport qui les dépasse est écarté du pack. */
export const VIEWPORT_LIMITS = {
  maxSide: 256,
  maxContentSide: 4096,
  maxSourceSide: 1024,
  maxItems: 256,
  maxFrames: 128,
  maxPixels: 1 << 20,
} as const

export interface ViewportGeometry {
  contentWidth: number
  contentHeight: number
  stepX: number
  stepY: number
  columns: number
  rows: number
}

/** Positions sur un axe : 0, pas, 2 pas… et la dernière collée au bord du contenu. */
function positions(travel: number, step: number): number {
  return travel <= 0 ? 1 : Math.ceil(travel / step) + 1
}

/** Monde réglé (`scrollContentWidth/Height`), sinon jusqu'au bord de l'enfant le plus éloigné. */
export function viewportGeometry(layer: GuiLayer): ViewportGeometry {
  // Fenêtre arrondie comme au serveur (`width` est un Int) : sinon les positions comptées ici et là divergent.
  const width = Math.round(layer.width)
  const height = Math.round(layer.height)
  const contentWidth = Math.round(layer.scrollContentWidth ?? Math.max(width, ...layer.children.map((c) => c.x + c.width)))
  const contentHeight = Math.round(layer.scrollContentHeight ?? Math.max(height, ...layer.children.map((c) => c.y + c.height)))
  const stepX = Math.max(1, Math.round(layer.scrollStepX ?? DEFAULT_VIEWPORT_STEP))
  const stepY = Math.max(1, Math.round(layer.scrollStepY ?? DEFAULT_VIEWPORT_STEP))
  return {
    contentWidth,
    contentHeight,
    stepX,
    stepY,
    columns: positions(contentWidth - width, stepX),
    rows: positions(contentHeight - height, stepY),
  }
}

/** Décalage en pixels du contenu à la colonne / ligne [index], borné au bord comme en jeu. */
export function viewportOffset(index: number, step: number, content: number, window: number): number {
  return Math.max(0, Math.min(index * step, content - window))
}

/**
 * Texte connu seulement au rendu (balises, placeholders) : en jeu il est posé par-dessus la trame
 * (`ViewportOverlay.kt`) au lieu d'être cuit dedans comme un texte fixe.
 */
export function isDynamicViewportText(text: string): boolean {
  return /<[a-z_#!/]/i.test(text) || /%[^%\s]+%/.test(text)
}

/**
 * Vrai quand la boîte (coordonnées du contenu) tient entière dans la fenêtre au décalage `scroll` :
 * un titre ne découpe pas un texte, le jeu ne montre un texte dynamique qu'alors (`ViewportOverlay.fitsAt`).
 */
export function overlayFits(
  box: { x: number; y: number; width: number; height: number },
  scroll: { x: number; y: number },
  window: { width: number; height: number },
): boolean {
  const x = box.x - scroll.x
  const y = box.y - scroll.y
  return x >= 0 && y >= 0 && x + box.width <= window.width && y + box.height <= window.height
}

/** Nom du viewport dans les actions `gui:viewport <nom> <dx> <dy>` : `scrollId`, sinon l'identifiant du calque. */
export function viewportName(layer: GuiLayer): string {
  const raw = layer.scrollId?.trim() || layer.id
  return raw.replace(/[^A-Za-z0-9_.-]/g, '_').slice(0, 64) || 'viewport'
}
