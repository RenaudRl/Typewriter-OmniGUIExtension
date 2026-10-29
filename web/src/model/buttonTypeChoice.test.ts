import { describe, expect, it } from 'vitest'
import type { ButtonTypeContribution } from '../protocol/messages'
import {
  FREE_ID,
  UNREGISTERED_OPTION,
  applyOptionValue,
  optionValue,
  parseOptionValue,
  resolveButtonTypeSelection,
  selectionOptionValue,
} from './buttonTypeChoice'

const type = (id: string) => ({
  id, label: id, description: '', repeatable: false, indexed: false, parameterized: false, category: 'general',
})
const contribution = (prefix: string, ids: string[], freeForm = false): ButtonTypeContribution => ({
  extensionId: prefix, displayName: prefix, prefix, freeForm, types: ids.map(type),
})

const codex = contribution('codex_button:', ['QUEST', 'DIMENSION'])
const views = contribution('view:', [], true)
const shop = contribution('shop_button:', ['QUEST'])
const registry = [codex, views, shop]

describe('resolveButtonTypeSelection', () => {
  it('rattache un type déclaré à la contribution de son préfixe, index et paramètre compris', () => {
    const selection = resolveButtonTypeSelection(registry, 'QUEST#3', 'shop_button:')
    expect(selection).toMatchObject({ mode: 'typed', contribution: shop })
    expect(resolveButtonTypeSelection(registry, 'DIMENSION:skills', 'codex_button:')).toMatchObject({
      mode: 'typed', contribution: codex,
    })
  })

  it('reconnaît sans préfixe un type décrit par une contribution quelconque', () => {
    expect(resolveButtonTypeSelection(registry, 'QUEST', undefined)).toMatchObject({ mode: 'typed' })
  })

  it("n'ouvre l'id libre que sous une contribution qui déclare freeForm", () => {
    expect(resolveButtonTypeSelection(registry, 'weapons', 'view:')).toEqual({ mode: 'free', contribution: views })
    expect(resolveButtonTypeSelection(registry, undefined, 'view:')).toEqual({ mode: 'free', contribution: views })
    // Régression : la première contribution venue prêtait son freeForm à un slot sans préfixe.
    expect(resolveButtonTypeSelection([views, codex], 'OTHER', undefined)).toEqual({ mode: 'unregistered' })
    expect(resolveButtonTypeSelection(registry, 'OTHER', 'codex_button:')).toEqual({ mode: 'unregistered' })
  })

  it('rend « aucun » pour un slot statique', () => {
    expect(resolveButtonTypeSelection(registry, undefined, undefined)).toEqual({ mode: 'none' })
    expect(resolveButtonTypeSelection(registry, undefined, 'codex_button:')).toEqual({ mode: 'none' })
  })
})

describe('valeurs du sélecteur', () => {
  it('fait l’aller-retour même quand le préfixe contient le séparateur', () => {
    expect(parseOptionValue(optionValue('a|b:', 'QUEST'))).toEqual({ prefix: 'a|b:', typeId: 'QUEST' })
    expect(parseOptionValue('')).toBeNull()
    expect(parseOptionValue('[oops')).toBeNull()
  })

  it('désigne chaque mode par une valeur distincte', () => {
    expect(selectionOptionValue({ mode: 'none' })).toBe('')
    expect(selectionOptionValue({ mode: 'unregistered' })).toBe(UNREGISTERED_OPTION)
    expect(selectionOptionValue({ mode: 'free', contribution: views })).toBe(optionValue('view:', FREE_ID))
  })

  it('applique un choix : type nu, id libre conservé sous le même préfixe, ou aucun', () => {
    expect(applyOptionValue(optionValue('codex_button:', 'QUEST'), { buttonType: 'X#2', buttonPrefix: 'view:' }))
      .toEqual({ buttonType: 'QUEST', buttonPrefix: 'codex_button:' })
    expect(applyOptionValue(optionValue('view:', FREE_ID), { buttonType: 'weapons', buttonPrefix: 'view:' }))
      .toEqual({ buttonType: 'weapons', buttonPrefix: 'view:' })
    expect(applyOptionValue(optionValue('view:', FREE_ID), { buttonType: 'QUEST', buttonPrefix: 'codex_button:' }))
      .toEqual({ buttonType: undefined, buttonPrefix: 'view:' })
    expect(applyOptionValue('', { buttonType: 'QUEST' })).toEqual({ buttonType: undefined, buttonPrefix: undefined })
    expect(applyOptionValue(UNREGISTERED_OPTION, { buttonType: 'OTHER' })).toBeNull()
  })
})
