import { describe, expect, it } from 'vitest'
import { EMPTY_REGISTRY } from '../assets/assetRegistry'
import { containerMeta } from '../model/container'
import type { PoolElement } from '../model/pool'
import { projectPool, type ProjectionInput } from './poolProjection'

const material = (name: string) => ({
  case: 'custom_item',
  value: { components: [{ case: 'material', value: { material: name } }] },
})
const item = (name: string, x = 0, y = 0, extra: Record<string, unknown> = {}) => ({ item: material(name), x, y, ...extra })

function input(pool: PoolElement[], overrides: Partial<ProjectionInput> = {}): ProjectionInput {
  return {
    pool,
    inheritedPool: [],
    meta: containerMeta('CHEST_6_ROW'),
    slotCount: 54,
    mainLayoutId: null,
    pagePreview: {},
    scrollPreview: {},
    slotOverrides: {},
    layoutOverrides: {},
    assets: EMPTY_REGISTRY,
    views: [],
    activeViewId: null,
    inheritedOwners: {},
    testPlayer: null,
    hideUnmetSlots: false,
    ...overrides,
  }
}

const cells = (pool: PoolElement[], overrides: Partial<ProjectionInput> = {}) =>
  projectPool(input(pool, overrides)).slots.map((slot) => `${slot.slot}:${slot.material}`)

describe('projectPool', () => {
  it('sans layout principal, montre les layouts simples et flex, jamais les autres', () => {
    const pool = [
      { case: 'simple', value: { id: 's', items: [item('STONE', 1, 0)] } },
      { case: 'flex', value: { id: 'f', items: [item('DIRT')] } },
      { case: 'paginated', value: { id: 'p', items: [item('GOLD_INGOT')] } },
    ] as PoolElement[]
    expect(cells(pool)).toEqual(['1:STONE', '0:DIRT'])
  })

  it('un override d’état remplace nom, lore et quantité de l’item, comme en jeu (R-05)', () => {
    const pool = [{ case: 'simple', value: { id: 's', items: [item('STONE', 4, 1, { displayName: 'base', lore: ['x'] })] } }] as PoolElement[]
    const [slot] = projectPool(input(pool, {
      slotOverrides: { '4:1': { text: '<gold>etat haut', lore: ['<aqua>niveau'], amount: 3, material: 'DIAMOND' } },
    })).slots
    expect([slot.material, slot.displayName, slot.lore, slot.amount]).toEqual(['DIAMOND', '<gold>etat haut', ['<aqua>niveau'], 3])
  })

  it('porte le custom model data de l’item, et celui d’un override d’état, jusqu’à la case (R-03)', () => {
    const cmdItem = {
      case: 'custom_item',
      value: { components: [
        { case: 'material', value: { material: 'PAPER' } },
        { case: 'custom_model_data', value: { customModelData: { case: 'legacy_int', value: { value: 7 } } } },
      ] },
    }
    const pool = [{ case: 'simple', value: { id: 's', items: [
      { item: cmdItem, x: 0, y: 0 },
      item('STONE', 1, 0),
      item('STONE', 2, 0),
    ] } }] as PoolElement[]
    const slots = projectPool(input(pool, { slotOverrides: { '2:0': { customModelData: 9 } } })).slots
    expect(slots.map((slot) => slot.customModelData)).toEqual(['7', '', '9'])
  })

  it('pagine sur toutes les cases quand aucune n’est configurée, sans boutons déclarés', () => {
    const pool = [
      { case: 'paginated', value: { id: 'p', itemsPerPage: 2, items: [item('A'), item('B'), item('C')] } },
    ] as PoolElement[]
    expect(cells(pool, { mainLayoutId: 'p' })).toEqual(['0:A', '1:B'])
    expect(cells(pool, { mainLayoutId: 'p', pagePreview: { p: 1 } })).toEqual(['0:C'])
  })

  it('montre les trois cases de l’échange choisi d’un marchand, et saute un coût absent', () => {
    const pool = [{
      case: 'merchant',
      value: {
        id: 'm',
        trades: [
          { costOne: material('GOLD_INGOT'), result: material('DIAMOND') },
          { costOne: material('EMERALD'), costTwo: material('STICK'), result: material('BOW') },
        ],
      },
    }] as PoolElement[]
    const meta = containerMeta('MERCHANT')
    expect(cells(pool, { mainLayoutId: 'm', meta, slotCount: 3 })).toEqual(['0:GOLD_INGOT', '2:DIAMOND'])
    expect(cells(pool, { mainLayoutId: 'm', meta, slotCount: 3, pagePreview: { m: 1 } }))
      .toEqual(['0:EMERALD', '1:STICK', '2:BOW'])
    // Un index d'aperçu hors bornes retombe sur le premier échange.
    expect(cells(pool, { mainLayoutId: 'm', meta, slotCount: 3, pagePreview: { m: 9 } }))
      .toEqual(['0:GOLD_INGOT', '2:DIAMOND'])
  })

  it('un marchand sans échange et un livre ne projettent aucune case', () => {
    const merchant = [{ case: 'merchant', value: { id: 'm', trades: [] } }] as PoolElement[]
    const book = [{ case: 'book', value: { id: 'b', pages: ['Page'] } }] as PoolElement[]
    expect(cells(merchant, { mainLayoutId: 'm' })).toEqual([])
    expect(cells(book, { mainLayoutId: 'b' })).toEqual([])
  })

  // Moteur corrigé le 28/09 (R3.8 f-g) : bornée sur 8 colonnes, la bande atteint C9..C12, et la
  // flèche fusionnée reste dans la case de « suivant » avec le visuel de « précédent ».
  it('bande x=0/x=8 à la butée : C9..C12, flèche en 17 au visuel de gauche, rien en 9', () => {
    const pool = [
      { case: 'simple', value: { id: 'tabs', items: Array.from({ length: 12 }, (_, n) => item(`C${n + 1}`, n, 0)) } },
      { case: 'scrollable', value: { id: 'strip', innerId: 'tabs', buttons: [
        { direction: 'LEFT', item: item('ARROW', 0, 1) },
        { direction: 'RIGHT', item: item('SPECTRAL_ARROW', 8, 1) },
      ] } },
    ] as PoolElement[]
    const visible = (overrides: Partial<ProjectionInput>) =>
      projectPool(input(pool, { mainLayoutId: 'strip', ...overrides })).slots
        .filter((slot) => !slot.hiddenReason)
        .map((slot) => `${slot.slot}:${slot.material}`)
    expect(visible({})).toContain('17:SPECTRAL_ARROW')
    const atEnd = visible({ scrollPreview: { strip: { x: 8, y: 0 } } })
    expect(atEnd).toEqual(['0:C9', '1:C10', '2:C11', '3:C12', '17:ARROW'])
  })

  it('sans joueur de test, les conditions ne sont pas jouées ; avec, un slot inaccessible est retiré en navigation', () => {
    const pool = [
      { case: 'simple', value: { id: 's', items: [item('STONE', 0, 0, { viewPermission: 'btc.admin' })] } },
    ] as PoolElement[]
    expect(cells(pool, { mainLayoutId: 's', hideUnmetSlots: true })).toEqual(['0:STONE'])
    const player = { facts: {}, permissions: [] }
    expect(cells(pool, { mainLayoutId: 's', hideUnmetSlots: true, testPlayer: player })).toEqual([])
    const edited = projectPool(input(pool, { mainLayoutId: 's', testPlayer: player })).slots
    expect(edited.map((slot) => slot.hiddenReason)).toEqual(['permission « btc.admin » absente'])
  })
})
