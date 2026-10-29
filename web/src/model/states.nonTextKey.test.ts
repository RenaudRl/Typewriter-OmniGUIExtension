import { afterEach, describe, expect, test } from 'vitest'
import { LEGACY_PROFILE, setProfile } from '../net/health'
import { evaluateActiveState, parseStates, readOperator } from './states'

/**
 * Nested conditions (and/or/not) reach the evaluator raw, without the schema: a `factKey` that is not
 * text (`5`, `null`, an object) used to crash `trim()` on a HAS_PERMISSION. It now counts as an absent key.
 */
const player = { facts: {}, permissions: ['some.node'] }
const NON_TEXT_KEYS: unknown[] = [5, null, {}, ['a'], true]

const activeOf = (condition: unknown, semantics: 'legacy' | 'threeValued') =>
  evaluateActiveState(parseStates({ s: { conditions: [{ type: 'and', conditions: [condition] }] } }), player, semantics) === 's'

afterEach(() => setProfile(LEGACY_PROFILE))

describe('factKey qui n’est pas du texte', () => {
  test.each(NON_TEXT_KEYS)('HAS_PERMISSION %j : legacy ne plante pas et laisse passer, comme une clé vide', (factKey) => {
    const nested = { type: 'fact', factKey, operator: 'HAS_PERMISSION' }
    expect(() => activeOf(nested, 'legacy')).not.toThrow()
    expect(activeOf(nested, 'legacy')).toBe(true)
  })

  test.each(NON_TEXT_KEYS)('HAS_PERMISSION %j : en trois valeurs la condition est indécidable, donc fausse', (factKey) => {
    expect(activeOf({ type: 'fact', factKey, operator: 'HAS_PERMISSION' }, 'threeValued')).toBe(false)
  })

  test.each(NON_TEXT_KEYS)('un fait %j se lit comme absent : zéro en legacy', (factKey) => {
    expect(activeOf({ type: 'fact', factKey, operator: 'EQ', value: 0 }, 'legacy')).toBe(true)
    expect(activeOf({ type: 'fact', factKey, operator: 'EQ', value: 1 }, 'legacy')).toBe(false)
  })

  test('une clé de texte garde son comportement', () => {
    expect(activeOf({ type: 'fact', factKey: 'some.node', operator: 'HAS_PERMISSION' }, 'legacy')).toBe(true)
    expect(activeOf({ type: 'fact', factKey: 'other.node', operator: 'HAS_PERMISSION' }, 'legacy')).toBe(false)
  })
})

describe('opérateur qui n’est pas du texte', () => {
  test('le schéma le rend en texte, et aucun opérateur connu ne le reconnaît', () => {
    const states = parseStates({ s: { conditions: [{ type: 'fact', factKey: 'k', operator: 7, value: 1 }] } })
    const [condition] = states.s.conditions as { operator: string }[]
    expect(condition.operator).toBe('7')
    expect(readOperator(condition.operator)).toBeUndefined()
  })
})
