import { z } from 'zod'

/**
 * Front-side model of the runtime `layoutPool` (unified model — the editor
 * edits the REAL layouts, no ghost copy).
 *
 * Pool elements use Typewriter's algebraic encoding `{case, value}` (legacy
 * array form `["simple", {...}]` is normalized on parse). Values are kept as
 * passthrough records: complex fields (Var serializations, criteria, refs…)
 * must round-trip untouched; the editor only types what it edits.
 */

export const POOL_CASES = [
  'simple',
  'flex',
  'paginated',
  'scrollable',
  'frame',
  'composite',
  'book',
  'merchant',
  'storage',
  'leaderboard',
] as const

export type PoolCase = (typeof POOL_CASES)[number]

/**
 * Cas du pool tel qu'il arrive du serveur.
 *
 * Un `case` que l'éditeur ne connaît pas n'est **pas** une donnée malformée : c'est une extension
 * plus récente que lui. Le type reste ouvert pour que l'élément traverse l'éditeur intact.
 */
export type PoolCaseName = PoolCase | (string & {})

/** Directions reconnues, dans l'ordre de `SlotRepetition.DIRECTIONS` côté serveur. */
export const DIRECTIONS = ['right', 'left', 'down', 'up'] as const

/** Fields the editor reads/writes on a GuiItemData; everything else passes through. */
export interface PoolItem {
  editorId?: string
  x?: number
  y?: number
  count?: number
  direction?: 'right' | 'left' | 'down' | 'up'
  gap?: number
  repeatY?: number
  buttonType?: string
  buttonPrefix?: string
  viewPermission?: string
  clickPermission?: string
  criteria?: unknown[]
  [key: string]: unknown
}

/** A layout value; `id` is the FUNCTIONAL id (pool references), `editorId` the stable editor id. */
export interface PoolValue {
  id?: string
  editorId?: string
  items?: PoolItem[]
  [key: string]: unknown
}

export interface PoolElement {
  case: PoolCase
  value: PoolValue
}

/**
 * Un `case` reste une chaîne libre, volontairement.
 *
 * La validation par `z.enum(POOL_CASES)` écartait tout layout d'un cas inconnu de l'éditeur, et
 * `serializePool` réécrivait ensuite le pool sans lui : **enregistrer supprimait le layout**, avec
 * pour seule trace un `console.warn`. Un cas inconnu n'est pas une donnée malformée, c'est une
 * extension plus récente que l'éditeur — elle doit traverser intacte.
 */
const PoolElementSchema = z.object({
  case: z.string().min(1),
  value: z.record(z.unknown()),
})

/** Parses the raw layoutPool array, normalizing legacy tuples and dropping malformed elements. */
export function parsePool(raw: unknown): PoolElement[] {
  if (!Array.isArray(raw)) return []
  const result: PoolElement[] = []
  for (const element of raw) {
    const normalized = Array.isArray(element)
      ? { case: element[0], value: element[1] ?? {} }
      : element
    const parsed = PoolElementSchema.safeParse(normalized)
    if (parsed.success) {
      result.push({ case: parsed.data.case as PoolCase, value: parsed.data.value as PoolValue })
    } else {
      console.warn('[pool] Dropped malformed layoutPool element:', parsed.error.issues[0]?.message, element)
    }
  }
  return result
}

/** Vrai quand l'éditeur sait dessiner et éditer ce cas ; un cas inconnu se contente de survivre. */
export function isKnownPoolCase(caseName: string): caseName is PoolCase {
  return (POOL_CASES as readonly string[]).includes(caseName)
}

/** Serializes back to the staging format ({case, value} objects). */
export function serializePool(pool: PoolElement[]): unknown[] {
  return pool.map((element) => ({ case: element.case, value: element.value }))
}

/** Child arrays/objects of a layout value that carry their own editorId. */
const CHILD_ARRAY_FIELDS = ['items', 'frames', 'slots', 'trades', 'buttons', 'navigationButtons'] as const

/**
 * Returns a pool where every layout and child element has an editorId,
 * without mutating the input. Server-side migration persists ids; this covers
 * elements created before migration ran (ids stay stable for the session and
 * are persisted on the next save).
 */
export function ensureEditorIds(pool: PoolElement[]): PoolElement[] {
  return pool.map((element) => {
    let value = element.value
    if (!value.editorId) value = { ...value, editorId: crypto.randomUUID() }

    for (const field of CHILD_ARRAY_FIELDS) {
      const children = value[field]
      if (!Array.isArray(children)) continue
      if (children.every((child) => typeof child !== 'object' || child === null || (child as PoolItem).editorId)) continue
      value = {
        ...value,
        [field]: children.map((child) =>
          typeof child === 'object' && child !== null && !(child as PoolItem).editorId
            ? { ...(child as PoolItem), editorId: crypto.randomUUID() }
            : child,
        ),
      }
    }
    return value === element.value ? element : { ...element, value }
  })
}

/**
 * Expanded grid positions of an item — mirrors GuiSlotBuilder's repetition
 * rules exactly (single source of truth is the Kotlin builder; keep in sync).
 */
export function expandItemPositions(item: PoolItem): Array<{ x: number; y: number }> {
  const x = item.x ?? 0
  const y = item.y ?? 0
  // Une direction inconnue vaut « pas de répétition », comme SlotRepetition.expand côté serveur.
  // Sans ce garde, le `switch` ci-dessous ne produisait aucune position et le slot disparaissait de
  // l'éditeur alors que le runtime continuait de le dessiner.
  if (!item.direction || !DIRECTIONS.includes(item.direction)) return [{ x, y }]
  const count = Math.max(1, item.count ?? 1)
  // `gap` est un PAS, ramené à 1 minimum comme `SlotRepetition.expand` côté serveur : l'éditeur
  // sérialise un champ non renseigné en 0, et un pas de 0 empilait toutes les copies sur
  // l'origine — un chevauchement affiché ici que le serveur ne dessine pas.
  const gap = Math.max(1, item.gap ?? 1)
  const repeatY = Math.max(1, item.repeatY ?? 1)
  const positions: Array<{ x: number; y: number }> = []
  for (let ry = 0; ry < repeatY; ry++) {
    for (let rc = 0; rc < count; rc++) {
      switch (item.direction) {
        case 'right':
          positions.push({ x: x + rc * gap, y: y + ry * gap })
          break
        case 'left':
          positions.push({ x: x - rc * gap, y: y + ry * gap })
          break
        case 'down':
          positions.push({ x: x + ry * gap, y: y + rc * gap })
          break
        case 'up':
          positions.push({ x: x + ry * gap, y: y - rc * gap })
          break
      }
    }
  }
  return positions
}

/**
 * A marker carrying an explicit `#index` is already a single runtime slot.
 * Repeating it would render the same dynamic element several times. The
 * runtime's marker indexer expects the unindexed base on repeated items, so
 * strip the explicit index before a repetition can be persisted.
 */
export function normalizeRepeatedButtonType(item: PoolItem): PoolItem {
  if (expandItemPositions(item).length <= 1 || typeof item.buttonType !== 'string') return item
  const hash = item.buttonType.lastIndexOf('#')
  if (hash < 0 || !/^\d+$/.test(item.buttonType.slice(hash + 1))) return item
  return { ...item, buttonType: item.buttonType.slice(0, hash) }
}

/**
 * Les identifiants de cadre déclarés par les layouts `frame` du pool, sans doublon.
 *
 * Une vue associe un layout à un cadre **par son identifiant** : hors de cette liste, la clé ne
 * désigne rien et la vue laisse le cadre vide, sans erreur.
 */
export function frameIds(pool: PoolElement[]): string[] {
  const ids = new Set<string>()
  for (const element of pool) {
    if (element.case !== 'frame') continue
    const frames = Array.isArray(element.value.frames) ? element.value.frames : []
    for (const frame of frames) {
      if (typeof frame !== 'object' || frame === null) continue
      const id = (frame as Record<string, unknown>).id
      if (typeof id === 'string' && id) ids.add(id)
    }
  }
  return [...ids]
}

/** Finds a layout by functional id. */
export function findLayout(pool: PoolElement[], id: string): PoolElement | null {
  return pool.find((element) => element.value.id === id) ?? null
}
