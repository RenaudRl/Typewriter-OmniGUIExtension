/**
 * Traduction entre le document édité et l'entrée de staging Typewriter.
 *
 * L'entrée brute est la base **sans perte** : tout champ d'extension que l'éditeur ne connaît pas
 * doit survivre à un aller-retour. Seuls les champs listés ici sont possédés par les panneaux typés,
 * et eux seuls peuvent être réécrits — vider un contrôle doit retirer le champ, pas ressusciter sa
 * valeur précédente.
 *
 * Ces fonctions sont pures : elles se testent sans store, sans réseau et sans navigateur.
 */

import { serializePool, parsePool } from '../model/pool'
import { diffField, type PatchOp } from '../model/jsonPatch'
import type { GuiMenuInfo } from '../protocol/messages'

/**
 * Champs que l'éditeur possède et réécrit à chaque sauvegarde.
 *
 * Tout le reste passe au travers inchangé, et un écart sur ces autres champs devient un patch
 * ciblé — c'est ce qui permet d'éditer une entrée dont l'éditeur ne connaît qu'une partie.
 */
export const MANAGED_ENTRY_FIELDS: ReadonlySet<string> = new Set([
  'id', 'name', 'type', 'containerType', '_visual_layers', 'layoutPool',
  '_gui_states', 'mainLayoutId', '_compiled_font_providers', '_compiled_viewports',
  'guiType', 'size', 'autoRefreshTicks', 'baseMenuId',
])

/**
 * Où en est le chargement des états (`_gui_states`) d'un menu. Seul `loaded` autorise à écrire le champ :
 * `pending` et `failed` ignorent ce que le serveur porte, y écrire effacerait ses états.
 */
export type StatesLoadStatus = 'pending' | 'loaded' | 'failed'

/** Forme minimale du document dont dépend la sérialisation — le store en porte davantage. */
export interface SerializableDoc {
  rawEntry: Record<string, unknown>
  layers: unknown[]
  pool: Parameters<typeof serializePool>[0]
  states: Record<string, unknown>
  statesStatus: StatesLoadStatus
  mainLayoutId: string | null
  settings: {
    containerType: string | null
    guiType: string | null
    size: string | null
    autoRefreshTicks: number | null
    baseMenuId: string | null
  }
}

/**
 * Reconstruit l'entrée de staging à partir du document édité.
 *
 * `entryId` redevient `id` et `layers` redevient `_visual_layers` : ce sont les noms du format de
 * staging, que l'éditeur renomme pour son propre usage.
 */
export function buildMenuData(menu: GuiMenuInfo, doc: SerializableDoc): Record<string, unknown> {
  const mainLayoutId = doc.mainLayoutId ?? menu.mainLayoutId
  const settings = doc.settings
  const result = cloneJsonRecord(doc.rawEntry)
  const isOpenGui = menu.type === 'open_gui' || menu.type.endsWith(':open_gui')
  const hasVisualLayers = isOpenGui || '_visual_layers' in result || doc.layers.length > 0
  for (const field of [
    'containerType', 'guiType', 'size', 'autoRefreshTicks', 'baseMenuId',
    '_visual_layers', 'layoutPool', '_gui_states', 'mainLayoutId',
  ]) delete result[field]

  Object.assign(result, {
    id: menu.entryId,
    name: menu.name,
    type: menu.type,
    layoutPool: serializePool(doc.pool),
  })
  if (isOpenGui || 'containerType' in result || settings.containerType !== null) {
    result.containerType = settings.containerType ?? menu.containerType
  }
  if (hasVisualLayers) result._visual_layers = doc.layers
  if (doc.statesStatus === 'loaded' && Object.keys(doc.states).length > 0) result._gui_states = doc.states
  if (mainLayoutId !== undefined && mainLayoutId !== null) result.mainLayoutId = mainLayoutId
  // Un titre édité par le panneau piloté par schéma fait foi ; la valeur de la liste des menus
  // n'est qu'un repli pour les charges partielles et ne doit pas écraser une édition.
  if (!('title' in result) && menu.title !== undefined) result.title = menu.title
  if (settings.guiType) result.guiType = settings.guiType
  if (settings.size) result.size = settings.size
  if (settings.autoRefreshTicks != null) result.autoRefreshTicks = settings.autoRefreshTicks
  if (settings.baseMenuId) result.baseMenuId = settings.baseMenuId
  return result
}

/** Patch JSON des seuls champs que l'éditeur ne possède pas — le reste est réécrit en entier. */
export function diffUnmanagedEntryFields(
  before: Record<string, unknown>,
  after: Record<string, unknown>,
): PatchOp[] {
  const keys = new Set([...Object.keys(before), ...Object.keys(after)])
  const operations: PatchOp[] = []
  for (const key of keys) {
    if (MANAGED_ENTRY_FIELDS.has(key)) continue
    if (!(key in after)) {
      if (key in before) operations.push({ op: 'remove', path: `/${escapePatchToken(key)}` })
      continue
    }
    if (!(key in before)) operations.push({ op: 'add', path: `/${escapePatchToken(key)}`, value: after[key] })
    else operations.push(...diffField(key, before[key], after[key]))
  }
  return operations
}

/** Échappement RFC 6901 : `~` et `/` ont un sens dans un chemin de patch JSON. */
export function escapePatchToken(token: string): string {
  return token.replace(/~/g, '~0').replace(/\//g, '~1')
}

/**
 * Associe chaque layout hérité à l'entrée qui le déclare.
 *
 * Les templates arrivent du plus proche au plus lointain ; le premier qui déclare un id l'emporte,
 * comme au runtime. C'est cette entrée qu'il faut ouvrir pour modifier le slot.
 */
export function ownersOf(templates: { entryId: string; layoutPool: unknown }[]): Record<string, string> {
  const owners: Record<string, string> = {}
  for (const template of templates) {
    for (const element of parsePool(template.layoutPool)) {
      const id = element.value.id
      if (typeof id === 'string' && id && !(id in owners)) owners[id] = template.entryId
    }
  }
  return owners
}

/** Clone JSON-shaped data without dropping extension fields or undefined array members. */
export function cloneJsonRecord(value: Record<string, unknown>): Record<string, unknown> {
  return JSON.parse(JSON.stringify(value)) as Record<string, unknown>
}

export function cloneJsonValue<T>(value: T): T {
  return JSON.parse(JSON.stringify(value)) as T
}
