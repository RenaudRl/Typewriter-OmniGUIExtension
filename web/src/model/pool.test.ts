import { describe, expect, test } from 'vitest'
import {
  expandItemPositions,
  isKnownPoolCase,
  normalizeRepeatedButtonType,
  parsePool,
  serializePool,
  type PoolItem,
} from './pool'

describe('parsePool', () => {
  test('normalise la forme héritée en tableau vers {case, value}', () => {
    expect(parsePool([['simple', { id: 'main' }]])).toEqual([
      { case: 'simple', value: { id: 'main' } },
    ])
  })

  test('conserve intacts les champs qu’il ne connaît pas', () => {
    const pool = parsePool([{ case: 'scrollable', value: { id: 'list', innerId: 'cell', futureField: 42 } }])
    expect(pool[0].value.futureField).toBe(42)
  })

  test('rend un tableau vide quand la source n’est pas un tableau', () => {
    expect(parsePool(null)).toEqual([])
  })

  test('garde un layout dont le cas est inconnu de l’éditeur', () => {
    // Le rejeter le supprimait à la sauvegarde : `serializePool` réécrit le pool à partir des seuls
    // éléments retenus. Un cas inconnu vient d'une extension plus récente, pas d'une donnée cassée.
    const raw = [{ case: 'cas_dune_extension_future', value: { id: 'x', payload: 1 } }]
    expect(serializePool(parsePool(raw))).toEqual(raw)
  })

  test('écarte un élément sans cas exploitable', () => {
    expect(parsePool([{ case: '', value: {} }, { value: {} }, 42])).toEqual([])
  })

  test('connaît le cas leaderboard', () => {
    expect(isKnownPoolCase('leaderboard')).toBe(true)
    expect(isKnownPoolCase('cas_dune_extension_future')).toBe(false)
  })
})

describe('serializePool', () => {
  test('refait un aller-retour sans perte sur les champs non édités', () => {
    const raw = [{ case: 'paginated', value: { id: 'p', items: [{ x: 1, y: 2, buttonType: 'QUEST_SLOT' }] } }]
    expect(serializePool(parsePool(raw))).toEqual(raw)
  })
})

/** Les positions doivent reproduire exactement la répétition du builder Kotlin. */
describe('expandItemPositions', () => {
  test('rend la seule position d’origine sans direction', () => {
    expect(expandItemPositions({ x: 3, y: 2 })).toEqual([{ x: 3, y: 2 }])
  })

  test('répète vers la droite avec l’écart demandé', () => {
    expect(expandItemPositions({ x: 0, y: 0, direction: 'right', count: 3, gap: 2 })).toEqual([
      { x: 0, y: 0 }, { x: 2, y: 0 }, { x: 4, y: 0 },
    ])
  })

  test('un écart de 0 avance d’un slot au lieu d’empiler les copies sur l’origine', () => {
    // L'éditeur sérialise un champ non touché en 0. Un pas de 0 rendait ici sept marqueurs sur
    // (1,1) — le chevauchement signalé à l'auteur venait de l'aperçu, pas de son menu.
    expect(expandItemPositions({ x: 1, y: 1, direction: 'right', count: 3, gap: 0 })).toEqual([
      { x: 1, y: 1 }, { x: 2, y: 1 }, { x: 3, y: 1 },
    ])
  })

  test('répète vers la gauche en décroissant', () => {
    expect(expandItemPositions({ x: 4, y: 1, direction: 'left', count: 3 })).toEqual([
      { x: 4, y: 1 }, { x: 3, y: 1 }, { x: 2, y: 1 },
    ])
  })

  test('empile les rangées supplémentaires demandées par repeatY', () => {
    expect(expandItemPositions({ x: 0, y: 0, direction: 'right', count: 2, repeatY: 2 })).toEqual([
      { x: 0, y: 0 }, { x: 1, y: 0 },
      { x: 0, y: 1 }, { x: 1, y: 1 },
    ])
  })

  test('traite un count nul ou négatif comme une répétition unique', () => {
    expect(expandItemPositions({ x: 1, y: 1, direction: 'down', count: 0 })).toEqual([{ x: 1, y: 1 }])
  })

  test('traite une direction inconnue comme une absence de répétition, comme le serveur', () => {
    const item = { x: 2, y: 5, count: 4 } as PoolItem
    ;(item as Record<string, unknown>).direction = 'diagonal'
    expect(expandItemPositions(item)).toEqual([{ x: 2, y: 5 }])
  })
})

describe('normalizeRepeatedButtonType', () => {
  test('retire l’index explicite d’un slot répété', () => {
    const item = { x: 0, y: 0, direction: 'right' as const, count: 3, buttonType: 'QUEST_SLOT#3' }
    expect(normalizeRepeatedButtonType(item).buttonType).toBe('QUEST_SLOT')
  })

  test('laisse intact un slot non répété', () => {
    const item = { x: 0, y: 0, buttonType: 'QUEST_SLOT#3' }
    expect(normalizeRepeatedButtonType(item).buttonType).toBe('QUEST_SLOT#3')
  })

  test('ne touche pas un dièse qui n’introduit pas un index', () => {
    const item = { x: 0, y: 0, direction: 'right' as const, count: 2, buttonType: 'SHOP#page' }
    expect(normalizeRepeatedButtonType(item).buttonType).toBe('SHOP#page')
  })
})
