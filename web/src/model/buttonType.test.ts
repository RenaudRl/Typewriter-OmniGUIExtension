import { describe, expect, it } from 'vitest'
import { formatButtonType, nextFreeSeriesIndex, parseButtonType } from './buttonType'
import type { PoolElement } from './pool'

describe('parseButtonType / formatButtonType', () => {
  it('sépare base, paramètre et index, et les recompose', () => {
    for (const raw of ['QUEST', 'DIMENSION:skills', 'QUEST_SLOT#3', 'TAB:weapons#0']) {
      expect(formatButtonType(parseButtonType(raw))).toBe(raw)
    }
    expect(parseButtonType('TAB:weapons#12')).toEqual({ base: 'TAB', param: 'weapons', index: 12 })
  })

  it("laisse dans la base un '#' qui n'est pas un index", () => {
    expect(parseButtonType('COLOR#ff0000')).toEqual({ base: 'COLOR#ff0000', param: '', index: null })
  })
})

// R4.6 auto-index — même clé de série que `SlotItemValidator` : préfixe + `BASE[:param]`.
describe('nextFreeSeriesIndex', () => {
  const pool = [
    { case: 'simple', value: { id: 'a', items: [
      { editorId: 'i0', buttonType: 'QUEST#0' },
      { editorId: 'i1', buttonType: 'QUEST#1' },
      { editorId: 'i3', buttonType: 'QUEST#3' },
      { editorId: 'p', buttonType: 'QUEST#2', buttonPrefix: 'other' },
      { editorId: 't', buttonType: 'QUEST:done#2' },
    ] } },
    { case: 'scrollable', value: { id: 'b', buttons: [{ editorId: 'b2', buttonType: 'TAB#0' }] } },
  ] as unknown as PoolElement[]

  it('rend le premier trou de la série dans tout le menu', () => {
    expect(nextFreeSeriesIndex(pool, undefined, { base: 'QUEST', param: '' })).toBe(2)
  })

  it("ne compte ni une autre famille (préfixe), ni un autre paramètre", () => {
    expect(nextFreeSeriesIndex(pool, 'other', { base: 'QUEST', param: '' })).toBe(0)
    expect(nextFreeSeriesIndex(pool, undefined, { base: 'QUEST', param: 'done' })).toBe(0)
  })

  it("ignore l'index du slot en cours d'édition", () => {
    expect(nextFreeSeriesIndex(pool, undefined, { base: 'QUEST', param: '' }, 'i0')).toBe(0)
  })

  it('voit aussi les boutons hors des items (listes défilantes)', () => {
    expect(nextFreeSeriesIndex(pool, undefined, { base: 'TAB', param: '' })).toBe(1)
  })
})
