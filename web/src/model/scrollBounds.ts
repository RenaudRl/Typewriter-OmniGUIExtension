/**
 * Jusqu'où un layout défilant se laisse décaler, et de combien un cran le décale.
 *
 * Miroir de trois décisions du moteur que l'aperçu ignorait :
 * `Viewport.shifted` (`MenuSessionService`) borne le décalage à la surface virtuelle **moins la
 * fenêtre**, et multiplie le delta par la fenêtre en mode page ; `LayoutParser` arrondit la largeur
 * virtuelle d'une bande d'onglets partagée au multiple de huit supérieur ;
 * `MenuLayoutTree.initializeStates` donne à chaque défilement la fenêtre du **cadre** qui le porte,
 * pas celle du menu.
 *
 * Sans borne haute, l'aperçu fait défiler indéfiniment une grille que le jeu tient en butée.
 */

import { ui } from '../net/text'
import { expandItemPositions, type PoolElement } from './pool'
import { resolveViewFrameLayout, VIEW_FRAME_PLACEHOLDER, type MenuView } from './menuViews'

/** Fenêtre visible d'un layout défilant, en cases. */
export interface ScrollViewport {
  width: number
  height: number
}

/** Le déplacement demandé par un cran de défilement, tel que la commande l'exprime. */
export interface ScrollStep {
  dx: number
  dy: number
  /** Vrai pour `gui:scrollpage` : le delta compte des fenêtres et non des cases. */
  byPage: boolean
}

/**
 * Surface virtuelle d'un layout défilant, en cases.
 *
 * `null` sur un axe signifie que la surface n'est pas calculable depuis les seules données — un
 * contenu dont la hauteur dépend du joueur, par exemple. Borner au jugé y masquerait du contenu que
 * le jeu affiche : l'axe reste alors libre, comme avant ce miroir.
 */
export interface ScrollExtent {
  virtualWidth: number | null
  virtualHeight: number | null
}

/** Colonnes de contenu d'une bande d'onglets pleine largeur ; la neuvième porte les deux flèches. */
export const TAB_STRIP_PAGE = 8

/**
 * Vrai quand les flèches d'un layout `scrollable` forment la bande d'onglets pleine largeur que
 * `LayoutParser` canonise : même ligne, et soit superposées, soit aux deux extrémités (0 et 8).
 *
 * Le moteur y impose huit cases par clic pour rattraper les pages écrites avant la fusion des
 * flèches, sans migration manuelle. Ignorer cette règle donne un aperçu qui avance d'un onglet
 * quand le jeu en avance huit.
 */
export function isSharedTabStrip(buttons: unknown): boolean {
  if (!Array.isArray(buttons)) return false
  const at = (wanted: string) =>
    buttons.find((b) => typeof b === 'object' && b !== null && (b as Record<string, unknown>).direction === wanted) as
      | { item?: { x?: number; y?: number } }
      | undefined
  const left = at('LEFT')
  const right = at('RIGHT')
  if (!left || !right) return false
  const lx = left.item?.x ?? 0
  const ly = left.item?.y ?? 0
  const rx = right.item?.x ?? 0
  const ry = right.item?.y ?? 0
  return ly === ry && (lx === rx || (lx === 0 && rx === 8))
}

/** Largeur par défaut d'un `SimpleLayout` parsé, et hauteur par défaut — voir `MenuDefinition`. */
const SIMPLE_LAYOUT_WIDTH = 9
const SIMPLE_LAYOUT_HEIGHT = 6

/**
 * La largeur virtuelle qu'une bande d'onglets partagée reçoit : le contenu arrondi au multiple de
 * huit supérieur, jamais moins d'une page.
 */
export function sharedTabStripWidth(contentWidth: number): number {
  const minimum = Math.max(contentWidth, TAB_STRIP_PAGE)
  return Math.floor((minimum + TAB_STRIP_PAGE - 1) / TAB_STRIP_PAGE) * TAB_STRIP_PAGE
}

/** Nombre de colonnes réellement occupées par les items d'un layout simple. */
function occupiedWidth(element: PoolElement | undefined): number {
  if (!element || (element.case !== 'simple' && element.case !== 'flex')) return 1
  const items = Array.isArray(element.value.items) ? element.value.items : []
  let maxX = -1
  for (const item of items) {
    for (const position of expandItemPositions(item)) {
      if (position.x > maxX) maxX = position.x
    }
  }
  return Math.max(maxX + 1, 1)
}

/** La surface virtuelle de [element], ou des axes libres quand il ne défile pas. */
export function scrollExtent(
  element: PoolElement | undefined,
  byId: ReadonlyMap<string, PoolElement>,
): ScrollExtent {
  if (!element || element.case !== 'scrollable') return { virtualWidth: null, virtualHeight: null }
  const innerId = typeof element.value.innerId === 'string' ? element.value.innerId : null
  const inner = innerId ? byId.get(innerId) : undefined
  const declaredWidth = typeof element.value.virtualWidth === 'number' ? element.value.virtualWidth : null
  const declaredHeight = typeof element.value.virtualHeight === 'number' ? element.value.virtualHeight : null
  const innerIsSimple = inner?.case === 'simple'

  const virtualWidth = isSharedTabStrip(element.value.buttons)
    ? sharedTabStripWidth(occupiedWidth(inner))
    : declaredWidth ?? (innerIsSimple ? SIMPLE_LAYOUT_WIDTH : null)

  return {
    virtualWidth,
    virtualHeight: declaredHeight ?? (innerIsSimple ? SIMPLE_LAYOUT_HEIGHT : null),
  }
}

/**
 * La fenêtre de chaque layout défilant du menu, par identifiant fonctionnel.
 *
 * Reprend la descente de `MenuLayoutTree.initializeStates` : un cadre impose sa taille à tout ce
 * qu'il contient, le reste hérite de la fenêtre du menu.
 */
export function scrollViewports(
  pool: PoolElement[],
  mainLayoutId: string | null,
  views: MenuView[],
  activeViewId: string | null,
  window: ScrollViewport,
): Record<string, ScrollViewport> {
  const byId = new Map<string, PoolElement>()
  for (const element of pool) {
    const id = element.value.id
    if (typeof id === 'string' && id) byId.set(id, element)
  }
  const poolIds: ReadonlySet<string> = new Set(byId.keys())

  const viewports: Record<string, ScrollViewport> = {}
  const visited = new Set<string>()

  const descend = (element: PoolElement, viewport: ScrollViewport) => {
    const key = typeof element.value.id === 'string' ? element.value.id : ''
    if (key && visited.has(key)) return
    if (key) visited.add(key)

    if (element.case === 'scrollable' && key) viewports[key] = viewport

    switch (element.case) {
      case 'frame': {
        const frames = Array.isArray(element.value.frames) ? element.value.frames : []
        for (const rawFrame of frames) {
          if (typeof rawFrame !== 'object' || rawFrame === null) continue
          const frame = rawFrame as Record<string, unknown>
          const declaredId = typeof frame.layoutId === 'string' ? frame.layoutId : null
          const layoutId = declaredId === VIEW_FRAME_PLACEHOLDER
            ? resolveViewFrameLayout(views, activeViewId, String(frame.id ?? ''), poolIds)
            : declaredId
          const target = layoutId ? byId.get(layoutId) : undefined
          if (!target) continue
          descend(target, {
            width: typeof frame.width === 'number' ? frame.width : viewport.width,
            height: typeof frame.height === 'number' ? frame.height : viewport.height,
          })
        }
        break
      }
      case 'composite': {
        const children = Array.isArray(element.value.children) ? element.value.children : []
        for (const childId of children) {
          if (typeof childId !== 'string') continue
          const child = byId.get(childId)
          if (child) descend(child, viewport)
        }
        break
      }
      case 'scrollable': {
        const innerId = typeof element.value.innerId === 'string' ? element.value.innerId : null
        const inner = innerId ? byId.get(innerId) : undefined
        if (inner) descend(inner, viewport)
        break
      }
      default:
        break
    }

    if (key) visited.delete(key)
  }

  const root = mainLayoutId ? byId.get(mainLayoutId) : undefined
  if (root) descend(root, window)
  return viewports
}

/** Les directions dans lesquelles la fenêtre peut encore bouger. */
export interface ScrollAvailability {
  up: boolean
  down: boolean
  left: boolean
  right: boolean
}

/**
 * La fenêtre laissée au contenu : un contrôle horizontal partagé occupe la dernière colonne.
 *
 * Miroir de `ScrollableLayout.getSlots`. Garder la neuvième colonne au contenu plaçait le premier
 * item de chaque page suivante sous la flèche.
 */
export function contentViewport(buttons: unknown, viewport: ScrollViewport): ScrollViewport {
  if (!isSharedTabStrip(buttons)) return viewport
  return { ...viewport, width: Math.max(1, viewport.width - 1) }
}

/**
 * Ce que `scrollNavigationAvailability` répond pour un décalage donné, sur la fenêtre **du contenu**
 * — celle sur laquelle le moteur borne aussi le décalage depuis le 28/09 (`Viewport.shiftedWithin`).
 */
export function scrollAvailability(
  scroll: { x: number; y: number },
  extent: ScrollExtent,
  content: ScrollViewport,
): ScrollAvailability {
  const max = (virtual: number | null, window: number) =>
    virtual === null ? Number.POSITIVE_INFINITY : Math.max(0, virtual - window)
  return {
    up: scroll.y > 0,
    down: scroll.y < max(extent.virtualHeight, content.height),
    left: scroll.x > 0,
    right: scroll.x < max(extent.virtualWidth, content.width),
  }
}

/** Direction d'un bouton de défilement, telle que la donnée la nomme. */
export type ScrollDirection = 'UP' | 'DOWN' | 'LEFT' | 'RIGHT'

/** Une flèche telle que le moteur la dessine. */
export interface DrawnArrow {
  /** La flèche dont l'item est montré. */
  direction: ScrollDirection
  /**
   * La flèche dont la CASE porte le dessin : celle de « suivant » pour une paire fusionnée, même à
   * la butée où le visuel devient celui de « précédent » (`mergedNavigationSlot`).
   */
  anchor: ScrollDirection
  /** Vrai quand la case porte les deux sens : clic gauche pour avancer, clic droit pour reculer. */
  merged: boolean
  hasNext: boolean
  hasPrevious: boolean
}

/**
 * Les flèches que le moteur dessine réellement, parmi celles que le layout déclare.
 *
 * Une flèche n'est dessinée que si son sens reste utile, et deux flèches opposées qui partagent
 * une case n'en produisent qu'une, toujours dans la case de « suivant » : pour la forme héritée
 * `x=0` / `x=8`, la case de gauche n'existe jamais. L'aperçu qui dessine les deux montre une flèche
 * que le joueur n'a pas.
 */
export function drawnScrollArrows(
  buttons: unknown,
  availability: ScrollAvailability,
): DrawnArrow[] {
  if (!Array.isArray(buttons)) return []
  const at = (wanted: ScrollDirection) =>
    buttons.find((b) => typeof b === 'object' && b !== null && (b as Record<string, unknown>).direction === wanted) as
      | { item?: { x?: number; y?: number } }
      | undefined

  const drawn: DrawnArrow[] = []
  const single = (direction: ScrollDirection, forward: boolean) => {
    drawn.push({ direction, anchor: direction, merged: false, hasNext: forward, hasPrevious: !forward })
  }
  const pair = (next: ScrollDirection, previous: ScrollDirection, hasNext: boolean, hasPrevious: boolean) => {
    if (!hasNext && !hasPrevious) return
    drawn.push({ direction: hasNext ? next : previous, anchor: next, merged: true, hasNext, hasPrevious })
  }

  const up = at('UP')
  const down = at('DOWN')
  const sharedVertical = Boolean(up && down) &&
    up?.item?.x === down?.item?.x && up?.item?.y === down?.item?.y
  if (sharedVertical) {
    pair('DOWN', 'UP', availability.down, availability.up)
  } else {
    if (availability.up && up) single('UP', false)
    if (availability.down && down) single('DOWN', true)
  }

  if (isSharedTabStrip(buttons)) {
    pair('RIGHT', 'LEFT', availability.right, availability.left)
  } else {
    if (availability.left && at('LEFT')) single('LEFT', false)
    if (availability.right && at('RIGHT')) single('RIGHT', true)
  }
  return drawn
}

/**
 * Le lore d'une flèche fusionnée : sa propre description, plus le rappel des deux clics.
 *
 * Miroir de `mergedNavigationSlot` / `navigationItem`. Ces lignes sont ajoutées **au rendu** et
 * n'existent nulle part dans les données : l'aperçu qui ne les montre pas affiche un lore plus
 * court que celui du jeu.
 */
export function mergedArrowLore(lore: string[], arrow: DrawnArrow): string[] {
  if (!arrow.merged) return lore
  const hints: string[] = []
  if (arrow.hasNext) hints.push(ui('Clic gauche : suivant', 'Left click: next'))
  if (arrow.hasPrevious) hints.push(ui('Clic droit : précédent', 'Right click: previous'))
  return [...lore, ...hints]
}

/**
 * Le décalage après un cran, borné aux deux bouts comme `Viewport.shiftedWithin`.
 * [viewport] est la fenêtre DU CONTENU ([contentViewport]) : une flèche fusionnée garde sa colonne.
 */
export function shiftedScroll(
  current: { x: number; y: number },
  step: ScrollStep,
  extent: ScrollExtent,
  viewport: ScrollViewport,
): { x: number; y: number } {
  const stepX = step.byPage ? Math.max(1, viewport.width) : 1
  const stepY = step.byPage ? Math.max(1, viewport.height) : 1
  const limit = (virtual: number | null, window: number) =>
    virtual === null ? Number.POSITIVE_INFINITY : Math.max(0, virtual - window)
  return {
    x: clamp(current.x + step.dx * stepX, limit(extent.virtualWidth, viewport.width)),
    y: clamp(current.y + step.dy * stepY, limit(extent.virtualHeight, viewport.height)),
  }
}

function clamp(value: number, max: number): number {
  return Math.min(Math.max(value, 0), max)
}
