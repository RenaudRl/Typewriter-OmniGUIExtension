import { describe, expect, it } from 'vitest'
import { isSharedTabStrip } from './scrollBounds'
import {
  isPaginationButtonDrawn,
  paginatedPageCount,
  paginationButtonAction,
  parseGuiCommand,
  resolveNavigation,
  scrollButtonAction,
  slotNavigation,
  viewTabId,
} from './navigation'
import type { PoolElement, PoolItem } from './pool'

function item(fields: Record<string, unknown>): PoolItem {
  return { x: 0, y: 0, ...fields } as PoolItem
}

function leftClick(...commands: unknown[]) {
  return [{ type: 'LEFT_CLICK', commands }]
}

describe('parseGuiCommand', () => {
  it('lit un saut de page avec sa cible', () => {
    expect(parseGuiCommand('gui:page 1 cosmetics_content')).toEqual({
      kind: 'page', delta: 1, layoutId: 'cosmetics_content',
    })
  })

  it('accepte un saut de page en arrière sans cible', () => {
    expect(parseGuiCommand('gui:page -1')).toEqual({ kind: 'page', delta: -1, layoutId: null })
  })

  it('distingue le défilement par item du défilement par fenêtre', () => {
    expect(parseGuiCommand('gui:scroll 0 1 bag')).toEqual({
      kind: 'scroll', dx: 0, dy: 1, layoutId: 'bag', byPage: false,
    })
    expect(parseGuiCommand('gui:scrollpage 0 1 bag')).toEqual({
      kind: 'scroll', dx: 0, dy: 1, layoutId: 'bag', byPage: true,
    })
  })

  it('lit les commandes sans argument', () => {
    expect(parseGuiCommand('gui:back')).toEqual({ kind: 'back' })
    expect(parseGuiCommand('gui:home')).toEqual({ kind: 'home' })
    expect(parseGuiCommand('gui:close')).toEqual({ kind: 'close' })
    expect(parseGuiCommand('gui:refresh')).toEqual({ kind: 'refresh' })
  })

  it('lit un changement de vue et une ouverture de menu', () => {
    expect(parseGuiCommand('gui:view competences')).toEqual({ kind: 'view', viewId: 'competences' })
    expect(parseGuiCommand('gui:open shop_menu')).toEqual({ kind: 'open', target: 'shop_menu' })
    expect(parseGuiCommand('gui:action quest_codex')).toEqual({ kind: 'open', target: 'quest_codex' })
  })

  it('ne rend rien pour une commande de jeu ou une commande tronquée', () => {
    expect(parseGuiCommand('give @s stone')).toBeNull()
    expect(parseGuiCommand('gui:view')).toBeNull()
    expect(parseGuiCommand('gui:sound BLOCK_NOTE_BLOCK_BELL')).toBeNull()
  })
})

describe('slotNavigation', () => {
  it('prend la première commande de navigation du clic gauche', () => {
    const slot = item({ interactions: leftClick('gui:sound CLICK', 'gui:page 1 grid') })
    expect(slotNavigation(slot)).toEqual({ kind: 'page', delta: 1, layoutId: 'grid' })
  })

  it('lit aussi interactionList, où atterrit la liste d une page', () => {
    const slot = item({ interactionList: leftClick('gui:scrollpage 0 1 cosmetics_content') })
    expect(slotNavigation(slot)).toEqual({
      kind: 'scroll', dx: 0, dy: 1, layoutId: 'cosmetics_content', byPage: true,
    })
  })

  it('ignore les commandes d un autre type de clic', () => {
    const slot = item({ interactions: [{ type: 'RIGHT_CLICK', commands: ['gui:back'] }] })
    expect(slotNavigation(slot)).toBeNull()
  })

  it('ignore une commande dynamique sérialisée en objet', () => {
    const slot = item({ interactions: leftClick({ type: 'placeholder', value: '%menu%' }) })
    expect(slotNavigation(slot)).toBeNull()
  })

  it('câble un onglet de vue qui ne route nulle part', () => {
    const slot = item({ buttonPrefix: 'view:', buttonType: 'competences' })
    expect(slotNavigation(slot)).toEqual({ kind: 'view', viewId: 'competences' })
  })

  it('laisse un onglet de vue garder sa propre destination', () => {
    const slot = item({
      buttonPrefix: 'view:',
      buttonType: 'competences',
      interactions: leftClick('gui:open autre_menu'),
    })
    expect(slotNavigation(slot)).toEqual({ kind: 'open', target: 'autre_menu' })
  })

  it('ne rend rien pour un slot décoratif', () => {
    expect(slotNavigation(item({ material: 'GRAY_STAINED_GLASS_PANE' }))).toBeNull()
  })
})

describe('paginatedPageCount', () => {
  const paginated = (id: string, items: number, itemsPerPage?: number): PoolElement =>
    ({
      case: 'paginated',
      value: { id, itemsPerPage, items: Array.from({ length: items }, () => ({ x: 0, y: 0 })) },
    }) as unknown as PoolElement

  it('compte les pages à partir des items et de la taille de page', () => {
    expect(paginatedPageCount([paginated('grid', 10, 4)], 'grid')).toBe(3)
  })

  it('retombe sur la taille de page du moteur quand elle est absente', () => {
    expect(paginatedPageCount([paginated('grid', 46)], 'grid')).toBe(2)
  })

  it('compte une page pour un layout paginé encore vide', () => {
    expect(paginatedPageCount([paginated('grid', 0, 9)], 'grid')).toBe(1)
  })

  it('ne rend rien quand la cible n est pas un layout paginé', () => {
    expect(paginatedPageCount([paginated('grid', 10, 4)], 'autre')).toBeNull()
    expect(paginatedPageCount([], 'grid')).toBeNull()
    expect(paginatedPageCount([paginated('grid', 10, 4)], null)).toBeNull()
  })
})

describe('scrollButtonAction', () => {
  it('traduit chaque direction en deltas, défilement par fenêtre par défaut', () => {
    expect(scrollButtonAction({ direction: 'UP', step: 2 }, 'bag'))
      .toEqual({ kind: 'scroll', dx: 0, dy: -2, layoutId: 'bag', byPage: true })
    expect(scrollButtonAction({ direction: 'DOWN', step: 2 }, 'bag'))
      .toEqual({ kind: 'scroll', dx: 0, dy: 2, layoutId: 'bag', byPage: true })
    expect(scrollButtonAction({ direction: 'LEFT', step: 1 }, 'bag'))
      .toEqual({ kind: 'scroll', dx: -1, dy: 0, layoutId: 'bag', byPage: true })
    expect(scrollButtonAction({ direction: 'RIGHT', step: 1 }, 'bag'))
      .toEqual({ kind: 'scroll', dx: 1, dy: 0, layoutId: 'bag', byPage: true })
  })

  it('compte en cases quand le bouton le demande', () => {
    expect(scrollButtonAction({ direction: 'DOWN', step: 3, stepMode: 'ITEM' }, 'bag'))
      .toEqual({ kind: 'scroll', dx: 0, dy: 3, layoutId: 'bag', byPage: false })
  })

  it('avance d une unité quand le pas est absent', () => {
    expect(scrollButtonAction({ direction: 'DOWN' }, 'bag'))
      .toEqual({ kind: 'scroll', dx: 0, dy: 1, layoutId: 'bag', byPage: true })
  })

  it('ne rend rien sans direction lisible ni layout porteur', () => {
    expect(scrollButtonAction({ direction: 'DIAGONAL' }, 'bag')).toBeNull()
    expect(scrollButtonAction({ direction: 'UP' }, null)).toBeNull()
    expect(scrollButtonAction(null, 'bag')).toBeNull()
  })
})

describe('isSharedTabStrip', () => {
  const arrow = (direction: string, x: number, y: number) => ({ direction, item: { x, y } })

  it('reconnaît deux flèches superposées sur la même ligne', () => {
    expect(isSharedTabStrip([arrow('LEFT', 8, 0), arrow('RIGHT', 8, 0)])).toBe(true)
  })

  it('reconnaît la forme héritée aux deux extrémités', () => {
    expect(isSharedTabStrip([arrow('LEFT', 0, 2), arrow('RIGHT', 8, 2)])).toBe(true)
  })

  it('refuse des flèches sur deux lignes, ou une seule flèche', () => {
    expect(isSharedTabStrip([arrow('LEFT', 0, 1), arrow('RIGHT', 8, 2)])).toBe(false)
    expect(isSharedTabStrip([arrow('LEFT', 0, 1)])).toBe(false)
    expect(isSharedTabStrip([arrow('UP', 8, 0), arrow('DOWN', 8, 1)])).toBe(false)
    expect(isSharedTabStrip(undefined)).toBe(false)
  })

  it('force huit cases par clic sur les flèches horizontales d une bande partagée', () => {
    expect(scrollButtonAction({ direction: 'RIGHT', step: 1 }, 'tabs', true))
      .toEqual({ kind: 'scroll', dx: 8, dy: 0, layoutId: 'tabs', byPage: false })
    expect(scrollButtonAction({ direction: 'DOWN', step: 1 }, 'tabs', true))
      .toEqual({ kind: 'scroll', dx: 0, dy: 1, layoutId: 'tabs', byPage: true })
  })
})

describe('paginationButtonAction', () => {
  it('traduit les rôles de pagination', () => {
    expect(paginationButtonAction({ role: 'NEXT' }, 'grid')).toEqual({ kind: 'page', delta: 1, layoutId: 'grid' })
    expect(paginationButtonAction({ role: 'PREVIOUS' }, 'grid')).toEqual({ kind: 'page', delta: -1, layoutId: 'grid' })
    expect(paginationButtonAction({ role: 'BACK' }, 'grid')).toEqual({ kind: 'back' })
  })

  it('laisse l indicateur inerte, comme le moteur', () => {
    expect(paginationButtonAction({ role: 'INDICATOR' }, 'grid')).toBeNull()
  })

  it('ne tourne aucune page sans layout porteur', () => {
    expect(paginationButtonAction({ role: 'NEXT' }, null)).toBeNull()
    expect(paginationButtonAction({ role: 'BACK' }, null)).toEqual({ kind: 'back' })
  })
})

describe('resolveNavigation', () => {
  const grid: PoolElement = {
    case: 'paginated',
    value: { id: 'grid', itemsPerPage: 4, items: Array.from({ length: 10 }, () => ({ x: 0, y: 0 })) },
  } as unknown as PoolElement

  const context = (overrides: Partial<Parameters<typeof resolveNavigation>[1]> = {}) => ({
    pool: [grid],
    pages: {},
    scrolls: {},
    ownLayoutId: null,
    knownViewIds: new Set(['competences']),
    openableMenuIds: new Set(['shop']),
    menuAliases: {} as Record<string, string>,
    stackDepth: 0,
    scrollViewports: {} as Record<string, { width: number; height: number }>,
    ...overrides,
  })

  it('tourne la page et dit laquelle', () => {
    const { effect, notice } = resolveNavigation({ kind: 'page', delta: 1, layoutId: 'grid' }, context())
    expect(effect).toEqual({ kind: 'setPage', layoutId: 'grid', page: 1 })
    expect(notice).toContain('2/3')
  })

  it('vise le layout porteur quand la commande ne nomme pas de cible', () => {
    const { effect } = resolveNavigation(
      { kind: 'page', delta: 1, layoutId: null },
      context({ ownLayoutId: 'grid' }),
    )
    expect(effect).toEqual({ kind: 'setPage', layoutId: 'grid', page: 1 })
  })

  it('ne dépasse pas la dernière page et le dit', () => {
    const { effect, notice } = resolveNavigation(
      { kind: 'page', delta: 1, layoutId: 'grid' },
      context({ pages: { grid: 2 } }),
    )
    expect(effect).toEqual({ kind: 'none' })
    expect(notice).toContain('3/3')
  })

  it('signale un bouton de pagination qui vise un layout non paginé', () => {
    const { effect, notice } = resolveNavigation({ kind: 'page', delta: 1, layoutId: 'absent' }, context())
    expect(effect).toEqual({ kind: 'none' })
    expect(notice).toContain('absent')
  })

  it('décale le défilement et le borne à zéro', () => {
    expect(resolveNavigation({ kind: 'scroll', dx: 0, dy: 1, layoutId: 'bag', byPage: true }, context()).effect)
      .toEqual({ kind: 'setScroll', layoutId: 'bag', x: 0, y: 1 })
    expect(resolveNavigation({ kind: 'scroll', dx: 0, dy: -1, layoutId: 'bag', byPage: true }, context()).effect)
      .toEqual({ kind: 'none' })
  })

  it('bascule sur une vue déclarée, et refuse une vue inconnue', () => {
    expect(resolveNavigation({ kind: 'view', viewId: 'competences' }, context()).effect)
      .toEqual({ kind: 'setView', viewId: 'competences' })
    expect(resolveNavigation({ kind: 'view', viewId: 'fantome' }, context()).effect)
      .toEqual({ kind: 'none' })
  })

  it('ouvre un menu que l éditeur connaît', () => {
    expect(resolveNavigation({ kind: 'open', target: 'shop' }, context()).effect)
      .toEqual({ kind: 'openMenu', entryId: 'shop' })
  })

  it('suit l indirection quand la cible ouvre un menu sans en être un', () => {
    const { effect, notice } = resolveNavigation(
      { kind: 'open', target: 'shop_action' },
      context({ menuAliases: { shop_action: 'shop' } }),
    )
    expect(effect).toEqual({ kind: 'openMenu', entryId: 'shop' })
    expect(notice).toContain('shop_action')
  })

  it('refuse un alias qui ne mène à aucun menu connu', () => {
    expect(resolveNavigation(
      { kind: 'open', target: 'declencheur' },
      context({ menuAliases: { declencheur: 'disparu' } }),
    ).effect).toEqual({ kind: 'none' })
  })

  it('refuse une cible inconnue en disant que le moteur l ignorerait aussi', () => {
    const { effect, notice } = resolveNavigation({ kind: 'open', target: 'ailleurs' }, context())
    expect(effect).toEqual({ kind: 'none' })
    expect(notice).toContain('ailleurs')
  })

  it('remonte d un écran, ou jusqu à la racine', () => {
    expect(resolveNavigation({ kind: 'back' }, context({ stackDepth: 3 })).effect)
      .toEqual({ kind: 'popMenu', depth: 1 })
    expect(resolveNavigation({ kind: 'home' }, context({ stackDepth: 3 })).effect)
      .toEqual({ kind: 'popMenu', depth: 3 })
  })

  it('dit qu il n y a rien derrière quand la pile est vide', () => {
    expect(resolveNavigation({ kind: 'back' }, context()).effect).toEqual({ kind: 'none' })
    expect(resolveNavigation({ kind: 'home' }, context()).effect).toEqual({ kind: 'none' })
  })

  it('explique les actions sans effet sur l aperçu', () => {
    for (const action of [{ kind: 'close' }, { kind: 'refresh' }] as const) {
      const { effect, notice } = resolveNavigation(action, context())
      expect(effect).toEqual({ kind: 'none' })
      expect(notice.length).toBeGreaterThan(0)
    }
  })

  it('dit qu un slot décoratif ne route nulle part', () => {
    expect(resolveNavigation(null, context()).notice).toContain('aucune navigation')
  })
})

describe('viewTabId', () => {
  it('ne reconnaît un onglet que sur le préfixe view:', () => {
    expect(viewTabId(item({ buttonPrefix: 'view:', buttonType: 'sacs' }))).toBe('sacs')
    expect(viewTabId(item({ buttonPrefix: 'quest:', buttonType: 'sacs' }))).toBeNull()
    expect(viewTabId(item({ buttonType: 'sacs' }))).toBeNull()
  })
})

// Référence : `PaginatedLayout.getSlots` (MenuDefinition.kt) — suivante s'il reste une page après,
// précédente s'il en reste une avant, indicateur au-delà d'une page, retour toujours.
describe('isPaginationButtonDrawn', () => {
  const cases: [string, number, number, boolean][] = [
    ['NEXT', 0, 3, true], ['NEXT', 2, 3, false], ['NEXT', 0, 1, false],
    ['PREVIOUS', 0, 3, false], ['PREVIOUS', 1, 3, true], ['PREVIOUS', 0, 1, false],
    ['INDICATOR', 0, 1, false], ['INDICATOR', 0, 2, true],
    ['BACK', 0, 1, true], [undefined as unknown as string, 0, 1, true],
  ]
  it.each(cases)('%s page %i / %i -> %s', (role, page, count, drawn) => {
    expect(isPaginationButtonDrawn(role, page, count)).toBe(drawn)
  })
})
