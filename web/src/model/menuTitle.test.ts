import { describe, expect, test } from 'vitest'
import { compilationOwnsTitle } from './menuTitle'

describe('propriété du titre après suppression des textures', () => {
  const vide = { title: '', titleEscaped: '', elementCount: 0 }
  const receipt = { _compiled_font_providers: [{ assetId: 'a' }] }

  test('un titre déjà compilé suit une compilation devenue vide', () => {
    expect(compilationOwnsTitle(receipt, vide)).toBe(true)
  })

  test('un titre écrit à la main survit à une compilation vide', () => {
    expect(compilationOwnsTitle({ title: '<gold>Boutique' }, vide)).toBe(false)
  })

  test('une compilation qui produit quelque chose l’emporte toujours', () => {
    expect(compilationOwnsTitle({ title: 'écrit' }, { title: 'x', titleEscaped: 'x', elementCount: 2 }))
      .toBe(true)
  })

  test('un reçu vide est un reçu : un titre sans fournisseur de police suit aussi la compilation', () => {
    expect(compilationOwnsTitle({ _compiled_font_providers: [] }, vide)).toBe(true)
  })

  test('sans reçu, aucune autorité même si le titre est vide', () => {
    expect(compilationOwnsTitle({ title: '' }, vide)).toBe(false)
  })

  test('sans compilation, rien ne change', () => {
    expect(compilationOwnsTitle(receipt, null)).toBe(false)
  })
})

import { effectiveTitle, storedTitle } from './menuTitle'

const compiled = (title: string, elementCount: number) => ({
  title,
  titleEscaped: title.replace('', '\\uE801'),
  elementCount,
})

describe('storedTitle', () => {
  test('lit `title` pour une entrée open_gui', () => {
    expect(storedTitle({ title: '<red>Forge' })).toBe('<red>Forge')
  })

  test('lit `inventoryTitle` pour une entrée d’extension', () => {
    expect(storedTitle({ inventoryTitle: '<#FFFFFF>{breadcrumb}' })).toBe('<#FFFFFF>{breadcrumb}')
  })

  test('`title` prime quand les deux existent', () => {
    expect(storedTitle({ title: '<red>A', inventoryTitle: '<blue>B' })).toBe('<red>A')
  })

  test('un `title` vide ne masque pas `inventoryTitle`', () => {
    expect(storedTitle({ title: '', inventoryTitle: '<blue>B' })).toBe('<blue>B')
  })

  test('une entrée sans titre rend une chaîne vide', () => {
    expect(storedTitle({})).toBe('')
    expect(storedTitle(undefined)).toBe('')
  })
})

describe('effectiveTitle', () => {
  test('la compilation des calques prime quand elle a produit des éléments', () => {
    const result = effectiveTitle({ title: '<red>Stocké' }, compiled('<shift:12>', 1))
    expect(result.raw).toBe('<shift:12>')
    expect(result.display).toBe('<shift:12>\\uE801')
    expect(result.fromLayers).toBe(true)
  })

  test('une compilation sans élément ne remplace pas le titre stocké', () => {
    const result = effectiveTitle({ title: '<red>Stocké' }, compiled('', 0))
    expect(result.raw).toBe('<red>Stocké')
    expect(result.fromLayers).toBe(false)
  })

  test('sans compilation, le titre stocké est rendu tel quel', () => {
    expect(effectiveTitle({ inventoryTitle: '<blue>B' }, null)).toEqual({
      raw: '<blue>B',
      display: '<blue>B',
      fromLayers: false,
    })
  })
})
