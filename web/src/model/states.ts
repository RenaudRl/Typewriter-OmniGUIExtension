import { z } from 'zod'
import { CAPABILITY_THREE_VALUED_STATES, hasCapability, isPublicProfile } from '../net/health'

/**
 * Menu state model, mirroring the backend `MenuStateDefinition` /
 * `LayerOverride` (states/MenuState.kt) and the `_gui_states` JSON layout
 * read by MenuStateLoader.kt.
 *
 * Conditions are edited for the `fact`/`always` types; composite types
 * (and/or/not) are preserved untouched as JSON but evaluated like the engine does.
 */

export const LayerOverrideSchema = z.object({
  visible: z.boolean().optional(),
  src: z.string().optional(),
  unicode: z.string().optional(),
  text: z.string().optional(),
  color: z.string().optional(),
  x: z.number().optional(),
  y: z.number().optional(),
  width: z.number().optional(),
  height: z.number().optional(),
  opacity: z.number().optional(),
  material: z.string().optional(),
  customModelData: z.number().int().optional(),
  amount: z.number().int().optional(),
  lore: z.array(z.string()).optional(),
}).passthrough()
export type LayerOverride = z.infer<typeof LayerOverrideSchema>

export const FactConditionSchema = z.object({
  type: z.literal('fact'),
  factKey: z.string().catch(''),
  // Absent or null = EQ. Any other non-text (`7`) is kept as its text: OmniGUI's engine reads it as an
  // unreadable operator (three-valued), the inherited one still falls back on EQ, as it always did.
  operator: z.string().catch(({ input }) => (input === undefined || input === null ? 'EQ' : String(input))),
  value: z.number().catch(0),
})
export type FactCondition = z.infer<typeof FactConditionSchema>

/** Loose condition: fact conditions are editable, everything else is opaque. */
export const ConditionSchema = z.union([FactConditionSchema, z.record(z.string(), z.unknown())])
export type StateCondition = z.infer<typeof ConditionSchema>

/** Absent, `null` ou invalide → `undefined`, sans faire échouer l'objet englobant. */
function lenient<T extends z.ZodTypeAny>(schema: T) {
  return schema.nullish().catch(undefined).transform((value): z.output<T> | undefined => value ?? undefined)
}

/** `SubStateDefinition` : lu à la volée, la liste brute reste intacte pour l'enregistrement. */
const SubStateSchema = z.object({
  conditions: z.array(ConditionSchema).catch([]),
  layerOverrides: z.record(z.string(), LayerOverrideSchema).catch({}),
})

export const MenuStateSchema = z.object({
  id: z.string(),
  name: z.string().catch(''),
  description: z.string().catch(''),
  parentId: z.string().nullish(),
  priority: z.number().catch(0),
  conditions: z.array(ConditionSchema).catch([]),
  layerOverrides: z.record(z.string(), LayerOverrideSchema).catch({}),
  // Champ par champ, comme `MenuStateLoader` : un `null` ou une valeur invalide n'efface que son
  // champ. Un seul `.catch({})` sur l'objet jetait aussi les deux autres. `activePage` négatif est
  // gardé : le moteur le retient comme le plus proche, puis l'ignore (`takeIf { it >= 0 }`).
  layoutOverrides: z.object({
    visibleSlots: lenient(z.array(z.number().int())),
    hiddenSlots: lenient(z.array(z.number().int())),
    activePage: lenient(z.number().int()),
  }).catch({}),
  subStates: z.array(z.unknown()).catch([]),
}).passthrough()
export type MenuState = z.infer<typeof MenuStateSchema>

export const StatesMapSchema = z.record(z.string(), MenuStateSchema).catch({})
export type StatesMap = z.infer<typeof StatesMapSchema>

export const FetchMenuStatesResponseSchema = z.object({
  success: z.boolean(),
  states: z.record(z.string(), z.unknown()).catch({}),
  message: z.string().optional(),
})

export const OPERATORS = ['EQ', 'NEQ', 'GT', 'LT', 'GTE', 'LTE', 'CONTAINS', 'HAS_PERMISSION'] as const

export function newMenuState(id: string, name: string): MenuState {
  return {
    id,
    name,
    description: '',
    parentId: null,
    priority: 0,
    conditions: [],
    layerOverrides: {},
    layoutOverrides: {},
    subStates: [],
  }
}

/**
 * Resolves the inheritance chain for a state (root parent first).
 * Cycles are cut silently.
 */
export function stateChain(states: StatesMap, stateId: string): MenuState[] {
  const chain: MenuState[] = []
  const seen = new Set<string>()
  let current: MenuState | undefined = states[stateId]
  while (current && !seen.has(current.id)) {
    seen.add(current.id)
    chain.unshift(current)
    current = current.parentId ? states[current.parentId] : undefined
  }
  return chain
}

// Sans zéro de tête : le moteur cherche `"$x:$y"` et `"$index"` tels que Kotlin les écrit.
const SLOT_OVERRIDE_KEY = /^(0|[1-9]\d*)(:(0|[1-9]\d*))?$/

/**
 * Vrai quand le moteur applique l'override de clé [key] : `x:y` ou index de slot
 * (`StateAwareLayout.applyOverrides`). Toute autre clé est un id de calque décoratif : le titre est
 * compilé une fois, jamais recomposé par état, donc l'override n'a aucun effet en jeu (S-11) — et
 * l'aperçu ne doit pas le montrer. `StateGraphValidator` émet le même avertissement côté serveur.
 */
export function overrideTakesEffect(key: string): boolean {
  return SLOT_OVERRIDE_KEY.test(key)
}

/**
 * Merges coordinate-keyed runtime slot overrides in the same precedence order as Kotlin
 * (`StateAwareLayout`) : ancestors first, then the state, then its matching sub-states. A later
 * override replaces the whole entry for its key.
 *
 * Sub-states are those of the active state only, kept when they declare conditions and all pass
 * (`StateEvaluator.resolveActiveSubStates`). Without a player, none is evaluated.
 */
export function mergedSlotOverrides(
  states: StatesMap,
  stateId: string | null,
  player?: TestPlayer,
  semantics: StateSemantics = currentStateSemantics(),
): Record<string, LayerOverride> {
  if (!stateId || !states[stateId]) return {}
  const merged = stateChain(states, stateId).reduce<Record<string, LayerOverride>>((acc, state) => {
    Object.assign(acc, state.layerOverrides)
    return acc
  }, {})
  if (player) {
    for (const raw of states[stateId].subStates) {
      const sub = SubStateSchema.safeParse(raw)
      if (!sub.success || sub.data.conditions.length === 0) continue
      if (sub.data.conditions.every((condition) => evaluateCondition(condition, player, semantics))) {
        Object.assign(merged, sub.data.layerOverrides)
      }
    }
  }
  return merged
}

/** Merges layout visibility/page overrides in the same precedence order as Kotlin. */
export function mergedLayoutOverrides(states: StatesMap, stateId: string | null): MenuState['layoutOverrides'] {
  if (!stateId || !states[stateId]) return {}
  const merged: MenuState['layoutOverrides'] = {}
  // Le plus proche de l'état actif gagne, champ par champ (`firstNotNullOfOrNull` sur la chaîne
  // inversée) : parcourir de la racine vers l'enfant et écraser revient au même.
  for (const state of stateChain(states, stateId)) {
    if (state.layoutOverrides.visibleSlots !== undefined) merged.visibleSlots = state.layoutOverrides.visibleSlots
    if (state.layoutOverrides.hiddenSlots !== undefined) merged.hiddenSlots = state.layoutOverrides.hiddenSlots
    if (state.layoutOverrides.activePage !== undefined) merged.activePage = state.layoutOverrides.activePage
  }
  return merged
}

/** A simulated test player, for live state evaluation in the editor's nav mode. */
export interface TestPlayer {
  facts: Record<string, number>
  permissions: string[]
}

/**
 * How a condition that cannot be decided counts (unknown fact, unreadable operator, `HAS_PERMISSION`
 * without a key). `stateCases.json` is the contract of `threeValued`; `legacy` is the inherited BTC
 * editor, which reads such a condition as the old engine did and which stays untouched.
 *
 * - `legacy`: an unknown fact is 0, an unknown operator is `EQ`, a `HAS_PERMISSION` without a key lets
 *   everyone in; `and`/`or` count an unreadable child as false.
 * - `threeValued`: those conditions are neither true nor false, `not` does not invert them, and `and`/`or`
 *   keep Kleene's logic (a false child decides an `and`, a true child an `or`). A condition left
 *   undecided counts as false.
 */
export type StateSemantics = 'legacy' | 'threeValued'

/** `threeValued` only for a host that announces `states.three-valued`; every other profile stays `legacy`. */
export function currentStateSemantics(): StateSemantics {
  return isPublicProfile() && hasCapability(CAPABILITY_THREE_VALUED_STATES) ? 'threeValued' : 'legacy'
}

type Operator = (typeof OPERATORS)[number]

const OPERATOR_SYMBOLS: Readonly<Record<string, Operator>> = {
  '=': 'EQ', '!=': 'NEQ', '>': 'GT', '<': 'LT', '>=': 'GTE', '<=': 'LTE',
}

/**
 * `MenuStateLoader` : un opérateur absent, nul ou blanc est `EQ` ; un nom (sans casse) ou un symbole connu
 * se lit ; tout autre texte, ou une valeur qui n'est pas du texte, est illisible (`undefined`).
 */
export function readOperator(key: unknown): Operator | undefined {
  if (key === undefined || key === null) return 'EQ'
  if (typeof key !== 'string') return undefined
  if (key.trim() === '') return 'EQ'
  const named = OPERATORS.find((operator) => operator === key.toUpperCase())
  return named ?? (Object.hasOwn(OPERATOR_SYMBOLS, key) ? OPERATOR_SYMBOLS[key] : undefined)
}

function isConditionNode(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null
}

type Answer = boolean | undefined

function allOf(answers: Answer[], semantics: StateSemantics): Answer {
  if (semantics === 'legacy') return answers.every((answer) => answer === true)
  if (answers.includes(false)) return false
  return answers.includes(undefined) ? undefined : true
}

function anyOf(answers: Answer[], semantics: StateSemantics): Answer {
  if (semantics === 'legacy') return answers.some((answer) => answer === true)
  if (answers.includes(true)) return true
  return answers.includes(undefined) ? undefined : false
}

/**
 * Évalue une condition comme `StateEvaluator.kt` (le moteur fait foi, table `stateCases.json`).
 *
 * `undefined` : condition illisible (type absent ou inconnu, `not` sans condition lisible). Elle est
 * fausse (fail-closed, `MenuStateLoader`) et `not` ne l'inverse pas ; `and`/`or` la comptent selon
 * [semantics] (voir [StateSemantics]).
 */
function evaluateNode(condition: unknown, player: TestPlayer, semantics: StateSemantics): Answer {
  if (!isConditionNode(condition)) return undefined
  const children = () => childrenOf(condition).map((child) => evaluateNode(child, player, semantics))
  switch (condition.type) {
    case 'always':
      return true
    case 'fact':
      return evaluateFact(condition as FactCondition, player, semantics)
    case 'and':
      return allOf(children(), semantics)
    case 'or':
      return anyOf(children(), semantics)
    case 'not': {
      const inner = evaluateNode(condition.condition, player, semantics)
      return inner === undefined ? undefined : !inner
    }
    default:
      return undefined
  }
}

function childrenOf(condition: Record<string, unknown>): unknown[] {
  return Array.isArray(condition.conditions) ? condition.conditions : []
}

function evaluateCondition(condition: StateCondition, player: TestPlayer, semantics: StateSemantics): boolean {
  return evaluateNode(condition, player, semantics) === true
}

function evaluateFact(fact: FactCondition, player: TestPlayer, semantics: StateSemantics): Answer {
  const strict = semantics === 'threeValued'
  const read = readOperator(fact.operator)
  if (read === undefined && strict) return undefined
  const operator = read ?? 'EQ'
  // Le moteur lit la valeur en entier (`(value as? Number)?.toInt() ?: 0`) : 2.7 vaut 2, un texte
  // (`"5"`) vaut 0. Les conditions imbriquées (and/or/not) arrivent brutes, sans passer par le schéma.
  const expected = typeof fact.value === 'number' ? Math.trunc(fact.value) : 0
  // Comme `expected`, la clé d'une condition imbriquée arrive brute : une valeur qui n'est pas du texte
  // (`5`, `null`, un objet) vaut une clé absente.
  const factKey = typeof fact.factKey === 'string' ? fact.factKey : ''
  if (operator === 'HAS_PERMISSION') {
    // Clé vide : l'ancien moteur n'y mettait aucune porte (`PermissionGate`), pour tout le monde ; le nouveau
    // ne sait pas quoi décider et refuse.
    if (factKey.trim() === '') return strict ? undefined : true
    return player.permissions.includes(factKey)
  }
  const known = Object.hasOwn(player.facts, factKey) ? player.facts[factKey] : undefined
  if (known === undefined && strict) return undefined
  // CONTAINS : sous-chaîne de la décimale du fact ; un fact inconnu échoue (il ne vaut pas 0 ici).
  if (operator === 'CONTAINS') return known !== undefined && String(known).includes(String(expected))
  // Un fact inconnu vaut 0, comme un fact non renseigné dans Typewriter.
  const actual = known ?? 0
  switch (operator) {
    case 'NEQ':
      return actual !== expected
    case 'GT':
      return actual > expected
    case 'LT':
      return actual < expected
    case 'GTE':
      return actual >= expected
    case 'LTE':
      return actual <= expected
    default:
      return actual === expected
  }
}

/**
 * Picks the state that applies for a test player: among states whose every
 * condition passes, the highest priority wins (ties → first by id). Returns
 * null when none match (base layout shown).
 */
export function evaluateActiveState(
  states: StatesMap,
  player: TestPlayer,
  semantics: StateSemantics = currentStateSemantics(),
): string | null {
  let winner: MenuState | null = null
  for (const state of Object.values(states)) {
    const passes = state.conditions.every((condition) => evaluateCondition(condition, player, semantics))
    if (!passes) continue
    if (!winner || state.priority > winner.priority) winner = state
  }
  return winner?.id ?? null
}

/** Parses the raw `_gui_states` payload, dropping malformed states. */
export function parseStates(raw: Record<string, unknown>): StatesMap {
  const states: StatesMap = {}
  for (const [id, value] of Object.entries(raw)) {
    const parsed = MenuStateSchema.safeParse({ id, ...(typeof value === 'object' && value !== null ? value : {}) })
    if (parsed.success) states[id] = parsed.data
    else console.warn('[states] Dropped malformed state:', id, parsed.error.issues[0]?.message)
  }
  return states
}
