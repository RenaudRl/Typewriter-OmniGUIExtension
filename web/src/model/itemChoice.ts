/**
 * Le choix d'un item de slot, quelle que soit la source qui le fournit (R4.4).
 *
 * Un `Var<Item>` connaît trois cas réels (`CustomItem`, `CatalogItemReference`, `SerializedItem`) :
 * - un item vanilla est un `custom_item` portant un composant `material` ;
 * - un item CraftEngine ou du catalogue BTC est un `btc_item` : le résolveur `btc` envoie un
 *   identifiant à espace de noms (`ns:id`) à CraftEngine, tout autre au catalogue BTC ;
 * - `serialized_item` est un item figé, lu mais jamais produit ici.
 *
 * Les cas `ce_item`, `nexo_item` et `mmo_item` n'existent pas côté serveur : les proposer faisait
 * écrire un item que la désérialisation refuse.
 */

import { isPublicProfile } from '../net/health'

export type ItemSource = 'vanilla' | 'craftengine' | 'catalog'

export interface ItemChoice {
  source: ItemSource
  id: string
}

export interface ItemPools {
  materials: readonly string[]
  craftEngineItems: readonly string[]
}

type Node = Record<string, unknown>

const isNode = (raw: unknown): raw is Node => typeof raw === 'object' && raw !== null && !Array.isArray(raw)

/** Matériaux que le serveur déclare items mais qu'un slot ne sait pas montrer. */
const INVISIBLE_MATERIALS = new Set(['AIR', 'CAVE_AIR', 'VOID_AIR'])

const isComponent = (raw: unknown, name: string): raw is Node => isNode(raw) && raw.case === name

/** Ce que l'item désigne, quand c'est une valeur fixe ; `null` s'il est dynamique ou vide. */
export function currentChoice(item: unknown): ItemChoice | null {
  if (!isNode(item) || !isNode(item.value)) return null
  const value = item.value
  switch (item.case) {
    case 'custom_item': {
      const components = Array.isArray(value.components) ? value.components : []
      const material = components.find((component) => isComponent(component, 'material'))
      const id = isNode(material) && isNode(material.value) ? material.value.material : undefined
      return typeof id === 'string' && id ? { source: 'vanilla', id: id.toUpperCase() } : null
    }
    case 'btc_item': {
      const id = value.itemId
      if (typeof id !== 'string' || !id) return null
      return { source: id.includes(':') ? 'craftengine' : 'catalog', id }
    }
    case 'serialized_item': {
      const id = value.material
      return typeof id === 'string' && id ? { source: 'vanilla', id: id.toUpperCase() } : null
    }
    default:
      return null
  }
}

/**
 * L'item après le choix, sans toucher à celui reçu.
 *
 * Un item vanilla garde ses autres composants (nom, lore, modèle…) : changer de matériau ne doit pas
 * effacer ce que l'auteur a déjà écrit.
 */
export function withChoice(item: unknown, choice: ItemChoice): Node {
  const id = choice.id.trim()
  if (choice.source !== 'vanilla') return { case: 'btc_item', value: { itemId: id } }

  const material = { case: 'material', value: { material: id } }
  const components = isNode(item) && item.case === 'custom_item' && isNode(item.value) && Array.isArray(item.value.components)
    ? item.value.components
    : []
  const index = components.findIndex((component) => isComponent(component, 'material'))
  const nextComponents = index >= 0
    ? components.map((component, at) => (at === index ? material : component))
    : [material, ...components]
  const rest = isNode(item) && item.case === 'custom_item' && isNode(item.value) ? item.value : {}
  return { case: 'custom_item', value: { ...rest, components: nextComponents } }
}

/** Les items dont l'identifiant contient la recherche, préfixes d'abord, dans la limite donnée. */
export function searchChoices(pools: ItemPools, query: string, limit: number): ItemChoice[] {
  const needle = query.trim().toLowerCase()
  const candidates: ItemChoice[] = [
    ...pools.materials.filter((id) => !INVISIBLE_MATERIALS.has(id)).map((id) => ({ source: 'vanilla' as const, id })),
    ...pools.craftEngineItems.map((id) => ({ source: 'craftengine' as const, id })),
  ]
  const rank = (choice: ItemChoice): number => {
    const haystack = choice.id.toLowerCase()
    const local = haystack.slice(haystack.indexOf(':') + 1)
    if (haystack.startsWith(needle) || local.startsWith(needle)) return 0
    return haystack.includes(needle) ? 1 : -1
  }
  const ranked = candidates
    .map((choice, order) => ({ choice, order, score: rank(choice) }))
    .filter((entry) => entry.score >= 0)
    .sort((a, b) => a.score - b.score || a.order - b.order)
  return ranked.slice(0, limit).map((entry) => entry.choice)
}

/**
 * Un identifiant du catalogue BTC n'a pas d'espace de noms : avec un `:`, le résolveur l'enverrait
 * à CraftEngine, qui ne le connaît pas.
 */
export function isCatalogId(raw: string): boolean {
  return /^[a-z0-9_-]+$/.test(raw.trim())
}

/** Vrai quand le blueprint (la forme d'un `Var`) décrit un `Item`. */
export function isItemVarShape(shape: unknown): boolean {
  // The public host has no `btc_item` (BTC catalogue): an Item there is `custom_item` and its siblings.
  const needsBtcItem = !isPublicProfile()
  return isNode(shape) && shape.kind === 'algebraic' && isNode(shape.cases)
    && 'custom_item' in shape.cases && (!needsBtcItem || 'btc_item' in shape.cases)
}

/** Cases of an algebraic value the public editor never offers: `btc_item` is a BTC-only concept. */
export function isHiddenCase(caseName: string): boolean {
  return isPublicProfile() && caseName === 'btc_item'
}
