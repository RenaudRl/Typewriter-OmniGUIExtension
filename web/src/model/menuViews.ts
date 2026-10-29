/**
 * Resolution of the `@view` frame placeholder, mirroring `MenuViewSupport`.
 *
 * A view is one addressable screen of a menu. A frame whose `layoutId` is `@view` picks its
 * layout from the active view, in this order:
 *
 * 1. `view.frames[frameId]`, when the pool holds that layout;
 * 2. `"${view.id}_${frameId}"`, when the pool holds that layout;
 * 3. the same two lookups walked up `parentId`, so a sub-view inherits its parent's chrome.
 *
 * A frame that resolves to nothing renders empty rather than disappearing — a silently dropped
 * content frame is the failure mode this whole placeholder exists to make visible.
 */

export const VIEW_FRAME_PLACEHOLDER = '@view'
export const VIEW_TAB_PREFIX = 'view:'

export interface MenuView {
  id: string
  name: string
  parentId: string | null
  /** Titre propre à la vue ; il prime sur celui du menu quand il est renseigné. */
  title: string | null
  frames: Record<string, string>
  /**
   * Vrai pour une vue-gabarit : le runtime en dérive une vue par élément (une catégorie, une
   * région, un sac…), avec un id préfixé. L'éditeur ne peut pas énumérer ces éléments — ce sont
   * d'autres entrées, résolues à l'ouverture — mais il doit montrer le gabarit, sans quoi le
   * cadre qu'il remplit passe pour un trou.
   */
  template: boolean
}

/**
 * Champs qui portent une vue-gabarit **hors** de `views[]`.
 *
 * Chaque menu à liste dynamique en déclare un (`CosmeticsMenuActionEntry.categoryView`,
 * `FastTravelMenuActionEntry.regionView`, …) et génère ses vues au runtime. Les ignorer faisait
 * passer pour cassés des menus qui fonctionnent.
 */
const TEMPLATE_VIEW_FIELDS = [
  'categoryView',
  'regionView',
  'sectionView',
  'bagView',
  'globalView',
  'professionView',
  'outfitView',
] as const

function readView(raw: unknown, fallbackId?: string): MenuView | null {
  if (typeof raw !== 'object' || raw === null) return null
  const source = raw as Record<string, unknown>
  const declared = typeof source.id === 'string' && source.id ? source.id : null
  // Un gabarit laisse son `id` vide : le runtime le remplit par élément. L'éditeur lui en donne un
  // stable, tiré du champ qui le porte, pour pouvoir le désigner dans le sélecteur.
  const id = declared ?? fallbackId
  if (!id) return null
  const frames: Record<string, string> = {}
  if (typeof source.frames === 'object' && source.frames !== null) {
    for (const [frameId, layoutId] of Object.entries(source.frames as Record<string, unknown>)) {
      if (typeof layoutId === 'string' && layoutId) frames[frameId] = layoutId
    }
  }
  return {
    id,
    name: typeof source.name === 'string' && source.name ? source.name : id,
    parentId: typeof source.parentId === 'string' && source.parentId ? source.parentId : null,
    title: typeof source.title === 'string' && source.title ? source.title : null,
    frames,
    template: declared === null,
  }
}

/**
 * Merged view list, in the order `MenuViewSupport.inherit` produces: ancestors first — farthest
 * ancestor first — then the menu's own. A redeclared id keeps the ancestor's **position** and takes
 * the menu's **value**, exactly like Kotlin's `associateBy` over a LinkedHashMap.
 *
 * The order is not cosmetic: it decides which view a menu opens on when no default resolves.
 *
 * @param sources ancestors first (farthest to nearest), the menu's own entry last.
 */
export function readViews(...sources: (Record<string, unknown> | undefined)[]): MenuView[] {
  const byId = new Map<string, MenuView>()
  for (const source of sources) {
    const raw = source?.views
    if (Array.isArray(raw)) {
      for (const entry of raw) {
        const view = readView(entry)
        if (view) byId.set(view.id, view)
      }
    }
    for (const field of TEMPLATE_VIEW_FIELDS) {
      const view = readView(source?.[field], field)
      // Un gabarit non renseigné arrive quand même, tous champs vides : il ne décrit aucun écran.
      if (view && (Object.keys(view.frames).length > 0 || view.parentId)) byId.set(view.id, view)
    }
  }
  return [...byId.values()]
}

/**
 * The default view id a menu carries: its own when it declares a non-blank one, else the nearest
 * ancestor's. An id that names no view is still returned — resolution falls back afterwards, as
 * the runtime does; substituting an ancestor's default here would open a different screen.
 *
 * @param sources the menu's own entry first, then its ancestors from nearest to farthest.
 */
export function declaredDefaultViewId(
  ...sources: (Record<string, unknown> | undefined)[]
): string | null {
  for (const source of sources) {
    const declared = source?.defaultViewId
    if (typeof declared === 'string' && declared.trim()) return declared
  }
  return null
}

/**
 * The screen the editor opens a menu on.
 *
 * Deliberately not the runtime default: a menu that overrides a shared shell's view is *about*
 * that view, and opening it on the shell's hub shows the author none of their own work. The view
 * picker states which screen is displayed, so this is a starting point, not a claim about runtime.
 */
export function authoringViewId(
  views: MenuView[],
  ownEntry: Record<string, unknown> | undefined,
  declaredDefault: string | null,
): string | null {
  const own = Array.isArray(ownEntry?.views) ? ownEntry.views : []
  for (const raw of own) {
    const view = readView(raw)
    if (view && views.some((candidate) => candidate.id === view.id)) return view.id
  }
  return activeView(views, declaredDefault, null)?.id ?? null
}

/**
 * Nom du gabarit qui remplira [frameId] une fois l'élément choisi, ou null.
 *
 * Sur le hub d'un menu à liste (les cosmétiques, le voyage rapide…), le cadre de contenu est
 * réellement vide : il se remplit quand le joueur clique une catégorie, via une vue dérivée du
 * gabarit. Distinguer ce vide-là d'un cadre mort évite d'alarmer sur un menu qui fonctionne.
 */
export function templateFillingFrame(
  views: MenuView[],
  activeViewId: string | null,
  frameId: string,
  poolIds: ReadonlySet<string>,
): string | null {
  if (!activeViewId) return null
  for (const view of views) {
    if (!view.template) continue
    if (!descendsFrom(views, view, activeViewId)) continue
    if (resolveViewFrameLayout(views, view.id, frameId, poolIds)) return view.name
  }
  return null
}

function descendsFrom(views: MenuView[], view: MenuView, ancestorId: string): boolean {
  const byId = new Map(views.map((candidate) => [candidate.id, candidate]))
  const visited = new Set<string>()
  let current: MenuView | undefined = view
  while (current && !visited.has(current.id)) {
    visited.add(current.id)
    if (current.parentId === ancestorId) return true
    current = current.parentId ? byId.get(current.parentId) : undefined
  }
  return false
}

/** The view the preview renders: the one asked for, else the declared default, else the first. */
export function activeView(
  views: MenuView[],
  requestedViewId: string | null,
  fallbackViewId: string | null,
): MenuView | null {
  for (const candidate of [requestedViewId, fallbackViewId, views[0]?.id ?? null]) {
    const found = candidate ? views.find((view) => view.id === candidate) : undefined
    if (found) return found
  }
  return null
}

/**
 * Layout a `@view` frame resolves to for [activeViewId], or null when nothing matches — the
 * frame then renders empty, as it does in game.
 *
 * Both lookups are gated on the pool actually holding the layout: without that gate the naming
 * convention always matches and the parent chain is never walked, so a sub-view loses the chrome
 * it inherits. The visited set makes a mis-authored `parentId` cycle end instead of looping.
 */
export function resolveViewFrameLayout(
  views: MenuView[],
  activeViewId: string | null,
  frameId: string,
  poolIds: ReadonlySet<string>,
): string | null {
  if (!activeViewId || !frameId) return null
  const byId = new Map(views.map((view) => [view.id, view]))
  const visited = new Set<string>()
  let current = byId.get(activeViewId)
  while (current && !visited.has(current.id)) {
    visited.add(current.id)
    const explicit = current.frames[frameId]
    if (explicit && poolIds.has(explicit)) return explicit
    const conventional = `${current.id}_${frameId}`
    if (poolIds.has(conventional)) return conventional
    current = current.parentId ? byId.get(current.parentId) : undefined
  }
  return null
}
