import { describe, expect, test } from 'vitest'
import { EMPTY_ITEM, readItem, storagePlaceholderMaterial } from './itemComponents'

/** Forme réelle relevée dans `btc_menu_cosmetics.json`. */
const ONGLET_CATEGORIE = {
  case: 'custom_item',
  value: {
    components: [
      { case: 'material', value: { material: 'PAPER' } },
      { case: 'item_name', value: { name: '<!italic><#FFA640>Casques' } },
      {
        case: 'lore',
        value: { lore: '<!italic><#4DA6FF> Debloques : 3/12\n<!italic><#FFD24D> Clic gauche' },
      },
    ],
  },
}

describe('readItem', () => {
  test('le matériau remonte en majuscules', () => {
    expect(readItem(ONGLET_CATEGORIE).material).toBe('PAPER')
  })

  test('le nom vient du composant `item_name`, pas d’un champ du slot', () => {
    expect(readItem(ONGLET_CATEGORIE).displayName).toBe('Casques')
  })

  test('le lore se découpe sur les sauts de ligne', () => {
    expect(readItem(ONGLET_CATEGORIE).lore).toEqual(['Debloques : 3/12', 'Clic gauche'])
  })

  test('sans composant de quantité, la quantité vaut un', () => {
    expect(readItem(ONGLET_CATEGORIE).amount).toBe(1)
  })

  test('le composant `amount` fixe la quantité', () => {
    const item = { case: 'custom_item', value: { components: [{ case: 'amount', value: { amount: 16 } }] } }
    expect(readItem(item).amount).toBe(16)
  })

  test('`glint_override` allume l’effet brillant', () => {
    const item = {
      case: 'custom_item',
      value: { components: [{ case: 'glint_override', value: { hasGlint: true } }] },
    }
    expect(readItem(item).glint).toBe(true)
  })

  test('un enchantement suffit à allumer l’effet brillant', () => {
    const item = {
      case: 'custom_item',
      value: { components: [{ case: 'enchantment', value: { enchantments: { sharpness: 1 } } }] },
    }
    expect(readItem(item).glint).toBe(true)
  })

  test('un item d’un autre plugin donne sa clé plutôt qu’un matériau', () => {
    expect(readItem({ case: 'btc_item', value: { itemId: 'craftengine:ruby' } })).toMatchObject({
      material: '',
      modelKey: 'craftengine:ruby',
    })
  })

  test('un item sérialisé montre son matériau', () => {
    expect(readItem({ case: 'serialized_item', value: { material: 'WHEAT', name: 'WHEAT', bytes: '' } }))
      .toMatchObject({ material: 'WHEAT', displayName: '' })
  })

  test('une valeur dynamique ne prétend pas être une valeur', () => {
    const item = {
      case: 'custom_item',
      value: { components: [{ case: 'material', value: { material: { placeholder: '%x%' } } }] },
    }
    expect(readItem(item).material).toBe('')
  })

  test('un composant inconnu est ignoré sans casser les autres', () => {
    const item = {
      case: 'custom_item',
      value: {
        components: [
          { case: 'jamais_vu', value: { quoi: 1 } },
          { case: 'material', value: { material: 'STONE' } },
        ],
      },
    }
    expect(readItem(item).material).toBe('STONE')
  })

  test('le custom model data remonte, pour que l’aperçu signale ce qu’il ne résout pas (R-03)', () => {
    const withCmd = (customModelData: unknown) => ({
      case: 'custom_item',
      value: { components: [{ case: 'custom_model_data', value: { customModelData } }] },
    })
    expect(readItem(withCmd({ case: 'legacy_int', value: { value: 20235 } })).customModelData).toBe('20235')
    // 0 retire le CMD (`LegacyCustomModelData.apply`) : rien à signaler.
    expect(readItem(withCmd({ case: 'legacy_int', value: { value: 0 } })).customModelData).toBe('')
    // Les autres formes nomment leur type : le nombre n'existe pas.
    expect(readItem(withCmd({ case: 'string_array', value: { value: ['a'] } })).customModelData).toBe('string_array')
    expect(readItem(ONGLET_CATEGORIE).customModelData).toBe('')
  })

  test('un item absent donne le résumé vide', () => {
    expect(readItem(undefined)).toEqual(EMPTY_ITEM)
  })

  test('la tête de joueur porte son propriétaire', () => {
    const item = {
      case: 'custom_item',
      value: { components: [{ case: 'player_head', value: { owner: 'Notch' } }] },
    }
    expect(readItem(item).headOwner).toBe('Notch')
  })
})

describe('storagePlaceholderMaterial', () => {
  test('une case sans placeholder est vide, comme en jeu (StorageLayout : AIR)', () => {
    expect(storagePlaceholderMaterial({})).toBe('AIR')
  })

  test('le placeholder posé est celui que le moteur peint', () => {
    const pane = { case: 'custom_item', value: { components: [{ case: 'material', value: { material: 'gray_stained_glass_pane' } }] } }
    expect(storagePlaceholderMaterial({ placeholder: pane })).toBe('GRAY_STAINED_GLASS_PANE')
  })
})
