import { describe, expect, test } from 'vitest'
import rawCases from '../fixtures/stateCases.json'
import { evaluateActiveState, mergedLayoutOverrides, mergedSlotOverrides, newMenuState, overrideTakesEffect, parseStates, stateChain, type StatesMap } from './states'

/**
 * Table PARTAGÉE avec le moteur (`StateCasesTest.kt` lit le même fichier) : le moteur fait foi, un
 * cas ne change qu'avec lui. Les composés (and/or/not), CONTAINS, le fact absent, la clé de
 * permission vide et l'opérateur inconnu sont verrouillés ici côté éditeur.
 */
interface PlayerCase {
  facts: Record<string, number>
  permissions: string[]
}
const cases = rawCases as unknown as {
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

describe('table partagée avec le moteur', () => {
  test.each(cases.conditionCases)('condition : $name', ({ condition, facts, permissions, expected }) => {
    const states = parseStates({ s: { conditions: [condition] } })
    expect(evaluateActiveState(states, { facts, permissions }) === 's').toBe(expected)
  })

  test.each(cases.stateCases)('état actif : $name', ({ states, facts, permissions, expectedActive }) => {
    expect(evaluateActiveState(parseStates(states), { facts, permissions })).toBe(expectedActive)
  })

  test.each(cases.subStateCases)('sous-états : $name', ({ state, facts, permissions, expectedSubStates }) => {
    // Chaque sous-état porte une clé d'override unique `k_<id>` : les clés fusionnées disent lesquels sont actifs.
    const subStates = state.subStates.map((sub) => ({ ...sub, layerOverrides: { [`k_${sub.id}`]: { x: 1 } } }))
    const states = parseStates({ s: { ...state, subStates } })
    const active = Object.keys(mergedSlotOverrides(states, 's', { facts, permissions })).map((key) => key.slice(2))
    expect(active.sort()).toEqual([...expectedSubStates].sort())
  })

  test.each(cases.inheritanceCases)('héritage : $name', ({ states, active, facts, permissions, expectedOverrides, expectedLayout }) => {
    const parsed = parseStates(states)
    const overrides = Object.fromEntries(
      Object.entries(mergedSlotOverrides(parsed, active, { facts, permissions })).map(([key, o]) => [
        key,
        { ...(o.text !== undefined && { text: o.text }), ...(o.color !== undefined && { color: o.color }) },
      ]),
    )
    expect(overrides).toEqual(expectedOverrides)
    const layout = mergedLayoutOverrides(parsed, active)
    const defined = Object.fromEntries(Object.entries(layout).filter(([, value]) => value !== undefined && value !== null))
    expect(defined).toEqual(expectedLayout)
  })

  // S-11 : seules les clés que le moteur retrouve sur un slot ont un effet en jeu.
  test.each(cases.overrideKeyCases)('clé d’override : $name', ({ key, takesEffect }) => {
    expect(overrideTakesEffect(key)).toBe(takesEffect)
  })
})

function statesOf(...states: ReturnType<typeof newMenuState>[]): StatesMap {
  return Object.fromEntries(states.map((state) => [state.id, state]))
}

describe('stateChain', () => {
  test('rend la chaîne du parent racine vers l’état demandé', () => {
    const root = newMenuState('root', 'Racine')
    const child = { ...newMenuState('child', 'Enfant'), parentId: 'root' }
    expect(stateChain(statesOf(root, child), 'child').map((state) => state.id)).toEqual(['root', 'child'])
  })

  test('coupe un cycle de parenté au lieu de boucler', () => {
    const a = { ...newMenuState('a', 'A'), parentId: 'b' }
    const b = { ...newMenuState('b', 'B'), parentId: 'a' }
    expect(stateChain(statesOf(a, b), 'a').map((state) => state.id)).toEqual(['b', 'a'])
  })

  test('rend une chaîne vide pour un état inconnu', () => {
    expect(stateChain({}, 'absent')).toEqual([])
  })
})

describe('evaluateActiveState', () => {
  const player = { facts: { level: 5 }, permissions: ['btc.vip'] }

  test('retient l’état dont toutes les conditions passent', () => {
    const state = {
      ...newMenuState('vip', 'VIP'),
      conditions: [{ type: 'fact', factKey: 'level', operator: 'GTE', value: 3 }],
    }
    expect(evaluateActiveState(statesOf(state), player)).toBe('vip')
  })

  test('écarte un état dont une condition échoue', () => {
    const state = {
      ...newMenuState('haut', 'Haut niveau'),
      conditions: [{ type: 'fact', factKey: 'level', operator: 'GTE', value: 50 }],
    }
    expect(evaluateActiveState(statesOf(state), player)).toBeNull()
  })

  test('départage deux états éligibles par la priorité la plus haute', () => {
    const basse = { ...newMenuState('basse', 'Basse'), priority: 1 }
    const haute = { ...newMenuState('haute', 'Haute'), priority: 9 }
    expect(evaluateActiveState(statesOf(basse, haute), player)).toBe('haute')
  })

  test('lit une permission au lieu d’un fait pour HAS_PERMISSION', () => {
    const state = {
      ...newMenuState('vip', 'VIP'),
      conditions: [{ type: 'fact', factKey: 'btc.vip', operator: 'HAS_PERMISSION', value: 0 }],
    }
    expect(evaluateActiveState(statesOf(state), player)).toBe('vip')
  })

  test('rend null quand aucun état n’est déclaré', () => {
    expect(evaluateActiveState({}, player)).toBeNull()
  })
})

// S-11 : le moteur ne cherche que `x:y` ou l'index de slot (`StateAwareLayout.applyOverrides`).
describe('overrideTakesEffect', () => {
  test.each(['0:0', '3:2', '17', '0'])('une clé de slot (%s) a un effet en jeu', (key) => {
    expect(overrideTakesEffect(key)).toBe(true)
  })

  test.each(['layer_ab12', 'fond', '3:', ':2', '1:2:3', '-1', '3:x', ''])('un id de calque décoratif (%s) est sans effet', (key) => {
    expect(overrideTakesEffect(key)).toBe(false)
  })
})

describe('parseStates', () => {
  test('injecte l’identifiant depuis la clé de la carte', () => {
    const states = parseStates({ s1: { name: 'Premier' } })
    expect(states.s1.id).toBe('s1')
    expect(states.s1.name).toBe('Premier')
  })

  test('remplit les champs absents avec leurs valeurs par défaut', () => {
    const states = parseStates({ s1: {} })
    expect(states.s1.priority).toBe(0)
    expect(states.s1.conditions).toEqual([])
  })
})

// Référence : `StateAwareLayout.getSlots` — chaîne racine → enfant, puis sous-états ; pour le layout,
// le plus proche non nul gagne champ par champ.
describe('mergedSlotOverrides', () => {
  const root = { ...newMenuState('root', 'Racine'), layerOverrides: { '0:0': { material: 'STONE', amount: 2 }, '1:0': { material: 'DIRT' } } }
  const child = { ...newMenuState('child', 'Enfant'), parentId: 'root', layerOverrides: { '0:0': { material: 'GOLD_BLOCK' } } }

  test("l'enfant remplace l'override entier de sa clé, le parent garde les autres", () => {
    expect(mergedSlotOverrides(statesOf(root, child), 'child')).toEqual({
      '0:0': { material: 'GOLD_BLOCK' },
      '1:0': { material: 'DIRT' },
    })
  })

  test("applique les sous-états de l'état actif dont toutes les conditions passent", () => {
    const withSubs = {
      ...child,
      subStates: [
        { id: 'riche', name: 'Riche', conditions: [{ type: 'fact', factKey: 'gold', operator: 'GTE', value: 10 }], layerOverrides: { '1:0': { material: 'DIAMOND' } } },
        { id: 'pauvre', name: 'Pauvre', conditions: [{ type: 'fact', factKey: 'gold', operator: 'LT', value: 10 }], layerOverrides: { '1:0': { material: 'COAL' } } },
        { id: 'sans', name: 'Sans condition', conditions: [], layerOverrides: { '1:0': { material: 'BEDROCK' } } },
      ],
    }
    const player = { facts: { gold: 50 }, permissions: [] }
    expect(mergedSlotOverrides(statesOf(root, withSubs), 'child', player)['1:0']).toEqual({ material: 'DIAMOND' })
    // Sans joueur, aucun sous-état n'est évalué.
    expect(mergedSlotOverrides(statesOf(root, withSubs), 'child')['1:0']).toEqual({ material: 'DIRT' })
  })

  test("n'évalue pas les sous-états d'un ancêtre", () => {
    const rootWithSub = { ...root, subStates: [{ id: 's', name: 's', conditions: [{ type: 'always' }], layerOverrides: { '0:0': { material: 'TNT' } } }] }
    const player = { facts: {}, permissions: [] }
    expect(mergedSlotOverrides(statesOf(rootWithSub, child), 'child', player)['0:0']).toEqual({ material: 'GOLD_BLOCK' })
  })
})

describe('mergedLayoutOverrides', () => {
  test('le plus proche gagne, champ par champ', () => {
    const states = parseStates({
      root: { layoutOverrides: { visibleSlots: [1, 2], activePage: 3 } },
      child: { parentId: 'root', layoutOverrides: { activePage: 1 } },
    })
    expect(mergedLayoutOverrides(states, 'child')).toEqual({ visibleSlots: [1, 2], activePage: 1 })
  })

  test("un champ nul ou invalide n'efface que lui, pas ses voisins", () => {
    const states = parseStates({ s: { layoutOverrides: { visibleSlots: null, hiddenSlots: 'x', activePage: 2 } } })
    expect(mergedLayoutOverrides(states, 's')).toEqual({ activePage: 2 })
  })

  test('une page négative masque celle du parent : le moteur la retient puis l’ignore', () => {
    const states = parseStates({
      root: { layoutOverrides: { activePage: 4 } },
      child: { parentId: 'root', layoutOverrides: { activePage: -1 } },
    })
    expect(mergedLayoutOverrides(states, 'child').activePage).toBe(-1)
  })
})
