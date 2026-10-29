import { parsePool } from './pool'

/**
 * Nombre d'emplacements que porte le menu : les items de chaque layout de son propre `layoutPool`.
 *
 * `entry.layers` ne compte que les calques décoratifs de titre (0 pour presque tous les menus) : ce
 * n'est pas ce que l'auteur cherche dans la liste. Un item à répétition (`count`) vaut un emplacement
 * de la liste, pas ses répétitions ; les slots hérités d'un template ne sont pas dans cette liste.
 */
export function menuSlotCount(layoutPool: unknown): number {
  return parsePool(layoutPool).reduce(
    (sum, element) => sum + (Array.isArray(element.value.items) ? element.value.items.length : 0),
    0,
  )
}
