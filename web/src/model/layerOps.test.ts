import { describe, expect, test } from 'vitest'
import type { GuiLayer } from './layers'
import { allLayerIds, findParentId, isDescendant, moveLayer, removeLayer, updateLayer } from './layerOps'

function layer(id: string, children: GuiLayer[] = []): GuiLayer {
  return {
    id,
    type: 'image',
    name: id,
    visible: true,
    locked: false,
    x: 0,
    y: 0,
    width: 18,
    height: 18,
    alignment: 'left',
    children,
    lockToViewport: false,
    opacity: 1,
  } as GuiLayer
}

/** Racine : a > b > c, plus d au premier niveau. */
function tree(): GuiLayer[] {
  return [layer('a', [layer('b', [layer('c')])]), layer('d')]
}

describe('isDescendant', () => {
  test('reconnaît un enfant direct', () => {
    expect(isDescendant(tree(), 'a', 'b')).toBe(true)
  })

  test('reconnaît un descendant indirect', () => {
    expect(isDescendant(tree(), 'a', 'c')).toBe(true)
  })

  test('nie la parenté entre deux branches distinctes', () => {
    expect(isDescendant(tree(), 'd', 'b')).toBe(false)
  })
})

describe('moveLayer', () => {
  test('refuse de déplacer un calque dans lui-même', () => {
    const before = tree()
    expect(moveLayer(before, 'a', 'a', null)).toBe(before)
  })

  test('refuse de déplacer un calque dans son propre descendant', () => {
    const before = tree()
    expect(moveLayer(before, 'a', 'c', null)).toBe(before)
  })

  test('déplace un calque vers une autre branche', () => {
    const moved = moveLayer(tree(), 'b', 'd', null)
    expect(findParentId(moved, 'b')).toBe('d')
    expect(isDescendant(moved, 'd', 'c')).toBe(true)
  })

  test('laisse l’arbre inchangé pour un identifiant inconnu', () => {
    const before = tree()
    expect(moveLayer(before, 'absent', 'd', null)).toBe(before)
  })
})

describe('removeLayer', () => {
  test('retire le calque et toute sa descendance', () => {
    expect(allLayerIds(removeLayer(tree(), 'a'))).toEqual(['d'])
  })
})

describe('updateLayer', () => {
  test('ne mute pas l’arbre d’origine', () => {
    const before = tree()
    const after = updateLayer(before, 'c', (found) => ({ ...found, x: 9 }))
    expect(before[0].children[0].children[0].x).toBe(0)
    expect(after[0].children[0].children[0].x).toBe(9)
  })
})
