import type { GuiLayer } from './layers'

/**
 * Pure, immutable operations on the layer tree.
 * Every mutation returns a new tree; untouched branches keep their identity
 * so React re-renders stay cheap.
 */

export function findLayer(layers: GuiLayer[], id: string): GuiLayer | null {
  for (const layer of layers) {
    if (layer.id === id) return layer
    const found = findLayer(layer.children, id)
    if (found) return found
  }
  return null
}

export function findParentId(layers: GuiLayer[], id: string, parentId: string | null = null): string | null | undefined {
  for (const layer of layers) {
    if (layer.id === id) return parentId
    const found = findParentId(layer.children, id, layer.id)
    if (found !== undefined) return found
  }
  return undefined
}

/** Applies `updater` to the layer with `id`, anywhere in the tree. */
export function updateLayer(
  layers: GuiLayer[],
  id: string,
  updater: (layer: GuiLayer) => GuiLayer,
): GuiLayer[] {
  let changed = false
  const next = layers.map((layer) => {
    if (layer.id === id) {
      changed = true
      return updater(layer)
    }
    const children = updateLayer(layer.children, id, updater)
    if (children !== layer.children) {
      changed = true
      return { ...layer, children }
    }
    return layer
  })
  return changed ? next : layers
}

export function removeLayer(layers: GuiLayer[], id: string): GuiLayer[] {
  let changed = false
  const next: GuiLayer[] = []
  for (const layer of layers) {
    if (layer.id === id) {
      changed = true
      continue
    }
    const children = removeLayer(layer.children, id)
    if (children !== layer.children) {
      changed = true
      next.push({ ...layer, children })
    } else {
      next.push(layer)
    }
  }
  return changed ? next : layers
}

/**
 * Inserts a layer under `parentId` (null = root) at `index` (clamped;
 * null/undefined = append). Returns the original tree if the parent is missing.
 */
export function insertLayer(
  layers: GuiLayer[],
  parentId: string | null,
  index: number | null,
  layer: GuiLayer,
): GuiLayer[] {
  if (parentId === null) {
    const at = index === null ? layers.length : Math.max(0, Math.min(index, layers.length))
    return [...layers.slice(0, at), layer, ...layers.slice(at)]
  }
  return updateLayer(layers, parentId, (parent) => {
    const at = index === null ? parent.children.length : Math.max(0, Math.min(index, parent.children.length))
    return {
      ...parent,
      children: [...parent.children.slice(0, at), layer, ...parent.children.slice(at)],
    }
  })
}

export function isDescendant(layers: GuiLayer[], ancestorId: string, id: string): boolean {
  const ancestor = findLayer(layers, ancestorId)
  if (!ancestor) return false
  return findLayer(ancestor.children, id) !== null
}

/**
 * Moves a layer to a new parent/index. Refuses moves into the layer itself
 * or one of its descendants (returns the tree unchanged).
 */
export function moveLayer(
  layers: GuiLayer[],
  id: string,
  newParentId: string | null,
  index: number | null,
): GuiLayer[] {
  if (id === newParentId) return layers
  if (newParentId !== null && isDescendant(layers, id, newParentId)) return layers

  const layer = findLayer(layers, id)
  if (!layer) return layers

  // Adjust index when moving within the same parent past its own position.
  const currentParent = findParentId(layers, id) ?? null
  let targetIndex = index
  if (targetIndex !== null && currentParent === newParentId) {
    const siblings = currentParent === null ? layers : (findLayer(layers, currentParent)?.children ?? [])
    const currentIndex = siblings.findIndex((sibling) => sibling.id === id)
    if (currentIndex !== -1 && currentIndex < targetIndex) targetIndex -= 1
  }

  const without = removeLayer(layers, id)
  return insertLayer(without, newParentId, targetIndex, layer)
}

/** Flat list of all layers (depth-first). */
export function flattenLayers(layers: GuiLayer[]): GuiLayer[] {
  const flat: GuiLayer[] = []
  const walk = (list: GuiLayer[]) => {
    for (const layer of list) {
      flat.push(layer)
      walk(layer.children)
    }
  }
  walk(layers)
  return flat
}

/** Flat list of all layer ids (depth-first). */
export function allLayerIds(layers: GuiLayer[]): string[] {
  const ids: string[] = []
  const walk = (list: GuiLayer[]) => {
    for (const layer of list) {
      ids.push(layer.id)
      walk(layer.children)
    }
  }
  walk(layers)
  return ids
}
