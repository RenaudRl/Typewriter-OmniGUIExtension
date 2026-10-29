import { describe, expect, it } from 'vitest'
import { currentChoice, isCatalogId, isItemVarShape, searchChoices, withChoice } from './itemChoice'

const vanilla = (material: string, ...rest: unknown[]) => ({
  case: 'custom_item',
  value: { components: [{ case: 'material', value: { material } }, ...rest] },
})
const named = { case: 'item_name', value: { name: '<red>Retour' } }

describe('currentChoice', () => {
  it('lit le matériau d’un custom_item', () => {
    expect(currentChoice(vanilla('ARROW', named))).toEqual({ source: 'vanilla', id: 'ARROW' })
  })

  it('distingue CraftEngine (identifiant à espace de noms) du catalogue BTC', () => {
    expect(currentChoice({ case: 'btc_item', value: { itemId: 'customblock:ruby_ore' } }))
      .toEqual({ source: 'craftengine', id: 'customblock:ruby_ore' })
    expect(currentChoice({ case: 'btc_item', value: { itemId: 'mat_stick' } }))
      .toEqual({ source: 'catalog', id: 'mat_stick' })
  })

  it('lit le matériau d’un serialized_item', () => {
    expect(currentChoice({ case: 'serialized_item', value: { material: 'WHEAT', bytes: '' } }))
      .toEqual({ source: 'vanilla', id: 'WHEAT' })
  })

  it('ne devine rien quand l’item est dynamique ou absent', () => {
    expect(currentChoice(undefined)).toBeNull()
    expect(currentChoice({ case: 'custom_item', value: { components: [named] } })).toBeNull()
    expect(currentChoice({ case: 'btc_item', value: { itemId: { _kind: 'backed', ref: 'v' } } })).toBeNull()
  })
})

describe('withChoice', () => {
  it('remplace le matériau en gardant nom, lore et le reste', () => {
    const next = withChoice(vanilla('ARROW', named), { source: 'vanilla', id: 'PAPER' })
    expect(next).toEqual(vanilla('PAPER', named))
  })

  it('ajoute un composant material à un custom_item qui n’en a pas, en tête', () => {
    const next = withChoice({ case: 'custom_item', value: { components: [named] } }, { source: 'vanilla', id: 'STONE' })
    expect(next).toEqual(vanilla('STONE', named))
  })

  it('crée un custom_item neuf depuis un autre cas', () => {
    expect(withChoice({ case: 'btc_item', value: { itemId: 'mat_stick' } }, { source: 'vanilla', id: 'STONE' }))
      .toEqual(vanilla('STONE'))
  })

  it('désigne un item CraftEngine ou du catalogue par btc_item', () => {
    expect(withChoice(vanilla('ARROW'), { source: 'craftengine', id: 'customblock:ruby_ore' }))
      .toEqual({ case: 'btc_item', value: { itemId: 'customblock:ruby_ore' } })
    expect(withChoice(undefined, { source: 'catalog', id: '  mat_stick ' }))
      .toEqual({ case: 'btc_item', value: { itemId: 'mat_stick' } })
  })

  it('ne modifie pas l’item reçu', () => {
    const original = vanilla('ARROW', named)
    const copy = structuredClone(original)
    withChoice(original, { source: 'vanilla', id: 'PAPER' })
    expect(original).toEqual(copy)
  })
})

describe('searchChoices', () => {
  const pools = {
    materials: ['ARROW', 'STONE', 'SPECTRAL_ARROW', 'STONE_BRICKS'],
    craftEngineItems: ['customblock:ruby_ore', 'btc:arrow_rune'],
  }

  it('cherche dans les deux sources, sans casse, les préfixes d’abord', () => {
    expect(searchChoices(pools, 'arrow', 10)).toEqual([
      { source: 'vanilla', id: 'ARROW' },
      { source: 'craftengine', id: 'btc:arrow_rune' },
      { source: 'vanilla', id: 'SPECTRAL_ARROW' },
    ])
  })

  it('borne le nombre de résultats', () => {
    expect(searchChoices(pools, '', 3)).toHaveLength(3)
  })

  it('ignore un matériau qui n’est pas un item', () => {
    expect(searchChoices({ materials: ['AIR', 'ARROW'], craftEngineItems: [] }, 'a', 10))
      .toEqual([{ source: 'vanilla', id: 'ARROW' }])
  })
})

describe('isCatalogId', () => {
  it('refuse un espace de noms, une majuscule ou le vide', () => {
    expect(isCatalogId(' mat_stick ')).toBe(true)
    expect(isCatalogId('customblock:ruby_ore')).toBe(false)
    expect(isCatalogId('Mat Stick')).toBe(false)
    expect(isCatalogId('  ')).toBe(false)
  })
})

describe('isItemVarShape', () => {
  it('reconnaît un Var<Item> par ses cas', () => {
    expect(isItemVarShape({ kind: 'algebraic', cases: { custom_item: {}, btc_item: {} } })).toBe(true)
    expect(isItemVarShape({ kind: 'algebraic', cases: { simple: {} } })).toBe(false)
    expect(isItemVarShape({ kind: 'primitive' })).toBe(false)
  })
})
