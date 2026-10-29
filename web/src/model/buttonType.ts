import type { PoolElement } from './pool'

/**
 * Stored form of a slot's `buttonType`: `BASE[:param][#index]`. The parameter carries an argument
 * ("DIMENSION:skills"); the index identifies one slot of a repeated series ("QUEST_SLOT#3"),
 * which is how scrolling lists address their cells.
 */
export interface ButtonTypeParts {
  base: string
  param: string
  /** null when the type carries no index marker. */
  index: number | null
}

/** Splits `BASE[:param][#index]` into its parts; unknown pieces come back empty. */
export function parseButtonType(raw: string | undefined): ButtonTypeParts {
  if (!raw) return { base: '', param: '', index: null }
  const hash = raw.lastIndexOf('#')
  const indexText = hash >= 0 ? raw.slice(hash + 1) : ''
  const parsedIndex = Number(indexText)
  // A trailing '#foo' that is not a number belongs to the base, not to an index.
  const isIndex = hash >= 0 && indexText !== '' && Number.isInteger(parsedIndex) && parsedIndex >= 0
  const head = isIndex ? raw.slice(0, hash) : raw
  const colon = head.indexOf(':')
  return {
    base: colon >= 0 ? head.slice(0, colon) : head,
    param: colon >= 0 ? head.slice(colon + 1) : '',
    index: isIndex ? parsedIndex : null,
  }
}

/** Inverse of [parseButtonType]; empty parts are omitted. */
export function formatButtonType(parts: ButtonTypeParts): string | undefined {
  if (!parts.base) return undefined
  const param = parts.param ? `:${parts.param}` : ''
  const index = parts.index === null ? '' : `#${parts.index}`
  return `${parts.base}${param}${index}`
}

/**
 * Smallest index not yet used by the series `prefix | BASE[:param]` anywhere in the menu's pool —
 * the key `SlotItemValidator` uses to refuse a duplicate (`slot.buttonType.index.duplicate`).
 * [exceptEditorId] is the slot being edited: its own current index does not count as taken.
 */
export function nextFreeSeriesIndex(
  pool: PoolElement[],
  prefix: string | undefined,
  parts: Pick<ButtonTypeParts, 'base' | 'param'>,
  exceptEditorId?: string,
): number {
  const head = formatButtonType({ ...parts, index: null })
  const taken = new Set<number>()
  const visit = (node: unknown): void => {
    if (Array.isArray(node)) return node.forEach(visit)
    if (typeof node !== 'object' || node === null) return
    const record = node as Record<string, unknown>
    if (typeof record.buttonType === 'string' && record.editorId !== exceptEditorId) {
      const other = parseButtonType(record.buttonType)
      const otherPrefix = typeof record.buttonPrefix === 'string' ? record.buttonPrefix : ''
      if (other.index !== null && otherPrefix === (prefix ?? '') &&
        formatButtonType({ ...other, index: null }) === head) {
        taken.add(other.index)
      }
    }
    Object.values(record).forEach(visit)
  }
  visit(pool)
  let index = 0
  while (taken.has(index)) index++
  return index
}
