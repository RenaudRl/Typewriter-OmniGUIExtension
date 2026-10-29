/**
 * Assistants de listes (R4.7) : ce qu'il faut plusieurs opérations pour monter à la main, en une.
 *
 * Un assistant ne rend que des structures qui MARCHENT en jeu : cellules et conteneur reliés,
 * boutons de navigation posés (le moteur n'en pose plus par défaut — `LayoutParser`), et la liste
 * rattachée à l'écran quand c'est sans ambiguïté ([mountLayout]). Tout est pur ; le store applique.
 */

import { ui } from '../net/text'
import { newLayout, uniqueLayoutId } from './poolOps'
import type { PoolElement } from './pool'

const COLUMNS = 9
/** Rangées de contenu au plus d'une liste paginée : la sixième porte ses boutons. */
const MAX_PAGINATED_ROWS = 5

/** Un item de flèche, sous la forme que `GuiItemData` charge (prouvée en jeu par `h-r3-features.ps1`). */
function arrow(x: number, y: number, name: string) {
  return {
    editorId: crypto.randomUUID(),
    x,
    y,
    item: { case: 'custom_item', value: { components: [{ case: 'material', value: { material: 'ARROW' } }] } },
    displayName: name,
  }
}

/**
 * Liste défilante verticale : cellules `<id>_items` sur 8 colonnes, conteneur `<id>` qui défile de
 * [rows] rangées, et un contrôle unique en colonne 9 (haut et bas sur la même case : clic gauche
 * descend, clic droit remonte).
 */
export function scrollableList(
  taken: ReadonlySet<string>,
  baseId: string,
  rows: number,
): { inner: PoolElement; wrapper: PoolElement } {
  const ids = new Set(taken)
  const innerId = uniqueLayoutId(ids, `${baseId}_items`)
  ids.add(innerId)
  const wrapperId = uniqueLayoutId(ids, baseId)
  const inner = newLayout('simple', innerId)
  const wrapper = newLayout('scrollable', wrapperId)
  wrapper.value = {
    ...wrapper.value,
    innerId,
    virtualWidth: COLUMNS - 1,
    virtualHeight: Math.max(1, rows),
    buttons: [
      { editorId: crypto.randomUUID(), direction: 'UP', item: arrow(COLUMNS - 1, 0, ui('Défiler', 'Scroll')) },
      { editorId: crypto.randomUUID(), direction: 'DOWN', item: arrow(COLUMNS - 1, 0, ui('Défiler', 'Scroll')) },
    ],
  }
  return { inner, wrapper }
}

/** Liste paginée : [rows] rangées de cases (5 au plus), « précédent » et « suivant » sur la rangée d'après. */
export function paginatedList(taken: ReadonlySet<string>, baseId: string, rows: number): PoolElement {
  const height = Math.min(Math.max(1, rows), MAX_PAGINATED_ROWS)
  const list = newLayout('paginated', uniqueLayoutId(taken, baseId))
  list.value = {
    ...list.value,
    itemsPerPage: height * COLUMNS,
    slots: Array.from({ length: height * COLUMNS }, (_, index) => index),
    navigationButtons: [
      { editorId: crypto.randomUUID(), role: 'PREVIOUS', item: arrow(0, height, ui('Précédent', 'Previous')) },
      { editorId: crypto.randomUUID(), role: 'NEXT', item: arrow(COLUMNS - 1, height, ui('Suivant', 'Next')) },
    ],
  }
  return list
}

/**
 * Rattache le layout [id] à l'écran : il devient principal s'il n'y en a pas, rejoint un principal
 * composite sinon. Sous tout autre principal le choix revient à l'auteur (`mounted: null`).
 */
export function mountLayout(
  pool: PoolElement[],
  mainLayoutId: string | null,
  id: string,
): { pool: PoolElement[]; mainLayoutId: string | null; mounted: 'main' | 'composite' | null } {
  if (!mainLayoutId) return { pool, mainLayoutId: id, mounted: 'main' }
  const main = pool.find((element) => element.value.id === mainLayoutId)
  if (main?.case !== 'composite') return { pool, mainLayoutId, mounted: null }
  const children = Array.isArray(main.value.children) ? main.value.children : []
  return {
    pool: pool.map((element) =>
      element === main ? { ...element, value: { ...element.value, children: [...children, id] } } : element,
    ),
    mainLayoutId,
    mounted: 'composite',
  }
}
