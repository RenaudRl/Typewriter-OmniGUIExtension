import type { MenuView } from './menuViews'

/**
 * Jetons `{breadcrumb}`, `{view}` et `{root}` du titre, résolus comme
 * `MenuViewSupport.resolve` les résout en jeu.
 *
 * L'aperçu mettait en page le littéral `{breadcrumb}` — 70 px de large — là où le joueur lit un fil
 * d'Ariane de 0 à 216 px. Sur un titre centré, tout menu du châssis était donc centré au mauvais
 * endroit.
 */

/** Séparateur de `MenuViewSupport.DEFAULT_BREADCRUMB_SEPARATOR`. */
export const DEFAULT_BREADCRUMB_SEPARATOR = '<#B76BFF> ▸ </#B76BFF>'

function label(view: MenuView): string {
  return view.name.trim() || view.id
}

/**
 * Chaîne de la vue racine jusqu'à [activeId] incluse.
 *
 * L'ensemble des visités arrête un `parentId` cyclique au lieu de boucler, comme côté moteur.
 */
export function viewAncestry(activeId: string | null | undefined, views: MenuView[]): MenuView[] {
  if (!activeId) return []
  const byId = new Map(views.map((view) => [view.id, view]))
  const chain: MenuView[] = []
  const seen = new Set<string>()
  let current = byId.get(activeId)
  while (current && !seen.has(current.id)) {
    seen.add(current.id)
    chain.push(current)
    current = current.parentId ? byId.get(current.parentId) : undefined
  }
  return chain.reverse()
}

export interface TitleTokenContext {
  activeViewId?: string | null
  views: MenuView[]
  separator?: string
}

/** Remplace les trois jetons du titre. Une chaîne vide donne un jeton vide, pas le littéral. */
export function resolveTitleTokens(title: string, context: TitleTokenContext): string {
  if (!title.includes('{')) return title
  const chain = viewAncestry(context.activeViewId, context.views)
  const separator = context.separator ?? DEFAULT_BREADCRUMB_SEPARATOR
  const trail = chain.map(label).join(separator)
  const active = chain.length > 0 ? label(chain[chain.length - 1]) : ''
  const root = chain.length > 0 ? label(chain[0]) : ''
  return title.replace('{breadcrumb}', trail).replace('{view}', active).replace('{root}', root)
}

/**
 * Titre effectif de l'écran affiché : celui de la vue active s'il est renseigné, sinon celui du
 * menu — puis les jetons résolus. `MenuViewSupport.resolve` procède dans cet ordre, et l'inverser
 * ferait afficher le titre du menu sur une vue qui déclare le sien.
 */
export function viewTitle(baseTitle: string, context: TitleTokenContext): string {
  return resolveTitleTokens(ownViewTitle(context) ?? baseTitle, context)
}

/**
 * Vrai quand l'écran affiché a SON titre : en jeu, c'est alors lui seul qui est dessiné, le titre
 * du menu (et les calques qu'il compile) n'existe plus à l'écran.
 */
export function viewOwnsTitle(context: TitleTokenContext): boolean {
  return ownViewTitle(context) !== null
}

function ownViewTitle(context: TitleTokenContext): string | null {
  const chain = viewAncestry(context.activeViewId, context.views)
  const own = chain.length > 0 ? chain[chain.length - 1].title?.trim() : undefined
  return own ? own : null
}

/** Séparateur déclaré par l'entrée, ou celui du moteur. */
export function readBreadcrumbSeparator(rawEntry: Record<string, unknown> | undefined): string {
  const declared = rawEntry?.breadcrumbSeparator
  return typeof declared === 'string' && declared.length > 0 ? declared : DEFAULT_BREADCRUMB_SEPARATOR
}
