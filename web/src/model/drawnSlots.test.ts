import { describe, expect, test } from 'vitest'
import {
  collapseOverlaps, drawnSlots, isBearingItem, overlappedKeys, withoutDeadNavigation,
  type DrawnCandidate,
} from './drawnSlots'
import type { PoolItem } from './pool'

const slot = (x: number, y: number, bearing: boolean, nav: DrawnCandidate['nav'] = null) =>
  ({ x, y, bearing, nav })

describe('retours morts', () => {
  test('un retour est retiré quand rien n’est empilé derrière', () => {
    const kept = withoutDeadNavigation([slot(0, 0, true, { kind: 'back' })], 0)
    expect(kept).toHaveLength(0)
  })

  test('le même retour est dessiné dès qu’un écran est derrière', () => {
    expect(withoutDeadNavigation([slot(0, 0, true, { kind: 'back' })], 1)).toHaveLength(1)
  })

  test('`gui:home` suit la même règle que `gui:back`', () => {
    expect(withoutDeadNavigation([slot(0, 0, true, { kind: 'home' })], 0)).toHaveLength(0)
  })

  test('un bouton qui ouvre un menu n’est jamais retiré', () => {
    const open = slot(0, 0, true, { kind: 'open', target: 'shop' })
    expect(withoutDeadNavigation([open], 0)).toEqual([open])
  })
})

describe('recouvrement', () => {
  test('le slot porteur l’emporte sur l’inerte, quel que soit l’ordre', () => {
    const bearer = slot(8, 0, true)
    expect(collapseOverlaps([bearer, slot(8, 0, false)])).toEqual([bearer])
    expect(collapseOverlaps([slot(8, 0, false), bearer])).toEqual([bearer])
  })

  test('à nature égale, le dernier déclaré gagne', () => {
    const last = slot(8, 0, true)
    expect(collapseOverlaps([slot(8, 0, true), last])).toEqual([last])
  })

  test('des cases distinctes ne se réduisent pas', () => {
    const slots = [slot(0, 0, true), slot(1, 0, true)]
    expect(collapseOverlaps(slots)).toEqual(slots)
  })

  test('les coordonnées recouvertes sont signalées pour l’édition', () => {
    const keys = overlappedKeys([slot(8, 0, true), slot(8, 0, false), slot(1, 0, true)])
    expect([...keys]).toEqual(['8,0'])
  })
})

describe('les deux réductions ensemble', () => {
  test('la bande d’onglets ne garde qu’une flèche, et perd son retour mort', () => {
    const drawn = drawnSlots([
      slot(0, 0, true),
      slot(8, 0, true),
      slot(8, 0, true),
      slot(0, 9, true, { kind: 'back' }),
    ], 0)
    expect(drawn).toHaveLength(2)
    expect(drawn.every((candidate) => candidate.nav?.kind !== 'back')).toBe(true)
  })
})

describe('ce qui rend un slot porteur', () => {
  const item = (fields: Partial<PoolItem>) => fields as PoolItem

  test('un type de bouton suffit', () => {
    expect(isBearingItem(item({ buttonType: 'accueil' }))).toBe(true)
  })

  test('une interaction déclarée suffit', () => {
    expect(isBearingItem(item({ interactionList: [{ type: 'LEFT_CLICK', commands: ['gui:close'] }] })))
      .toBe(true)
  })

  test('un slot purement décoratif ne porte rien', () => {
    expect(isBearingItem(item({ interactionList: [] }))).toBe(false)
  })
})
