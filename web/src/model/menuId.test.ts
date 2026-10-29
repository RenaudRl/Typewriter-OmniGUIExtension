import { describe, expect, it } from 'vitest'
import { newMenuId, slugOf } from './menuId'

const VALID = /^[a-z0-9_]+$/

describe('slugOf', () => {
  it.each([
    ['Main Menu', 'main_menu'],
    ['Boutique d\'été !', 'boutique_d_ete'],
    ['  --  ', ''],
    ['日本語', ''],
    ['a'.repeat(60), 'a'.repeat(40)],
  ])('%s gives %s', (name, slug) => {
    expect(slugOf(name)).toBe(slug)
  })
})

describe('newMenuId', () => {
  it('is [a-z0-9_]+ whatever the name, never a UUID with dashes', () => {
    for (const name of ['Main Menu', 'Boutique d\'été !', '日本語', '', 'x'.repeat(200), '../../etc']) {
      const id = newMenuId(name, new Set())
      expect(id).toMatch(VALID)
      expect(id.length).toBeLessThanOrEqual(64)
    }
    expect(newMenuId('Main Menu', new Set())).toMatch(/^main_menu_[0-9a-f]{6}$/)
    expect(newMenuId('', new Set())).toMatch(/^menu_[0-9a-f]{6}$/)
  })

  it('re-rolls until the id is free among all pages', () => {
    const sequence = [0, 0, 0, 0, 0, 0, 0.5, 0.5, 0.5, 0.5, 0.5, 0.5] // 000000 then 888888
    let index = 0
    const id = newMenuId('Shop', new Set(['shop_000000']), () => sequence[index++])
    expect(id).toBe('shop_888888')
  })
})
