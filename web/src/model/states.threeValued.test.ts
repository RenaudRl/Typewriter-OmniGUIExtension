import { readFileSync } from 'node:fs'
import { afterEach, describe, expect, test } from 'vitest'
import copy from '../fixtures/stateCases.threeValued.json'
import { LEGACY_PROFILE, setProfile } from '../net/health'
import { currentStateSemantics, evaluateActiveState, mergedLayoutOverrides, mergedSlotOverrides, overrideTakesEffect, parseStates } from './states'

/**
 * OmniGUI's table, replayed with the three-valued semantics. `OMNIGUI_STATE_CASES` names the file to read: the
 * `webStateCases` task of the OmniGUI build points it at the server's own `stateCases.json`, so a case that
 * diverges from the front fails `./gradlew check`. Without it, the byte-for-byte copy kept next to the legacy
 * table is replayed. The inherited editor keeps its own table (`states.test.ts`, `fixtures/stateCases.json`).
 */
interface PlayerCase {
  facts: Record<string, number>
  permissions: string[]
}
interface Table {
  conditionCases: (PlayerCase & { name: string; condition: unknown; expected: boolean })[]
  stateCases: (PlayerCase & { name: string; states: Record<string, unknown>; expectedActive: string | null })[]
  subStateCases: (PlayerCase & { name: string; state: { subStates: { id: string }[] }; expectedSubStates: string[] })[]
  inheritanceCases: (PlayerCase & {
    name: string
    states: Record<string, unknown>
    active: string
    expectedOverrides: Record<string, { text?: string; color?: string }>
    expectedLayout: Record<string, unknown>
  })[]
  overrideKeyCases: { name: string; key: string; takesEffect: boolean }[]
}

const path: string | undefined = import.meta.env.OMNIGUI_STATE_CASES
const table = (path ? JSON.parse(readFileSync(path, 'utf8')) : copy) as Table

describe(`table OmniGUI à trois valeurs (${path ?? 'copie du front'})`, () => {
  test('la table n’est pas vide', () => {
    expect(table.conditionCases.length).toBeGreaterThanOrEqual(50)
    expect(table.stateCases).not.toHaveLength(0)
    expect(table.subStateCases).not.toHaveLength(0)
  })

  test.each(table.conditionCases)('condition : $name', ({ condition, facts, permissions, expected }) => {
    const states = parseStates({ s: { conditions: [condition] } })
    expect(evaluateActiveState(states, { facts, permissions }, 'threeValued') === 's').toBe(expected)
  })

  test.each(table.stateCases)('état actif : $name', ({ states, facts, permissions, expectedActive }) => {
    expect(evaluateActiveState(parseStates(states), { facts, permissions }, 'threeValued')).toBe(expectedActive)
  })

  test.each(table.subStateCases)('sous-états : $name', ({ state, facts, permissions, expectedSubStates }) => {
    // Chaque sous-état porte une clé d'override unique `k_<id>` : les clés fusionnées disent lesquels sont actifs.
    const subStates = state.subStates.map((sub) => ({ ...sub, layerOverrides: { [`k_${sub.id}`]: { x: 1 } } }))
    const states = parseStates({ s: { ...state, subStates } })
    const active = Object.keys(mergedSlotOverrides(states, 's', { facts, permissions }, 'threeValued')).map((key) => key.slice(2))
    expect(active.sort()).toEqual([...expectedSubStates].sort())
  })

  test.each(table.inheritanceCases)('héritage : $name', ({ states, active, facts, permissions, expectedOverrides, expectedLayout }) => {
    const parsed = parseStates(states)
    const overrides = Object.fromEntries(
      Object.entries(mergedSlotOverrides(parsed, active, { facts, permissions }, 'threeValued')).map(([key, o]) => [
        key,
        { ...(o.text !== undefined && { text: o.text }), ...(o.color !== undefined && { color: o.color }) },
      ]),
    )
    expect(overrides).toEqual(expectedOverrides)
    const layout = mergedLayoutOverrides(parsed, active)
    const defined = Object.fromEntries(Object.entries(layout).filter(([, value]) => value !== undefined && value !== null))
    expect(defined).toEqual(expectedLayout)
  })

  test.each(table.overrideKeyCases)('clé d’override : $name', ({ key, takesEffect }) => {
    expect(overrideTakesEffect(key)).toBe(takesEffect)
  })
})

describe('sémantique choisie par le profil', () => {
  afterEach(() => setProfile(LEGACY_PROFILE))

  const undecidable = { s: { conditions: [{ type: 'not', condition: { type: 'fact', factKey: 'ghost', operator: 'EQ', value: 1 } }] } }
  const player = { facts: {}, permissions: [] }

  test('le profil hérité reste en legacy', () => {
    expect(currentStateSemantics()).toBe('legacy')
  })

  test('un hôte public sans la capacité reste en legacy', () => {
    setProfile({ kind: 'public', capabilities: new Set(['auth.session']) })
    expect(currentStateSemantics()).toBe('legacy')
  })

  test('un hôte qui annonce states.three-valued passe en trois valeurs', () => {
    setProfile({ kind: 'public', capabilities: new Set(['states.three-valued']) })
    expect(currentStateSemantics()).toBe('threeValued')
  })

  test('un fait inconnu sous un not : actif en legacy, jamais en trois valeurs', () => {
    const states = parseStates(undecidable)
    expect(evaluateActiveState(states, player)).toBe('s')
    setProfile({ kind: 'public', capabilities: new Set(['states.three-valued']) })
    expect(evaluateActiveState(states, player)).toBeNull()
  })
})
