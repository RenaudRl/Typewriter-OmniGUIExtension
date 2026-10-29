import { expandItemPositions, type PoolCase, type PoolElement, type PoolItem, type PoolValue } from './pool'

/**
 * Immutable editing operations on the layoutPool (unified model).
 * All operations return a NEW pool array; unknown fields pass through.
 */

/** Finds a layout by its editorId. */
export function findLayoutByEditorId(pool: PoolElement[], editorId: string): PoolElement | null {
  return pool.find((element) => element.value.editorId === editorId) ?? null
}

/** Finds an item (and its owning layout) by the item's editorId. */
export function findItemByEditorId(
  pool: PoolElement[],
): Map<string, { layout: PoolElement; item: PoolItem; field: string; index: number }> {
  const index = new Map<string, { layout: PoolElement; item: PoolItem; field: string; index: number }>()
  for (const element of pool) {
    for (const field of ['items', 'frames', 'slots', 'trades', 'buttons'] as const) {
      const children = element.value[field]
      if (!Array.isArray(children)) continue
      children.forEach((child, childIndex) => {
        if (typeof child === 'object' && child !== null) {
          const item = child as PoolItem
          if (item.editorId) {
            index.set(item.editorId, { layout: element, item, field, index: childIndex })
          }
        }
      })
    }
  }
  return index
}

/** Replaces the layout with [editorId] via [update]; returns a new pool. */
export function updateLayout(
  pool: PoolElement[],
  editorId: string,
  update: (value: PoolValue) => PoolValue,
): PoolElement[] {
  return pool.map((element) =>
    element.value.editorId === editorId ? { ...element, value: update(element.value) } : element,
  )
}

/** Updates a single item (matched by editorId) inside whichever layout owns it. */
export function updateItem(
  pool: PoolElement[],
  itemEditorId: string,
  update: (item: PoolItem) => PoolItem,
): PoolElement[] {
  return pool.map((element) => {
    let value = element.value
    for (const field of ['items', 'frames', 'slots', 'trades', 'buttons'] as const) {
      const children = value[field]
      if (!Array.isArray(children)) continue
      const index = children.findIndex(
        (child) =>
          typeof child === 'object' && child !== null && (child as PoolItem).editorId === itemEditorId,
      )
      if (index < 0) continue
      const updated = [...children]
      updated[index] = update(children[index] as PoolItem)
      value = { ...value, [field]: updated }
    }
    return value === element.value ? element : { ...element, value }
  })
}

/** Removes an item by editorId from whichever layout owns it. */
export function removeItem(pool: PoolElement[], itemEditorId: string): PoolElement[] {
  return pool.map((element) => {
    let value = element.value
    for (const field of ['items', 'frames', 'slots', 'trades', 'buttons'] as const) {
      const children = value[field]
      if (!Array.isArray(children)) continue
      const filtered = children.filter(
        (child) =>
          !(typeof child === 'object' && child !== null && (child as PoolItem).editorId === itemEditorId),
      )
      if (filtered.length !== children.length) value = { ...value, [field]: filtered }
    }
    return value === element.value ? element : { ...element, value }
  })
}

/** Appends a new item to a layout's items array. */
export function addItemToLayout(
  pool: PoolElement[],
  layoutEditorId: string,
  item: PoolItem,
): PoolElement[] {
  return updateLayout(pool, layoutEditorId, (value) => ({
    ...value,
    items: [...(Array.isArray(value.items) ? value.items : []), item],
  }))
}

/**
 * True when another layout of [pool] already carries the functional id [id] (blank ids never
 * count). [exceptId] is the layout being renamed. Mirror of `layout.id.duplicate` on the server:
 * a second layout with the same id would silently replace the first at runtime.
 */
export function layoutIdTaken(pool: PoolElement[], id: string, exceptId?: string): boolean {
  const wanted = id.trim()
  if (!wanted || wanted === exceptId) return false
  return pool.some((element) => element.value.id === wanted)
}

/** [candidate], or `candidate_2`, `candidate_3`… — the first id no layout of [taken] carries. */
export function uniqueLayoutId(taken: ReadonlySet<string>, candidate: string): string {
  if (!taken.has(candidate)) return candidate
  let suffix = 2
  while (taken.has(`${candidate}_${suffix}`)) suffix++
  return `${candidate}_${suffix}`
}

/** Creates a new empty layout element of the given case. */
export function newLayout(caseName: PoolCase, id: string): PoolElement {
  const base: PoolValue = { id, editorId: crypto.randomUUID() }
  switch (caseName) {
    case 'simple':
    case 'flex':
      return { case: caseName, value: { ...base, items: [] } }
    case 'paginated':
      return { case: caseName, value: { ...base, itemsPerPage: 45, slots: [], items: [] } }
    case 'scrollable':
      return { case: caseName, value: { ...base, buttons: [] } }
    case 'frame':
      return { case: caseName, value: { ...base, frames: [] } }
    case 'composite':
      return { case: caseName, value: { ...base, children: [] } }
    case 'book':
      return { case: caseName, value: { ...base, pages: [] } }
    case 'merchant':
      return { case: caseName, value: { ...base, trades: [] } }
    case 'storage':
      return { case: caseName, value: { ...base, slots: [] } }
    // Un classement se dessine à une position et une taille données, sans liste d'items : ce sont
    // les données du classement qui les fournissent à l'ouverture.
    case 'leaderboard':
      return { case: caseName, value: { ...base, x: 0, y: 0, width: 9, height: 1 } }
  }
}

/** Creates a new GuiItemData-shaped item at a grid position. */
export function newPoolItem(x: number, y: number): PoolItem {
  return { editorId: crypto.randomUUID(), x, y }
}

/**
 * First grid cell of [layout] not already taken by one of its items, scanning
 * row by row. Adding slots used to drop every one of them on the same cell,
 * so a second click silently produced a stack the validator then rejected for
 * collision. Falls back to (0, 0) when the layout is full.
 */
export function firstFreeCell(
  layout: PoolElement,
  width = 9,
  height = 6,
): { x: number; y: number } {
  const taken = new Set<string>()
  const items = Array.isArray(layout.value.items) ? (layout.value.items as PoolItem[]) : []
  for (const item of items) {
    for (const position of expandItemPositions(item)) {
      taken.add(`${position.x},${position.y}`)
    }
  }
  for (let y = 0; y < height; y++) {
    for (let x = 0; x < width; x++) {
      if (!taken.has(`${x},${y}`)) return { x, y }
    }
  }
  return { x: 0, y: 0 }
}

/** Removes a layout by editorId (references become dangling — validation flags them). */
export function removeLayout(pool: PoolElement[], editorId: string): PoolElement[] {
  return pool.filter((element) => element.value.editorId !== editorId)
}

/**
 * Renames a layout's FUNCTIONAL id and propagates every reference:
 * mainLayoutId is handled by the caller; this covers scrollable.innerId,
 * composite.children[] and frames[].layoutId.
 */
export function renameLayoutId(pool: PoolElement[], oldId: string, newId: string): PoolElement[] {
  return pool.map((element) => {
    let value = element.value
    if (value.id === oldId) value = { ...value, id: newId }

    if (typeof value.innerId === 'string' && value.innerId === oldId) {
      value = { ...value, innerId: newId }
    }
    if (Array.isArray(value.children) && value.children.includes(oldId)) {
      value = {
        ...value,
        children: (value.children as unknown[]).map((child) => (child === oldId ? newId : child)),
      }
    }
    if (Array.isArray(value.frames)) {
      const frames = value.frames as Array<Record<string, unknown>>
      if (frames.some((frame) => frame.layoutId === oldId)) {
        value = {
          ...value,
          frames: frames.map((frame) => (frame.layoutId === oldId ? { ...frame, layoutId: newId } : frame)),
        }
      }
    }
    return value === element.value ? element : { ...element, value }
  })
}
