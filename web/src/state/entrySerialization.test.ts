import { describe, expect, it } from 'vitest'
import {
  buildMenuData,
  diffUnmanagedEntryFields,
  escapePatchToken,
  ownersOf,
  type SerializableDoc,
} from './entrySerialization'
import type { GuiMenuInfo } from '../protocol/messages'
import { parsePool } from '../model/pool'

/**
 * Ce que ces fonctions produisent est écrit sur le disque du serveur. Une perte de champ ne se voit
 * pas au moment de la sauvegarde : elle se découvre quand une extension cesse de fonctionner.
 */

const menu = (overrides: Partial<GuiMenuInfo> = {}): GuiMenuInfo =>
  ({
    entryId: 'menu_1',
    name: 'Menu',
    pageId: 'page_1',
    type: 'open_gui',
    containerType: 'CHEST_6_ROW',
    layers: [],
    layoutPool: [],
    ...overrides,
  }) as GuiMenuInfo

const doc = (overrides: Partial<SerializableDoc> = {}): SerializableDoc => ({
  rawEntry: {},
  layers: [],
  pool: [],
  states: {},
  statesStatus: 'pending',
  mainLayoutId: null,
  settings: {
    containerType: null,
    guiType: null,
    size: null,
    autoRefreshTicks: null,
    baseMenuId: null,
  },
  ...overrides,
})

describe('buildMenuData', () => {
  it('conserve un champ d extension que l éditeur ne connaît pas', () => {
    const result = buildMenuData(menu(), doc({ rawEntry: { customExtensionField: { deep: [1, 2] } } }))
    expect(result.customExtensionField).toEqual({ deep: [1, 2] })
  })

  it('conserve une valeur hors liste que l éditeur ne sait pas dessiner', () => {
    const pool = parsePool([
      { case: 'inconnu_du_moteur', value: { id: 'futur', editorId: 'e1' } },
      { case: 'scrollable', value: { id: 'grid', editorId: 'e2', innerId: 'absent' } },
    ])
    const result = buildMenuData(
      menu(),
      doc({
        pool,
        rawEntry: {
          views: [{ id: 'v1', frames: { cadre_inconnu: 'layout_inconnu' } }],
          animation: { easing: 'bounce_out_of_nowhere' },
        },
      }),
    )
    const cases = (result.layoutPool as { case: string }[]).map((element) => element.case)
    expect(cases).toContain('inconnu_du_moteur')
    expect(result.views).toEqual([{ id: 'v1', frames: { cadre_inconnu: 'layout_inconnu' } }])
    expect(result.animation).toEqual({ easing: 'bounce_out_of_nowhere' })
  })

  it('rétablit les noms du format de staging', () => {
    const result = buildMenuData(menu(), doc({ layers: [{ id: 'l1' }] }))
    expect(result.id).toBe('menu_1')
    expect(result._visual_layers).toEqual([{ id: 'l1' }])
    expect(result).not.toHaveProperty('entryId')
  })

  it('retire un réglage vidé au lieu de ressusciter l ancienne valeur', () => {
    const result = buildMenuData(menu(), doc({ rawEntry: { guiType: 'ANVIL', size: '54' } }))
    expect(result).not.toHaveProperty('guiType')
    expect(result).not.toHaveProperty('size')
  })

  it('écrit les réglages posés par les panneaux typés', () => {
    const settings = {
      containerType: 'HOPPER', guiType: 'HOPPER', size: '5', autoRefreshTicks: 20, baseMenuId: 'shell',
    }
    const result = buildMenuData(menu(), doc({ settings }))
    expect(result).toMatchObject({
      containerType: 'HOPPER', guiType: 'HOPPER', size: '5', autoRefreshTicks: 20, baseMenuId: 'shell',
    })
  })

  it('n écrit les états que lorsqu ils ont été chargés', () => {
    expect(buildMenuData(menu(), doc({ states: { a: {} } }))).not.toHaveProperty('_gui_states')
    expect(buildMenuData(menu(), doc({ states: { a: {} }, statesStatus: 'loaded' })))
      .toHaveProperty('_gui_states')
  })

  it('ne remplace pas un titre édité par celui de la liste des menus', () => {
    const result = buildMenuData(menu({ title: 'Depuis la liste' }), doc({ rawEntry: { title: 'Édité' } }))
    expect(result.title).toBe('Édité')
  })

  it('reprend le titre de la liste quand l entrée n en porte aucun', () => {
    expect(buildMenuData(menu({ title: 'Depuis la liste' }), doc()).title).toBe('Depuis la liste')
  })
})

describe('diffUnmanagedEntryFields', () => {
  it('ignore les champs que l éditeur réécrit lui-même', () => {
    expect(diffUnmanagedEntryFields({ layoutPool: [] }, { layoutPool: [{ a: 1 }] })).toEqual([])
  })

  it('ajoute, retire et modifie un champ libre', () => {
    expect(diffUnmanagedEntryFields({}, { extra: 1 })).toEqual([{ op: 'add', path: '/extra', value: 1 }])
    expect(diffUnmanagedEntryFields({ extra: 1 }, {})).toEqual([{ op: 'remove', path: '/extra' }])
    expect(diffUnmanagedEntryFields({ extra: 1 }, { extra: 2 })).not.toEqual([])
  })

  it('échappe les caractères réservés d un chemin de patch', () => {
    expect(escapePatchToken('a/b~c')).toBe('a~1b~0c')
  })
})

describe('ownersOf', () => {
  const template = (entryId: string, ids: string[]) => ({
    entryId,
    layoutPool: ids.map((id) => ({ case: 'simple', value: { id, items: [] } })),
  })

  it('attribue chaque layout au template le plus proche qui le déclare', () => {
    const owners = ownersOf([template('proche', ['shell']), template('lointain', ['shell', 'base'])])
    expect(owners).toEqual({ shell: 'proche', base: 'lointain' })
  })

  it('ne rend rien sans template', () => {
    expect(ownersOf([])).toEqual({})
  })
})
