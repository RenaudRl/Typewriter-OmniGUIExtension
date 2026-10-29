import { slotCellPosition, type ContainerMeta } from '../model/container'
import { isBearingItem } from '../model/drawnSlots'
import { expandItemPositions, type PoolElement, type PoolItem } from '../model/pool'
import {
  resolveViewFrameLayout,
  templateFillingFrame,
  VIEW_FRAME_PLACEHOLDER,
  type MenuView,
} from '../model/menuViews'
import { slotVisibility, type TestPlayer } from '../model/criteria'
import { flexGeometry, flexPositions } from '../model/flexLayout'
import {
  isPaginationButtonDrawn,
  paginationButtonAction,
  scrollButtonAction,
  slotNavigation,
  type NavAction,
} from '../model/navigation'
import {
  contentViewport,
  drawnScrollArrows,
  mergedArrowLore,
  isSharedTabStrip,
  scrollAvailability,
  scrollExtent,
  type ScrollDirection,
} from '../model/scrollBounds'
import type { LayerOverride } from '../model/states'
import { assetPreviewUrl, type AssetRegistry } from '../assets/assetRegistry'
import { ui } from '../net/text'
import { plainText } from './minimessage'
import { readItem, storagePlaceholderMaterial } from '../model/itemComponents'

/**
 * Projection d'un pool de layouts sur la grille du conteneur : ce que l'éditeur DESSINE.
 *
 * Fonction pure, sortie de `PoolRenderer` pour qu'une seule traversée serve au canevas, à l'outil de
 * banc (`h-editor-projection.mts`) et aux tests de référence contre le jeu (R2.4). Avant, l'outil en
 * gardait une copie, dont la dérive n'aurait fait rougir aucun test.
 */
export interface RenderedSlot {
  key: string
  /** Index de case dans le conteneur (`ligne × 9 + colonne`), celui que le jeu adresse. */
  slot: number
  /** Position en pixels de la case — la grille du client n'est pas régulière. */
  x: number
  y: number
  itemEditorId?: string
  buttonType?: string
  material?: string
  overrideSrc?: string
  conditional: boolean
  /** Layout the item belongs to (for the properties panel). */
  layoutEditorId?: string
  /** Pourquoi le joueur de test ne verrait pas ce slot ; null quand il le verrait. */
  hiddenReason: string | null
  /** Ce qu'un clic gauche déplace en jeu ; null pour un slot qui ne route nulle part. */
  nav: NavAction | null
  /** Le slot transporte une identité ou un comportement — décide qui survit à un recouvrement. */
  bearing: boolean
  /** Id FONCTIONNEL du layout porteur — cible par défaut d'une commande qui n'en nomme pas. */
  layoutId: string | null
  /** False for repeated (expanded) copies — only the base position drags. */
  primary: boolean
  /** True for a slot owned by the inherited template: shown, never editable here. */
  inherited: boolean
  /** Entrée qui déclare ce slot quand il est hérité — celle qu'il faut ouvrir pour l'éditer. */
  ownerEntryId: string | null
  /** Nom affiché, tags MiniMessage retirés. Vide quand le slot n'en porte pas. */
  displayName: string
  /** Lignes de lore, tags retirés. */
  lore: string[]
  /** Quantité affichée sur la case, comme en jeu : rien quand elle vaut un. */
  amount: number
  /** Item enchanté ou `glint_override` : la case brille. */
  glint: boolean
  /** Clé de modèle d'un item custom, quand il en porte une. */
  modelKey: string
  /** CMD non résolu par l'aperçu (nombre ou nom de type), vide s'il n'y en a pas : la case le signale. */
  customModelData: string
}

/** A `@view` frame the active view fills with nothing — a hole the runtime leaves silently. */
export interface EmptyViewFrame {
  frameId: string
  viewId: string | null
  /** Gabarit qui remplira ce cadre après sélection d'un élément, ou null si rien ne le remplit. */
  filledByTemplate: string | null
  x: number
  y: number
  width: number
  height: number
}

export interface Projection {
  slots: RenderedSlot[]
  emptyViewFrames: EmptyViewFrame[]
}

/** Lore inchangé : seul un contrôle de navigation fusionné en ajoute au rendu. */
const identityLore = (lore: string[]) => lore

/** `Var<String>` sérialisé : une chaîne littérale, ou un objet quand la valeur est dynamique. */
function readMiniMessage(raw: unknown): string {
  return typeof raw === 'string' ? plainText(raw) : ''
}

/** Null quand le slot ne pose pas son propre lore — les composants de l'item prennent le relais. */
function readLore(raw: unknown): string[] | null {
  if (!Array.isArray(raw) || raw.length === 0) return null
  return raw.flatMap((line) => {
    const text = readMiniMessage(line)
    return text ? [text] : []
  })
}

interface ProjectionContext {
  /** Grid offset applied to item positions (frames). */
  offsetX: number
  offsetY: number
  /** Scroll offset subtracted from virtual positions (scrollable preview). */
  scrollX: number
  scrollY: number
  /** Visible window, in grid cells, relative to offset. Null = whole grid. */
  clipWidth: number | null
  clipHeight: number | null
}

const ROOT_CONTEXT: ProjectionContext = {
  offsetX: 0,
  offsetY: 0,
  scrollX: 0,
  scrollY: 0,
  clipWidth: null,
  clipHeight: null,
}

export interface ProjectionInput {
  pool: PoolElement[]
  inheritedPool: PoolElement[]
  meta: ContainerMeta
  slotCount: number
  mainLayoutId: string | null
  pagePreview: Record<string, number>
  scrollPreview: Record<string, { x: number; y: number }>
  slotOverrides: Record<string, LayerOverride>
  layoutOverrides: { visibleSlots?: number[]; hiddenSlots?: number[]; activePage?: number }
  assets: AssetRegistry
  views: MenuView[]
  activeViewId: string | null
  inheritedOwners: Record<string, string>
  /** Null : conditions non jouées, toutes les cases visibles (banc mesuré avec un opérateur). */
  testPlayer: TestPlayer | null
  /** Vrai en mode navigation : un slot dont les conditions ne passent pas est retiré, comme en jeu. */
  hideUnmetSlots: boolean
}

export function projectPool({
  pool, inheritedPool, meta, slotCount, mainLayoutId,
  pagePreview, scrollPreview, slotOverrides, layoutOverrides, assets, views, activeViewId,
  inheritedOwners, testPlayer, hideUnmetSlots,
}: ProjectionInput): Projection {
  const byId = new Map<string, PoolElement>()
  const ownIds = new Set<string>()
  for (const element of [...inheritedPool, ...pool]) {
    const id = element.value.id
    if (typeof id !== 'string' || !id) continue
    byId.set(id, element)
  }
  for (const element of pool) {
    if (typeof element.value.id === 'string' && element.value.id) ownIds.add(element.value.id)
  }
  const isOwn = (element: PoolElement) =>
    typeof element.value.id === 'string' && ownIds.has(element.value.id)
  const poolIds: ReadonlySet<string> = new Set(byId.keys())

  const result: RenderedSlot[] = []
  const emptyViewFrames: EmptyViewFrame[] = []
  const visited = new Set<string>()

  const walk = (element: PoolElement, context: ProjectionContext) => {
    const layoutKey = element.value.editorId ?? element.value.id ?? ''
    if (visited.has(layoutKey)) return
    visited.add(layoutKey)

    switch (element.case) {
      case 'simple':
        projectItems(element, itemsOf(element), context)
        break
      case 'flex': {
        // Un `flex` ignore les coordonnées déclarées : le moteur range ses items dans l'ordre.
        const expanded = itemsOf(element).flatMap((item) =>
          expandItemPositions(item).map((_, repetition) => ({ item, repetition })),
        )
        const geometry = flexGeometry(element.value, context.clipWidth ?? 9)
        flexPositions(expanded.length, geometry).forEach((cell, index) => {
          if (!cell) return
          const { item, repetition } = expanded[index]
          pushSlot(element, item, cell.x, cell.y, context, `f${index}`, repetition === 0)
        })
        break
      }
      case 'paginated': {
        const items = itemsOf(element)
        const perPage = typeof element.value.itemsPerPage === 'number' ? element.value.itemsPerPage : 45
        const configuredSlots = Array.isArray(element.value.slots)
          ? (element.value.slots as number[]).filter((slot) => typeof slot === 'number')
          : []
        const physicalSlots = configuredSlots.length > 0
          ? configuredSlots
          : Array.from({ length: slotCount }, (_, index) => index)
        // Une page forcée négative est retenue par le moteur puis ignorée (`takeIf { it >= 0 }`).
        const forced = layoutOverrides.activePage
        const page = (forced !== undefined && forced >= 0 ? forced : undefined) ?? pagePreview[element.value.id ?? ''] ?? 0
        const pageItems = items.slice(page * perPage, (page + 1) * perPage)
        pageItems.forEach((item, index) => {
          const physical = physicalSlots[index]
          if (physical === undefined) return
          pushSlot(element, item, physical % 9, Math.floor(physical / 9), context, `p${index}`, true)
        })
        // Les commandes de pagination se rendent à leur propre position, mais seulement là où le
        // moteur les dessine : pas de « suivant » sur la dernière page — voir `isPaginationButtonDrawn`.
        const navigationButtons = Array.isArray(element.value.navigationButtons)
          ? element.value.navigationButtons
          : []
        const pageCount = Math.max(1, Math.ceil(items.length / Math.max(1, perPage)))
        navigationButtons.forEach((button, index) => {
          if (typeof button !== 'object' || button === null) return
          const item = (button as { item?: PoolItem }).item
          if (!item) return
          const layoutId = typeof element.value.id === 'string' ? element.value.id : null
          const role = (button as Record<string, unknown>).role
          const hidden = isPaginationButtonDrawn(role, page, pageCount)
            ? null
            : ui(
                'Bouton de pagination en butée : le moteur ne le dessine pas sur cette page.',
                'Pagination button at its limit: the engine does not draw it on this page.',
              )
          projectItems(
            element, [item], context, `n${index}`,
            paginationButtonAction(button, layoutId), hidden,
          )
        })
        break
      }
      case 'scrollable': {
        const innerId = typeof element.value.innerId === 'string' ? element.value.innerId : null
        const inner = innerId ? byId.get(innerId) : null
        const scroll = scrollPreview[element.value.id ?? ''] ?? { x: 0, y: 0 }
        const virtualWidth = typeof element.value.virtualWidth === 'number' ? element.value.virtualWidth : 9
        const virtualHeight = typeof element.value.virtualHeight === 'number' ? element.value.virtualHeight : null
        const sharedStrip = isSharedTabStrip(element.value.buttons)
        const window = { width: context.clipWidth ?? 9, height: context.clipHeight ?? 6 }
        const content = contentViewport(element.value.buttons, window)
        if (inner) {
          walk(inner, {
            ...context,
            scrollX: context.scrollX + scroll.x,
            scrollY: context.scrollY + scroll.y,
            clipWidth: Math.min(content.width, virtualWidth),
            clipHeight: context.clipHeight ?? virtualHeight ?? null,
          })
        }
        // Une flèche n'est dessinée que dans un sens encore utile, et deux flèches opposées qui
        // partagent une case n'en produisent qu'une : voir `drawnScrollArrows`.
        const available = drawnScrollArrows(
          element.value.buttons,
          scrollAvailability(scroll, scrollExtent(element, byId), content),
        )
        const buttons = Array.isArray(element.value.buttons) ? element.value.buttons : []
        const itemOf = (wanted: ScrollDirection): PoolItem | undefined =>
          (buttons.find((b) => typeof b === 'object' && b !== null && (b as Record<string, unknown>).direction === wanted) as
            { item?: PoolItem } | undefined)?.item
        buttons.forEach((button, index) => {
          if (typeof button !== 'object' || button === null) return
          const item = (button as { item?: PoolItem }).item
          if (!item) return
          const layoutId = typeof element.value.id === 'string' ? element.value.id : null
          const direction = (button as Record<string, unknown>).direction as ScrollDirection
          // Sa case porte la flèche fusionnée au visuel de l'autre sens : c'est celle-là qui s'y dessine.
          if (available.some((candidate) => candidate.anchor === direction && candidate.direction !== direction)) return
          const arrow = available.find((candidate) => candidate.direction === direction)
          const anchorItem = arrow && arrow.anchor !== direction ? itemOf(arrow.anchor) : undefined
          const placed = anchorItem ? { ...item, x: anchorItem.x, y: anchorItem.y } : item
          // `ScrollableLayout.getSlots` ajoute ses flèches APRÈS le filtrage du contenu : elles
          // échappent au cadre porteur, et le jeu en peint une sous la grille là où l'aperçu la
          // supprimait. Seules les bornes du conteneur les arrêtent.
          projectItems(
            element, [placed], { ...context, clipWidth: null, clipHeight: null }, `b${index}`,
            scrollButtonAction(button, layoutId, sharedStrip),
            arrow ? null : ui('Flèche en butée : le moteur ne la dessine pas dans ce sens.', 'Arrow at its limit: the engine does not draw it in this direction.'),
            arrow ? (lore) => mergedArrowLore(lore, arrow) : undefined,
          )
        })
        break
      }
      case 'frame': {
        const frames = Array.isArray(element.value.frames) ? element.value.frames : []
        for (const rawFrame of frames) {
          if (typeof rawFrame !== 'object' || rawFrame === null) continue
          const frame = rawFrame as Record<string, unknown>
          const declaredId = typeof frame.layoutId === 'string' ? frame.layoutId : null
          const layoutId = declaredId === VIEW_FRAME_PLACEHOLDER
            ? resolveViewFrameLayout(views, activeViewId, String(frame.id ?? ''), poolIds)
            : declaredId
          const target = layoutId ? byId.get(layoutId) : null
          if (!target) {
            // Un cadre `@view` que la vue active ne remplit pas se rend vide, en silence, au
            // runtime comme ici. Le dire à l'endroit exact où le trou apparaît est la seule
            // façon d'en faire une information plutôt qu'une énigme.
            if (declaredId === VIEW_FRAME_PLACEHOLDER) {
              const emptyFrameId = String(frame.id ?? '')
              emptyViewFrames.push({
                frameId: emptyFrameId,
                viewId: activeViewId,
                filledByTemplate: templateFillingFrame(views, activeViewId, emptyFrameId, poolIds),
                x: context.offsetX + (typeof frame.x === 'number' ? frame.x : 0),
                y: context.offsetY + (typeof frame.y === 'number' ? frame.y : 0),
                width: typeof frame.width === 'number' ? frame.width : 9,
                height: typeof frame.height === 'number' ? frame.height : 1,
              })
            }
            continue
          }
          walk(target, {
            ...context,
            offsetX: context.offsetX + (typeof frame.x === 'number' ? frame.x : 0),
            offsetY: context.offsetY + (typeof frame.y === 'number' ? frame.y : 0),
            clipWidth: typeof frame.width === 'number' ? frame.width : context.clipWidth,
            clipHeight: typeof frame.height === 'number' ? frame.height : context.clipHeight,
          })
        }
        break
      }
      case 'composite': {
        const children = Array.isArray(element.value.children) ? element.value.children : []
        for (const childId of children) {
          if (typeof childId !== 'string') continue
          const child = byId.get(childId)
          if (child) walk(child, context)
        }
        break
      }
      case 'storage': {
        const storageSlots = Array.isArray(element.value.slots) ? element.value.slots : []
        storageSlots.forEach((rawSlot, index) => {
          if (typeof rawSlot !== 'object' || rawSlot === null) return
          const slot = rawSlot as PoolItem
          pushSlot(element, slot, slot.x ?? 0, slot.y ?? 0, context, `s${index}`, true, true)
        })
        break
      }
      case 'merchant': {
        // Le conteneur MERCHANT n'expose que les trois cases d'UN échange : les deux coûts puis
        // le résultat, dans l'ordre de `MerchantMenu`. L'échange montré suit l'aperçu de page.
        const trades = Array.isArray(element.value.trades) ? element.value.trades : []
        const index = pagePreview[element.value.id ?? ''] ?? 0
        const trade = trades[index] ?? trades[0]
        if (typeof trade !== 'object' || trade === null) break
        const parts = trade as Record<string, unknown>
        for (const [position, field] of (['costOne', 'costTwo', 'result'] as const).entries()) {
          const item = parts[field]
          if (item === undefined) continue
          pushSlot(element, { item } as PoolItem, position, 0, context, `t${index}:${field}`, true)
        }
        break
      }
      case 'book':
        // Éditeur dédié : un livre n'a pas de grille à projeter.
        break
    }

    visited.delete(layoutKey)
  }

  const projectItems = (
    element: PoolElement,
    items: PoolItem[],
    context: ProjectionContext,
    keyPrefix = '',
    autoNav: NavAction | null = null,
    hiddenBecause: string | null = null,
    renderLore?: (lore: string[]) => string[],
  ) => {
    items.forEach((item, itemIndex) => {
      const positions = expandItemPositions(item)
      positions.forEach((position, positionIndex) => {
        pushSlot(
          element,
          item,
          position.x,
          position.y,
          context,
          `${keyPrefix}${itemIndex}:${positionIndex}`,
          positionIndex === 0,
          false,
          autoNav,
          hiddenBecause,
          renderLore,
        )
      })
    })
  }

  const pushSlot = (
    element: PoolElement,
    item: PoolItem,
    gridX: number,
    gridY: number,
    context: ProjectionContext,
    key: string,
    primary: boolean,
    isStorage = false,
    autoNav: NavAction | null = null,
    hiddenBecause: string | null = null,
    renderLore?: (lore: string[]) => string[],
  ) => {
    // Scroll offset applies in virtual space; clip against the visible window.
    const visibleX = gridX - context.scrollX
    const visibleY = gridY - context.scrollY
    if (visibleX < 0 || visibleY < 0) return
    if (context.clipWidth !== null && visibleX >= context.clipWidth) return
    if (context.clipHeight !== null && visibleY >= context.clipHeight) return
    const finalX = visibleX + context.offsetX
    const finalY = visibleY + context.offsetY
    const slotIndex = finalY * 9 + finalX
    if (finalX < 0 || finalX > 8 || finalY < 0 || slotIndex >= slotCount) return
    if (layoutOverrides.visibleSlots && !layoutOverrides.visibleSlots.includes(slotIndex)) return
    if (layoutOverrides.hiddenSlots?.includes(slotIndex)) return
    const override = slotOverrides[`${gridX}:${gridY}`]
    if (override?.visible === false) return
    // En jeu, un slot dont les critères ne passent pas n'est pas grisé : il n'existe pas. Le mode
    // navigation reproduit ce retrait ; le mode édition les garde tous, sinon un slot conditionnel
    // deviendrait impossible à sélectionner.
    const visibility = testPlayer ? slotVisibility(item, testPlayer) : { visible: true as const }
    const hidden = visibility.visible ? hiddenBecause : visibility.reason
    if (hidden && hideUnmetSlots) return
    const cell = slotCellPosition(meta, slotIndex)
    const summary = readItem(item.item)
    result.push({
      key: `${element.value.editorId ?? element.value.id ?? 'layout'}:${key}`,
      slot: slotIndex,
      x: cell.x,
      y: cell.y,
      itemEditorId: item.editorId,
      buttonType: item.buttonType,
      nav: slotNavigation(item) ?? autoNav,
      // Une flèche de défilement ou de pagination ne porte rien dans les données : sa commande est
      // fabriquée au rendu par `LayoutParser`. En jeu elle est donc porteuse, et c'est elle qui
      // gagne la case qu'elle partage avec le dernier onglet — l'ignorer inversait le vainqueur.
      bearing: isBearingItem(item) || autoNav !== null,
      layoutId: typeof element.value.id === 'string' ? element.value.id : null,
      material: isStorage
        ? storagePlaceholderMaterial(item)
        : override?.material?.toUpperCase() || summary.material || undefined,
      overrideSrc: override?.src ? assets.byId.get(override.src) ? assetPreviewUrl(assets.byId.get(override.src)!) : undefined : undefined,
      conditional:
        (Array.isArray(item.criteria) && item.criteria.length > 0) || Boolean(item.viewPermission),
      hiddenReason: hidden,
      layoutEditorId: element.value.editorId,
      primary,
      inherited: !isOwn(element),
      ownerEntryId: isOwn(element)
        ? null
        : (typeof element.value.id === 'string' ? inheritedOwners[element.value.id] ?? null : null),
      // `displayName`/`lore` posés directement sur le slot restent prioritaires : c'est ce que
      // le panneau de propriétés écrit. Sinon, ils viennent des composants de l'item.
      // Un override d'état remplace nom, lore et quantité de l'item, comme `StateAwareLayout.applyOverrides`.
      displayName: override?.text ?? (readMiniMessage(item.displayName) || summary.displayName),
      lore: (renderLore ?? identityLore)(override?.lore ?? readLore(item.lore) ?? summary.lore),
      amount: override?.amount ?? summary.amount,
      glint: summary.glint,
      modelKey: summary.modelKey,
      customModelData: override?.customModelData ? String(override.customModelData) : summary.customModelData,
    })
  }

  const itemsOf = (element: PoolElement): PoolItem[] =>
    Array.isArray(element.value.items) ? (element.value.items as PoolItem[]) : []

  const main = mainLayoutId ? byId.get(mainLayoutId) : null
  if (main) {
    walk(main, ROOT_CONTEXT)
  } else {
    // No main layout: show every simple/flex layout so nothing is invisible.
    for (const element of pool) {
      if (element.case === 'simple' || element.case === 'flex') {
        projectItems(element, itemsOf(element), ROOT_CONTEXT)
      }
    }
  }

  return { slots: result, emptyViewFrames }
}
