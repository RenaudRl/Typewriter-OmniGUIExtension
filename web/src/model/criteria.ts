/**
 * Visibilité d'un slot pour le joueur de test.
 *
 * En jeu, `OpenGuiActionEntry` retire purement et simplement un slot dont les `criteria` ne sont pas
 * remplis ou dont la `viewPermission` manque — il n'est pas grisé, il n'existe pas. L'aperçu les
 * montrait tous, ce qui donne un menu plein là où le joueur en voit trois cases.
 *
 * Le joueur de test fournit les faits et les permissions ; cette fonction est pure et se teste sans
 * serveur.
 */

import { ui } from '../net/text'

export interface TestPlayer {
  facts: Readonly<Record<string, number>>
  permissions: readonly string[]
}

export type SlotVisibility =
  | { visible: true }
  | { visible: false; reason: string }

/** Opérateurs de comparaison d'un `Criteria`, tels qu'ils sont sérialisés dans une page. */
const COMPARATORS: Record<string, (actual: number, expected: number) => boolean> = {
  '==': (actual, expected) => actual === expected,
  '=': (actual, expected) => actual === expected,
  '!=': (actual, expected) => actual !== expected,
  '<': (actual, expected) => actual < expected,
  '<=': (actual, expected) => actual <= expected,
  '>': (actual, expected) => actual > expected,
  '>=': (actual, expected) => actual >= expected,
}

/**
 * Décide si le joueur de test verrait ce slot, et dit pourquoi non le cas échéant.
 *
 * Un fait absent vaut **zéro**, comme le moteur : un fait jamais posé n'est pas une erreur, c'est un
 * compteur à zéro. Un opérateur inconnu laisse le slot visible plutôt que de le faire disparaître
 * sur une lecture que l'éditeur ne comprend pas.
 */
export function slotVisibility(
  item: { criteria?: unknown; viewPermission?: unknown },
  player: TestPlayer,
): SlotVisibility {
  const permission = typeof item.viewPermission === 'string' ? item.viewPermission : ''
  if (permission && !player.permissions.includes(permission)) {
    return { visible: false, reason: ui(`permission « ${permission} » absente`, `permission "${permission}" missing`) }
  }

  if (!Array.isArray(item.criteria)) return { visible: true }
  for (const raw of item.criteria) {
    if (typeof raw !== 'object' || raw === null) continue
    const criterion = raw as { fact?: unknown; operator?: unknown; value?: unknown }
    const fact = typeof criterion.fact === 'string' ? criterion.fact : ''
    if (!fact) continue
    const comparator = COMPARATORS[String(criterion.operator ?? '==')]
    if (!comparator) continue
    const expected = typeof criterion.value === 'number' ? criterion.value : 0
    const actual = player.facts[fact] ?? 0
    if (!comparator(actual, expected)) {
      return {
        visible: false,
        reason: ui(
          `${fact} = ${actual}, attendu ${criterion.operator ?? '=='} ${expected}`,
          `${fact} = ${actual}, expected ${criterion.operator ?? '=='} ${expected}`,
        ),
      }
    }
  }
  return { visible: true }
}

/** Faits et permissions dont dépend un slot — ce que le panneau joueur doit proposer de régler. */
export function conditionsOf(item: { criteria?: unknown; viewPermission?: unknown }): {
  facts: string[]
  permissions: string[]
} {
  const facts: string[] = []
  if (Array.isArray(item.criteria)) {
    for (const raw of item.criteria) {
      if (typeof raw !== 'object' || raw === null) continue
      const fact = (raw as { fact?: unknown }).fact
      if (typeof fact === 'string' && fact && !facts.includes(fact)) facts.push(fact)
    }
  }
  const permission = typeof item.viewPermission === 'string' ? item.viewPermission : ''
  return { facts, permissions: permission ? [permission] : [] }
}
