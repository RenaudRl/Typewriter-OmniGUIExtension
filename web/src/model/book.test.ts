import { describe, expect, it } from 'vitest'
import { isBookMenu, movePage, readBookPages } from './book'
import type { PoolElement } from './pool'

const element = (caseName: string, value: Record<string, unknown>): PoolElement =>
  ({ case: caseName, value }) as unknown as PoolElement

describe('readBookPages', () => {
  it('lit les pages écrites en dur', () => {
    const pool = [element('book', { id: 'b', pages: ['<gold>Page une', 'Page deux'] })]
    expect(readBookPages(pool)).toEqual([
      { text: '<gold>Page une', dynamic: false },
      { text: 'Page deux', dynamic: false },
    ])
  })

  it('signale une page dont la valeur est calculée en jeu', () => {
    const pool = [element('book', { id: 'b', pages: [{ type: 'placeholder', value: '%x%' }] })]
    expect(readBookPages(pool)).toEqual([{ text: '', dynamic: true }])
  })

  it('ne rend rien quand le pool ne porte aucun livre', () => {
    expect(readBookPages([element('simple', { id: 's', items: [] })])).toEqual([])
    expect(readBookPages([])).toEqual([])
  })

  it('accepte un livre sans page déclarée', () => {
    expect(readBookPages([element('book', { id: 'b' })])).toEqual([])
  })
})

describe('movePage', () => {
  it('échange deux pages sans muter la liste d origine', () => {
    const pages = ['a', 'b', 'c']
    expect(movePage(pages, 0, 1)).toEqual(['b', 'a', 'c'])
    expect(pages).toEqual(['a', 'b', 'c'])
  })

  it('laisse la liste inchangée hors des bornes', () => {
    expect(movePage(['a', 'b'], 0, -1)).toEqual(['a', 'b'])
    expect(movePage(['a', 'b'], 1, 2)).toEqual(['a', 'b'])
    expect(movePage([], 0, 0)).toEqual([])
  })
})

describe('isBookMenu', () => {
  it('ne reconnaît que le conteneur BOOK', () => {
    expect(isBookMenu('BOOK')).toBe(true)
    expect(isBookMenu('CHEST_6_ROW')).toBe(false)
    expect(isBookMenu(null)).toBe(false)
  })
})
