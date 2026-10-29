import { describe, expect, it } from 'vitest'
import { menuSlotCount } from './menuSlotCount'

describe('menuSlotCount', () => {
  it('additionne les items de tous les layouts', () => {
    const pool = [
      { case: 'simple', value: { id: 'a', items: [{}, {}] } },
      ['flex', { id: 'b', items: [{}] }],
    ]
    expect(menuSlotCount(pool)).toBe(3)
  })

  it('vaut 0 sans pool, sans items ou avec une valeur invalide', () => {
    expect(menuSlotCount(undefined)).toBe(0)
    expect(menuSlotCount([])).toBe(0)
    expect(menuSlotCount([{ case: 'paginated', value: { id: 'p' } }])).toBe(0)
  })
})
