import { describe, expect, it } from 'vitest'
import { conditionsOf, slotVisibility } from './criteria'

const player = (facts: Record<string, number> = {}, permissions: string[] = []) => ({ facts, permissions })

describe('slotVisibility', () => {
  it('laisse visible un slot sans condition', () => {
    expect(slotVisibility({}, player())).toEqual({ visible: true })
  })

  it('cache un slot dont la permission de vue manque, et le dit', () => {
    const result = slotVisibility({ viewPermission: 'btc.admin' }, player())
    expect(result.visible).toBe(false)
    expect(result).toHaveProperty('reason', expect.stringContaining('btc.admin'))
  })

  it('montre le slot quand la permission est accordée', () => {
    expect(slotVisibility({ viewPermission: 'btc.admin' }, player({}, ['btc.admin'])))
      .toEqual({ visible: true })
  })

  it('applique chaque opérateur de comparaison', () => {
    const criterion = (operator: string, value: number) => ({ criteria: [{ fact: 'f', operator, value }] })
    expect(slotVisibility(criterion('>=', 2), player({ f: 2 })).visible).toBe(true)
    expect(slotVisibility(criterion('>=', 3), player({ f: 2 })).visible).toBe(false)
    expect(slotVisibility(criterion('<', 3), player({ f: 2 })).visible).toBe(true)
    expect(slotVisibility(criterion('!=', 2), player({ f: 2 })).visible).toBe(false)
    expect(slotVisibility(criterion('==', 2), player({ f: 2 })).visible).toBe(true)
  })

  it('traite un fait jamais posé comme valant zéro, pas comme une erreur', () => {
    expect(slotVisibility({ criteria: [{ fact: 'absent', operator: '==', value: 0 }] }, player()).visible)
      .toBe(true)
    expect(slotVisibility({ criteria: [{ fact: 'absent', operator: '>', value: 0 }] }, player()).visible)
      .toBe(false)
  })

  it('laisse le slot visible sur un opérateur que l éditeur ne comprend pas', () => {
    expect(slotVisibility({ criteria: [{ fact: 'f', operator: '~~', value: 1 }] }, player()).visible)
      .toBe(true)
  })

  it('exige que TOUS les critères soient remplis', () => {
    const item = {
      criteria: [
        { fact: 'a', operator: '>=', value: 1 },
        { fact: 'b', operator: '>=', value: 1 },
      ],
    }
    expect(slotVisibility(item, player({ a: 1, b: 1 })).visible).toBe(true)
    expect(slotVisibility(item, player({ a: 1 })).visible).toBe(false)
  })
})

describe('conditionsOf', () => {
  it('liste les faits et la permission dont un slot dépend, sans doublon', () => {
    const item = {
      criteria: [{ fact: 'a' }, { fact: 'b' }, { fact: 'a' }],
      viewPermission: 'btc.admin',
    }
    expect(conditionsOf(item)).toEqual({ facts: ['a', 'b'], permissions: ['btc.admin'] })
  })

  it('ne rend rien pour un slot inconditionnel', () => {
    expect(conditionsOf({})).toEqual({ facts: [], permissions: [] })
  })
})
