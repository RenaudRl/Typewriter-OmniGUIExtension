import { describe, expect, it } from 'vitest'
import type { PoolElement } from './pool'
import { firstFreeCell, layoutIdTaken, renameLayoutId, uniqueLayoutId } from './poolOps'

// R4.6 — gardes de l'éditeur, une par règle. Référence serveur : `layout.id.duplicate`,
// `layout.id.blank` (MenuValidationService.indexOwnPool).

const layout = (id: string, extra: Record<string, unknown> = {}, kind = 'simple'): PoolElement =>
  ({ case: kind, value: { id, editorId: `e-${id}`, ...extra } }) as PoolElement

describe('layoutIdTaken', () => {
  const pool = [layout('grid'), layout('tabs')]

  it('refuse un id déjà porté par un autre layout', () => {
    expect(layoutIdTaken(pool, 'grid')).toBe(true)
    expect(layoutIdTaken(pool, '  grid ')).toBe(true)
  })

  it('accepte un id libre, et le nom actuel du layout renommé', () => {
    expect(layoutIdTaken(pool, 'list')).toBe(false)
    expect(layoutIdTaken(pool, 'grid', 'grid')).toBe(false)
  })

  it('refuse de renommer vers l’id d’un autre layout', () => {
    expect(layoutIdTaken(pool, 'tabs', 'grid')).toBe(true)
  })

  it('ne compte jamais un id vide comme pris (la garde « id vide » est à part)', () => {
    expect(layoutIdTaken(pool, '   ')).toBe(false)
  })
})

describe('uniqueLayoutId', () => {
  it('garde le candidat libre, sinon suffixe _2, _3…', () => {
    expect(uniqueLayoutId(new Set(['a']), 'b')).toBe('b')
    expect(uniqueLayoutId(new Set(['list']), 'list')).toBe('list_2')
    expect(uniqueLayoutId(new Set(['list', 'list_2', 'list_3']), 'list')).toBe('list_4')
  })
})

describe('firstFreeCell', () => {
  it('rend la première case libre, rangée par rangée', () => {
    const grid = layout('grid', { items: [{ x: 0, y: 0 }, { x: 1, y: 0 }, { x: 3, y: 0 }] })
    expect(firstFreeCell(grid)).toEqual({ x: 2, y: 0 })
  })

  it('passe à la rangée suivante quand la première est pleine', () => {
    const items = Array.from({ length: 9 }, (_, x) => ({ x, y: 0 }))
    expect(firstFreeCell(layout('grid', { items }))).toEqual({ x: 0, y: 1 })
  })

  it('retombe sur (0, 0) quand tout est occupé', () => {
    const items = Array.from({ length: 4 }, (_, i) => ({ x: i % 2, y: Math.floor(i / 2) }))
    expect(firstFreeCell(layout('grid', { items }), 2, 2)).toEqual({ x: 0, y: 0 })
  })
})

describe('renameLayoutId', () => {
  it('suit toutes les références : innerId, enfants de composite, cadres', () => {
    const pool = [
      layout('cells'),
      layout('list', { innerId: 'cells' }, 'scrollable'),
      layout('stack', { children: ['cells', 'other'] }, 'composite'),
      layout('frames', { frames: [{ layoutId: 'cells', x: 0 }, { layoutId: 'other' }] }, 'frame'),
    ]
    const renamed = renameLayoutId(pool, 'cells', 'items')
    expect(renamed[0].value.id).toBe('items')
    expect(renamed[1].value.innerId).toBe('items')
    expect(renamed[2].value.children).toEqual(['items', 'other'])
    expect(renamed[3].value.frames).toEqual([{ layoutId: 'items', x: 0 }, { layoutId: 'other' }])
  })

  it('laisse intacts, par identité, les layouts qui ne le référencent pas', () => {
    const untouched = layout('other')
    const renamed = renameLayoutId([layout('cells'), untouched], 'cells', 'items')
    expect(renamed[1]).toBe(untouched)
  })
})
