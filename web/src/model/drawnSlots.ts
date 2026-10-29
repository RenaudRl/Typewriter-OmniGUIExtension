/**
 * Ce que le joueur voit réellement dessiné, une fois le moteur passé sur les slots produits.
 *
 * `MenuSlotResolution.drawnSlots` enchaîne deux réductions que l'aperçu ignorait : les boutons de
 * retour morts sont retirés quand rien n'est empilé derrière l'écran, puis un seul slot survit par
 * coordonnée. Sans elles, l'éditeur montre des flèches que le jeu n'affiche pas — et l'auteur
 * conçoit contre une image qui n'existe pas.
 */

import type { NavAction } from './navigation'
import type { PoolItem } from './pool'

/** Ce qu'il faut connaître d'un slot pour décider s'il est dessiné. */
export interface DrawnCandidate {
  x: number
  y: number
  /** Le slot transporte une identité ou un comportement — miroir de `SlotOverlay.isBearing`. */
  bearing: boolean
  /** Ce qu'un clic déplace ; sert à reconnaître un retour mort. */
  nav: NavAction | null
}

/**
 * Vrai quand [item] transporte quelque chose qu'un slot inerte ne saurait remplacer.
 *
 * Miroir de `SlotOverlay.isBearing`, restreint à ce que les données portent : le tag de bouton et
 * les listes d'interactions. Les états du runtime (`allowPickup`, `isGhost`, stockage) n'existent
 * pas dans le pool ; les traiter comme absents ne peut que garder un slot de plus, jamais en
 * effacer un que le jeu dessine.
 *
 * Ne couvre pas les flèches de défilement et de pagination : leur commande est fabriquée au rendu,
 * donc invisible ici. L'appelant, qui sait les reconnaître, ajoute leur nature porteuse.
 */
export function isBearingItem(item: PoolItem): boolean {
  const nonEmpty = (value: unknown) => Array.isArray(value) && value.length > 0
  return Boolean(item.buttonType) ||
    Boolean(item.buttonPrefix) ||
    nonEmpty(item.interactionList) ||
    nonEmpty(item.interactions) ||
    nonEmpty((item as Record<string, unknown>).triggers) ||
    nonEmpty((item as Record<string, unknown>).modifiers)
}

/**
 * Retire les retours qui ne mènent nulle part, comme `withoutDeadBackSlots`.
 *
 * `gui:back` et `gui:home` sur une pile vide ne font rien en silence ; plutôt que d'imposer une
 * rangée d'actions différente aux écrans d'entrée, le moteur ne dessine simplement pas le bouton.
 */
export function withoutDeadNavigation<T extends DrawnCandidate>(slots: T[], stackDepth: number): T[] {
  if (stackDepth > 0) return slots
  return slots.filter((slot) => slot.nav?.kind !== 'back' && slot.nav?.kind !== 'home')
}

/**
 * Un seul slot par coordonnée : le porteur gagne, et à nature égale le dernier déclaré.
 *
 * Miroir de `SlotOverlay.collapse`. C'est cette règle qui ne laisse qu'une flèche là où la bande
 * d'onglets en superpose deux avec le dernier onglet.
 */
export function collapseOverlaps<T extends DrawnCandidate>(slots: T[]): T[] {
  if (slots.length < 2) return slots
  const winners = new Map<string, T>()
  for (const slot of slots) {
    const key = `${slot.x},${slot.y}`
    const current = winners.get(key)
    if (!current || slot.bearing || !current.bearing) winners.set(key, slot)
  }
  return winners.size === slots.length ? slots : [...winners.values()]
}

/** Les deux réductions dans l'ordre du moteur. */
export function drawnSlots<T extends DrawnCandidate>(slots: T[], stackDepth: number): T[] {
  return collapseOverlaps(withoutDeadNavigation(slots, stackDepth))
}

/**
 * Coordonnées où plusieurs slots se superposent — ce que le mode édition doit signaler.
 *
 * En édition les slots restent tous présents : en cacher un le rendrait impossible à sélectionner,
 * et l'auteur ne pourrait plus défaire le recouvrement qu'on lui reproche.
 */
export function overlappedKeys(slots: DrawnCandidate[]): ReadonlySet<string> {
  const seen = new Set<string>()
  const overlapped = new Set<string>()
  for (const slot of slots) {
    const key = `${slot.x},${slot.y}`
    if (seen.has(key)) overlapped.add(key)
    else seen.add(key)
  }
  return overlapped
}
