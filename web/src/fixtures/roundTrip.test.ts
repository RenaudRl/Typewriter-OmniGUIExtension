import { describe, expect, test } from 'vitest'
import { parseLayers } from '../model/layers'
import { parsePool, serializePool } from '../model/pool'
import { parseStates } from '../model/states'

/**
 * Fixtures extraites des pages Typewriter du serveur BTC : une entrée de menu réelle par type,
 * pour les extensions du manifeste de parité. Elles ne sont ni écrites à la main ni simplifiées,
 * de sorte qu'un champ que l'éditeur ne sait pas relire apparaisse ici et non en production.
 */
// `stateCases.json` et sa variante à trois valeurs sont des tables de cas partagées avec le moteur, pas des entrées de menu.
const modules = import.meta.glob<Record<string, unknown>>(['./*.json', '!./stateCases*.json'], { eager: true, import: 'default' })

const fixtures = Object.entries(modules).map(([path, entry]) => ({
  type: path.replace(/^\.\//, '').replace(/\.json$/, ''),
  entry,
}))

test('le jeu de fixtures couvre les entrées de menu du manifeste', () => {
  expect(fixtures.length).toBeGreaterThanOrEqual(21)
})

describe.each(fixtures)('$type', ({ entry }: (typeof fixtures)[number]) => {
  const rawPool: unknown[] = Array.isArray(entry.layoutPool) ? entry.layoutPool : []

  test('aucun élément du layoutPool n’est perdu à la lecture', () => {
    expect(parsePool(rawPool)).toHaveLength(rawPool.length)
  })

  test('la sérialisation du layoutPool est idempotente', () => {
    const once = serializePool(parsePool(rawPool))
    const twice = serializePool(parsePool(once))
    expect(twice).toEqual(once)
  })

  test('chaque layout conserve toutes ses clés d’origine', () => {
    const parsed = parsePool(rawPool)
    rawPool.forEach((element, index) => {
      const source = Array.isArray(element) ? element[1] : (element as { value?: unknown }).value
      if (typeof source !== 'object' || source === null) return
      const keptKeys = Object.keys(parsed[index].value)
      expect(keptKeys.sort()).toEqual(Object.keys(source).sort())
    })
  })

  test('aucun calque visuel n’est perdu à la lecture', () => {
    const rawLayers = Array.isArray(entry._visual_layers) ? entry._visual_layers : []
    expect(parseLayers(rawLayers)).toHaveLength(rawLayers.length)
  })

  test('aucun état de menu n’est perdu à la lecture', () => {
    const rawStates = typeof entry._gui_states === 'object' && entry._gui_states !== null
      ? (entry._gui_states as Record<string, unknown>)
      : {}
    expect(Object.keys(parseStates(rawStates))).toHaveLength(Object.keys(rawStates).length)
  })
})
