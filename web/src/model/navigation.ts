/**
 * Ce qu'un clic sur un slot fait bouger à l'écran, tel que le moteur le décide.
 *
 * Le moteur ne stocke aucune « action de navigation » : il lit les commandes internes `gui:*` d'un
 * slot au clic (`MenuSessionService.handleInternalCommand`) et, pour un onglet de vue, en ajoute
 * une lui-même (`ViewTabResolverLayout`). L'aperçu doit donc relire les mêmes chaînes pour bouger
 * comme le jeu — d'où une lecture séparée du rendu, testable sans navigateur.
 */

import { ui } from '../net/text'
import { VIEW_TAB_PREFIX } from './menuViews'
import type { PoolElement, PoolItem } from './pool'
import { contentViewport, scrollExtent, shiftedScroll, TAB_STRIP_PAGE, type ScrollViewport } from './scrollBounds'

export type NavAction =
  | { kind: 'page'; delta: number; layoutId: string | null }
  | { kind: 'scroll'; dx: number; dy: number; layoutId: string | null; byPage: boolean }
  | { kind: 'view'; viewId: string }
  | { kind: 'open'; target: string }
  | { kind: 'back' }
  | { kind: 'home' }
  | { kind: 'close' }
  | { kind: 'refresh' }

/** Commandes qui emmènent le joueur sur un autre écran — miroir de `MenuViewSupport`. */
const SCREEN_CHANGING = ['gui:view ', 'gui:open ', 'gui:action ', 'gui:back', 'gui:home']

/** L'action que produit une commande, ou null quand elle ne déplace rien à l'écran. */
export function parseGuiCommand(raw: string): NavAction | null {
  const cmd = raw.trim()
  if (cmd === 'gui:back') return { kind: 'back' }
  if (cmd === 'gui:home') return { kind: 'home' }
  if (cmd === 'gui:close') return { kind: 'close' }
  if (cmd === 'gui:refresh') return { kind: 'refresh' }

  const parts = cmd.split(/\s+/)
  const verb = parts[0]

  if (verb === 'gui:page') {
    return { kind: 'page', delta: intOr(parts[1], 0), layoutId: parts[2] ?? null }
  }
  if (verb === 'gui:scroll' || verb === 'gui:scrollpage') {
    return {
      kind: 'scroll',
      dx: intOr(parts[1], 0),
      dy: intOr(parts[2], 0),
      layoutId: parts[3] ?? null,
      byPage: verb === 'gui:scrollpage',
    }
  }
  if (verb === 'gui:view') {
    const viewId = parts.slice(1).join(' ').trim()
    return viewId ? { kind: 'view', viewId } : null
  }
  if (verb === 'gui:open' || verb === 'gui:action') {
    const target = parts.slice(1).join(' ').trim()
    return target ? { kind: 'open', target } : null
  }
  return null
}

/**
 * L'action qu'un clic gauche déclenche sur [item], ou null quand le slot est inerte.
 *
 * L'ordre reproduit celui du moteur : les commandes propres du slot d'abord, puis l'auto-câblage
 * de l'onglet de vue — un onglet qui route déjà quelque part garde sa propre destination, sinon
 * les deux navigations partiraient ensemble.
 */
export function slotNavigation(item: PoolItem): NavAction | null {
  const commands = clickCommands(item)
  for (const command of commands) {
    const action = parseGuiCommand(command)
    if (action) return action
  }

  const tabViewId = viewTabId(item)
  if (tabViewId && !commands.some(changesScreen)) return { kind: 'view', viewId: tabViewId }
  return null
}

/**
 * Le défilement qu'un bouton d'un layout `scrollable` déclenche, ou null s'il n'en décrit aucun.
 *
 * La commande n'existe pas dans les données : `LayoutParser` la fabrique à chaque rendu depuis la
 * direction et le pas du bouton. Sans ce miroir, une flèche de liste paraîtrait inerte dans
 * l'aperçu alors qu'elle défile en jeu.
 *
 * @param sharedStrip vrai pour une bande d'onglets pleine largeur — voir [isSharedTabStrip] : le
 *        moteur y force huit cases par clic, quel que soit le pas déclaré.
 */
export function scrollButtonAction(
  button: unknown,
  layoutId: string | null,
  sharedStrip = false,
): NavAction | null {
  if (typeof button !== 'object' || button === null || !layoutId) return null
  const { direction, step, stepMode } = button as Record<string, unknown>
  const horizontal = direction === 'LEFT' || direction === 'RIGHT'
  const canonical = sharedStrip && horizontal
  const declared = typeof step === 'number' && Number.isInteger(step) ? step : 1
  const distance = canonical ? TAB_STRIP_PAGE : declared
  // Gson n'applique pas les défauts Kotlin : un `stepMode` absent arrive à null et vaut PAGE.
  const byPage = canonical ? false : stepMode !== 'ITEM'
  const base = { kind: 'scroll' as const, layoutId, byPage }
  switch (direction) {
    case 'UP': return { ...base, dx: 0, dy: -distance }
    case 'DOWN': return { ...base, dx: 0, dy: distance }
    case 'LEFT': return { ...base, dx: -distance, dy: 0 }
    case 'RIGHT': return { ...base, dx: distance, dy: 0 }
    default: return null
  }
}


/**
 * L'action d'une commande de pagination (`navigationButtons`), ou null pour l'indicateur.
 *
 * Comme les flèches de défilement, ces commandes sont fabriquées au rendu par `LayoutParser` et
 * n'existent pas dans les données.
 */
export function paginationButtonAction(button: unknown, layoutId: string | null): NavAction | null {
  if (typeof button !== 'object' || button === null) return null
  switch ((button as Record<string, unknown>).role) {
    case 'NEXT': return layoutId ? { kind: 'page', delta: 1, layoutId } : null
    case 'PREVIOUS': return layoutId ? { kind: 'page', delta: -1, layoutId } : null
    case 'BACK': return { kind: 'back' }
    default: return null
  }
}

/** Défaut du moteur pour un layout paginé qui ne dit pas combien d'items tiennent sur une page. */
const DEFAULT_ITEMS_PER_PAGE = 45

/**
 * Nombre de pages du layout paginé [layoutId], ou null quand aucun layout paginé ne porte cet id.
 *
 * Distinguer « pas paginé » de « une seule page » est ce qui permet de dire à l'auteur qu'un
 * bouton de pagination vise une cible qui n'en est pas une, au lieu de rester sans effet.
 */
export function paginatedPageCount(pool: PoolElement[], layoutId: string | null): number | null {
  if (!layoutId) return null
  const element = pool.find((candidate) => candidate.case === 'paginated' && candidate.value.id === layoutId)
  if (!element) return null
  const items = Array.isArray(element.value.items) ? element.value.items : []
  const perPage = typeof element.value.itemsPerPage === 'number' && element.value.itemsPerPage > 0
    ? element.value.itemsPerPage
    : DEFAULT_ITEMS_PER_PAGE
  return Math.max(1, Math.ceil(items.length / perPage))
}

/**
 * Vrai quand le moteur dessine ce bouton de pagination sur la page courante.
 *
 * Miroir de `PaginatedLayout.getSlots` : une flèche n'apparaît que s'il y a où aller, et
 * l'indicateur seulement au-delà d'une page. L'aperçu qui les dessine toujours montre des boutons
 * que le joueur n'a pas sur la première ni sur la dernière page.
 */
export function isPaginationButtonDrawn(role: unknown, page: number, pageCount: number): boolean {
  switch (role) {
    case 'NEXT': return page < pageCount - 1
    case 'PREVIOUS': return page > 0
    case 'INDICATOR': return pageCount > 1
    default: return true
  }
}

/** L'id de vue d'un onglet (`buttonPrefix` `view:`), ou null quand le slot n'en est pas un. */
export function viewTabId(item: PoolItem): string | null {
  if (item.buttonPrefix !== VIEW_TAB_PREFIX) return null
  const viewId = typeof item.buttonType === 'string' ? item.buttonType.trim() : ''
  return viewId || null
}

/** Ce que l'aperçu doit changer, une fois la commande du slot résolue contre l'état courant. */
export type NavEffect =
  | { kind: 'setPage'; layoutId: string; page: number }
  | { kind: 'setScroll'; layoutId: string; x: number; y: number }
  | { kind: 'setView'; viewId: string }
  | { kind: 'openMenu'; entryId: string }
  | { kind: 'popMenu'; depth: number }
  | { kind: 'none' }

export interface NavResolution {
  effect: NavEffect
  /** Ce que l'auteur doit lire après le clic — jamais vide, y compris quand rien ne bouge. */
  notice: string
}

export interface NavContext {
  pool: PoolElement[]
  /** Page courante par id FONCTIONNEL de layout. */
  pages: Readonly<Record<string, number>>
  scrolls: Readonly<Record<string, { x: number; y: number }>>
  /** Id du layout porteur du slot cliqué, cible par défaut d'une commande qui n'en nomme pas. */
  ownLayoutId: string | null
  knownViewIds: ReadonlySet<string>
  /**
   * Entrées que l'éditeur sait ouvrir. `gui:open` vise un id d'entrée **déclenchable** : souvent le
   * menu lui-même, parfois une action d'une autre extension que l'éditeur ne connaît pas.
   */
  openableMenuIds: ReadonlySet<string>
  /**
   * Entrées qui ouvrent un menu sans en être un, et le menu qu'elles ouvrent — servi par
   * `fetchMenuList`. Le moteur suit cette indirection ; sans elle, l'onglet des quêtes ou celui de
   * la boutique paraît inerte alors qu'il mène quelque part.
   */
  menuAliases?: Readonly<Record<string, string>>
  /** Écrans empilés derrière celui-ci, pour `gui:back` et `gui:home`. */
  stackDepth: number
  /**
   * Fenêtre visible de chaque layout défilant, par identifiant fonctionnel — voir
   * `scrollViewports`. Elle borne le défilement par le haut et donne le pas d'un cran de page.
   *
   * Obligatoire : un layout absent de cette table est un layout dont la fenêtre n'a pas été
   * calculée, et le défilement y reste libre — ce que le champ dit explicitement, plutôt qu'un
   * défaut implicite qui bornerait au jugé.
   */
  scrollViewports: Readonly<Record<string, ScrollViewport>>
}


/**
 * Traduit l'action d'un slot en changement d'aperçu, ou explique pourquoi rien ne bouge.
 *
 * Le moteur peut suivre une action que l'éditeur ne sait pas suivre — ouvrir une autre entrée,
 * revenir en arrière, fermer l'inventaire. Le résultat le dit au lieu de laisser croire à une
 * panne : c'est la raison d'être du `notice`, qui existe même sur un effet nul.
 */
export function resolveNavigation(action: NavAction | null, context: NavContext): NavResolution {
  if (!action) return { effect: { kind: 'none' }, notice: ui('Ce slot ne déclenche aucune navigation.', 'This slot triggers no navigation.') }

  switch (action.kind) {
    case 'page': {
      const layoutId = action.layoutId ?? context.ownLayoutId
      if (!layoutId) {
        return inert(
          ui(
            'Bouton de pagination sans cible : le moteur ne saurait pas non plus quoi tourner.',
            'Pagination button without a target: the engine would not know what to turn either.',
          ),
        )
      }
      const count = paginatedPageCount(context.pool, layoutId)
      if (count === null) {
        return inert(
          ui(
            `« ${layoutId} » n'est pas un layout paginé — ce bouton reste sans effet en jeu.`,
            `"${layoutId}" is not a paginated layout — this button has no effect in game.`,
          ),
        )
      }
      const current = context.pages[layoutId] ?? 0
      const next = clamp(current + action.delta, 0, count - 1)
      if (next === current) {
        return inert(
          ui(`Déjà sur la page ${current + 1}/${count} de « ${layoutId} ».`, `Already on page ${current + 1}/${count} of "${layoutId}".`),
        )
      }
      return {
        effect: { kind: 'setPage', layoutId, page: next },
        notice: ui(`Page ${next + 1}/${count} de « ${layoutId} ».`, `Page ${next + 1}/${count} of "${layoutId}".`),
      }
    }
    case 'scroll': {
      const layoutId = action.layoutId ?? context.ownLayoutId
      if (!layoutId) {
        return inert(
          ui(
            'Bouton de défilement sans cible : le moteur ne saurait pas non plus quoi décaler.',
            'Scroll button without a target: the engine would not know what to scroll either.',
          ),
        )
      }
      const current = context.scrolls[layoutId] ?? { x: 0, y: 0 }
      // Une fenêtre non calculée laisse le défilement libre : borner sans connaître la fenêtre
      // masquerait du contenu que le jeu affiche.
      const viewport = context.scrollViewports[layoutId]
      const byId = new Map(
        context.pool.flatMap((element) =>
          typeof element.value.id === 'string' && element.value.id ? [[element.value.id, element] as const] : [],
        ),
      )
      const extent = viewport ? scrollExtent(byId.get(layoutId), byId) : UNBOUNDED
      const content = viewport ? contentViewport(byId.get(layoutId)?.value.buttons, viewport) : SINGLE_CELL_STEP
      const next = shiftedScroll(current, action, extent, content)
      if (next.x === current.x && next.y === current.y) {
        return inert(ui(`Déjà en butée sur « ${layoutId} ».`, `Already at the end on "${layoutId}".`))
      }
      return {
        effect: { kind: 'setScroll', layoutId, ...next },
        notice: ui(`Défilement de « ${layoutId} » : ${next.x}, ${next.y}.`, `Scroll of "${layoutId}": ${next.x}, ${next.y}.`),
      }
    }
    case 'view': {
      if (!context.knownViewIds.has(action.viewId)) {
        return inert(
          ui(
            `La vue « ${action.viewId} » n'est déclarée nulle part — l'onglet reste sans effet en jeu.`,
            `The view "${action.viewId}" is declared nowhere — the tab has no effect in game.`,
          ),
        )
      }
      return {
        effect: { kind: 'setView', viewId: action.viewId },
        notice: ui(`Vue « ${action.viewId} ».`, `View "${action.viewId}".`),
      }
    }
    case 'open': {
      const aliased = context.menuAliases?.[action.target]
      const entryId = context.openableMenuIds.has(action.target) ? action.target : aliased
      if (!entryId || !context.openableMenuIds.has(entryId)) {
        return inert(
          ui(
            `« ${action.target} » n'est pas un menu que l'éditeur connaît : c'est une entrée d'une ` +
              'autre extension, ou un id qui ne résout pas (le moteur l’ignorerait aussi).',
            `"${action.target}" is not a menu the editor knows: it is an entry of another ` +
              'extension, or an id that does not resolve (the engine would ignore it too).',
          ),
        )
      }
      return {
        effect: { kind: 'openMenu', entryId },
        notice: entryId === action.target
          ? ui(`Ouverture de « ${action.target} ».`, `Opening "${action.target}".`)
          : ui(`Ouverture de « ${entryId} », via l'entrée « ${action.target} ».`, `Opening "${entryId}", via the entry "${action.target}".`),
      }
    }
    case 'back': {
      if (context.stackDepth < 1) return inert(ui('Retour arrière : aucun écran derrière celui-ci.', 'Back: no screen behind this one.'))
      return { effect: { kind: 'popMenu', depth: 1 }, notice: ui('Retour à l’écran précédent.', 'Back to the previous screen.') }
    }
    case 'home': {
      if (context.stackDepth < 1) return inert(ui('Écran d’entrée : vous y êtes déjà.', 'Entry screen: you are already there.'))
      return {
        effect: { kind: 'popMenu', depth: context.stackDepth },
        notice: ui('Retour à l’écran d’entrée.', 'Back to the entry screen.'),
      }
    }
    case 'close':
      return inert(ui('Ce bouton ferme le menu.', 'This button closes the menu.'))
    case 'refresh':
      return inert(ui('Ce bouton redessine le menu sans rien changer à l’écran.', 'This button redraws the menu without changing anything on screen.'))
  }
}

/** Aucune surface connue : le défilement n'est borné que par zéro. */
const UNBOUNDED = { virtualWidth: null, virtualHeight: null } as const

/** Fenêtre inconnue : un cran de page ne peut valoir plus qu'un cran de case. */
const SINGLE_CELL_STEP: ScrollViewport = { width: 1, height: 1 }

function inert(notice: string): NavResolution {
  return { effect: { kind: 'none' }, notice }
}

function clamp(value: number, min: number, max: number): number {
  return Math.min(Math.max(value, min), Math.max(min, max))
}

/** Commandes littérales qu'un clic gauche exécute, listes `interactionList` et `interactions` réunies. */
function clickCommands(item: PoolItem): string[] {
  const lists = [item.interactionList, item.interactions]
  const commands: string[] = []
  for (const list of lists) {
    if (!Array.isArray(list)) continue
    for (const raw of list) {
      if (typeof raw !== 'object' || raw === null) continue
      const interaction = raw as { type?: unknown; commands?: unknown }
      const type = typeof interaction.type === 'string' ? interaction.type : 'LEFT_CLICK'
      if (type !== 'LEFT_CLICK') continue
      if (!Array.isArray(interaction.commands)) continue
      // Un `Var<String>` dynamique se sérialise en objet : sa valeur n'existe qu'en jeu.
      for (const command of interaction.commands) if (typeof command === 'string') commands.push(command)
    }
  }
  return commands
}

function changesScreen(command: string): boolean {
  const trimmed = command.trim()
  return SCREEN_CHANGING.some((prefix) => trimmed.startsWith(prefix))
}

function intOr(raw: string | undefined, fallback: number): number {
  const parsed = Number(raw)
  return Number.isInteger(parsed) ? parsed : fallback
}
