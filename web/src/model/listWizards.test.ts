import { describe, expect, it } from 'vitest'
import { mountLayout, paginatedList, scrollableList } from './listWizards'
import type { PoolElement } from './pool'

// R4.7 : un assistant produit une structure qui MARCHE en jeu. Avant, la liste défilante sortait sans
// aucune flèche (le moteur n'en pose plus par défaut) et nulle part à l'écran.

describe('scrollableList', () => {
  it('relie cellules et conteneur, borne le contenu à 8 colonnes, fusionne les flèches en colonne 9', () => {
    const { inner, wrapper } = scrollableList(new Set(), 'liste', 12)
    expect(inner.case).toBe('simple')
    expect(inner.value.id).toBe('liste_items')
    expect(wrapper.case).toBe('scrollable')
    expect(wrapper.value).toMatchObject({ id: 'liste', innerId: 'liste_items', virtualWidth: 8, virtualHeight: 12 })
    const buttons = wrapper.value.buttons as { direction: string; item: { x: number; y: number } }[]
    expect(buttons.map((b) => b.direction)).toEqual(['UP', 'DOWN'])
    // Même case : un seul contrôle, clic gauche descend, clic droit remonte (`mergedNavigationSlot`).
    expect(buttons.map((b) => [b.item.x, b.item.y])).toEqual([[8, 0], [8, 0]])
  })

  it('évite les identifiants pris', () => {
    const { inner, wrapper } = scrollableList(new Set(['liste', 'liste_items']), 'liste', 6)
    expect([inner.value.id, wrapper.value.id]).toEqual(['liste_items_2', 'liste_2'])
  })
})

describe('paginatedList', () => {
  it('occupe les rangées demandées et pose précédent / suivant sur la rangée d’après', () => {
    const list = paginatedList(new Set(), 'pages', 2)
    expect(list.case).toBe('paginated')
    expect(list.value).toMatchObject({ id: 'pages', itemsPerPage: 18, slots: Array.from({ length: 18 }, (_, i) => i) })
    const nav = list.value.navigationButtons as { role: string; item: { x: number; y: number } }[]
    expect(nav.map((b) => [b.role, b.item.x, b.item.y])).toEqual([['PREVIOUS', 0, 2], ['NEXT', 8, 2]])
  })

  it('borne les rangées à 5 pour laisser la rangée des boutons dans un coffre de 6', () => {
    expect((paginatedList(new Set(), 'p', 9).value.slots as number[]).length).toBe(45)
  })
})

describe('mountLayout', () => {
  const simple = (id: string): PoolElement => ({ case: 'simple', value: { id, items: [] } })

  it('devient le layout principal quand il n’y en a pas', () => {
    expect(mountLayout([simple('a')], null, 'a')).toEqual({ pool: [simple('a')], mainLayoutId: 'a', mounted: 'main' })
  })

  it('rejoint un principal composite', () => {
    const composite: PoolElement = { case: 'composite', value: { id: 'root', children: ['fond'] } }
    const result = mountLayout([composite, simple('a')], 'root', 'a')
    expect(result.mounted).toBe('composite')
    expect(result.pool[0].value.children).toEqual(['fond', 'a'])
    expect(composite.value.children).toEqual(['fond'])
  })

  it('ne touche à rien sous un autre principal, et le dit', () => {
    const result = mountLayout([simple('main'), simple('a')], 'main', 'a')
    expect(result).toMatchObject({ mainLayoutId: 'main', mounted: null })
  })
})
