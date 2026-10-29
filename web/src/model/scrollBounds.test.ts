import { describe, expect, it } from 'vitest'
import { parsePool, type PoolElement } from './pool'
import {
  contentViewport,
  drawnScrollArrows,
  mergedArrowLore,
  scrollAvailability,
  scrollExtent,
  scrollViewports,
  sharedTabStripWidth,
  shiftedScroll,
} from './scrollBounds'

const byIdOf = (elements: PoolElement[]) =>
  new Map(elements.flatMap((e) => (typeof e.value.id === 'string' ? [[e.value.id, e] as const] : [])))

const arrows = (leftX: number, rightX: number, y: number) => [
  { direction: 'LEFT', item: { x: leftX, y } },
  { direction: 'RIGHT', item: { x: rightX, y } },
]

describe('sharedTabStripWidth', () => {
  it('donne une page entière à un contenu plus étroit qu une page', () => {
    expect(sharedTabStripWidth(3)).toBe(8)
    expect(sharedTabStripWidth(8)).toBe(8)
  })

  it('arrondit au multiple de huit supérieur', () => {
    expect(sharedTabStripWidth(9)).toBe(16)
    expect(sharedTabStripWidth(16)).toBe(16)
    expect(sharedTabStripWidth(17)).toBe(24)
  })
})

describe('scrollExtent', () => {
  it('déduit la largeur d une bande d onglets du contenu, arrondie à huit', () => {
    const pool = parsePool([
      { case: 'scrollable', value: { id: 'strip', innerId: 'tabs', buttons: arrows(0, 8, 0) } },
      {
        case: 'simple',
        value: { id: 'tabs', items: [{ x: 0, y: 0 }, { x: 5, y: 0 }, { x: 10, y: 0 }] },
      },
    ])
    const byId = byIdOf(pool)
    expect(scrollExtent(byId.get('strip'), byId).virtualWidth).toBe(16)
  })

  it('préfère la largeur déclarée hors bande d onglets', () => {
    const pool = parsePool([
      { case: 'scrollable', value: { id: 'grid', innerId: 'content', virtualWidth: 18, virtualHeight: 12 } },
      { case: 'simple', value: { id: 'content', items: [{ x: 0, y: 0 }] } },
    ])
    const byId = byIdOf(pool)
    expect(scrollExtent(byId.get('grid'), byId)).toEqual({ virtualWidth: 18, virtualHeight: 12 })
  })

  it('laisse un axe libre quand le contenu ne dit pas sa taille', () => {
    const pool = parsePool([
      { case: 'scrollable', value: { id: 'grid', innerId: 'pages' } },
      { case: 'paginated', value: { id: 'pages', items: [] } },
    ])
    const byId = byIdOf(pool)
    expect(scrollExtent(byId.get('grid'), byId)).toEqual({ virtualWidth: null, virtualHeight: null })
  })
})

describe('scrollViewports', () => {
  it('donne à un défilement la taille du cadre qui le porte, pas celle du menu', () => {
    const pool = parsePool([
      {
        case: 'frame',
        value: {
          id: 'root',
          frames: [{ id: 'domains', x: 0, y: 0, width: 9, height: 1, layoutId: 'strip' }],
        },
      },
      { case: 'scrollable', value: { id: 'strip', innerId: 'tabs', buttons: arrows(0, 8, 0) } },
      { case: 'simple', value: { id: 'tabs', items: [{ x: 0, y: 0 }] } },
    ])
    expect(scrollViewports(pool, 'root', [], null, { width: 9, height: 6 })).toEqual({
      strip: { width: 9, height: 1 },
    })
  })

  it('donne la fenêtre du menu à un défilement posé hors cadre', () => {
    const pool = parsePool([
      { case: 'scrollable', value: { id: 'grid', innerId: 'content' } },
      { case: 'simple', value: { id: 'content', items: [] } },
    ])
    expect(scrollViewports(pool, 'grid', [], null, { width: 9, height: 6 })).toEqual({
      grid: { width: 9, height: 6 },
    })
  })
})

describe('contentViewport', () => {
  it('rend une colonne au contrôle partagé', () => {
    expect(contentViewport(arrows(0, 8, 0), { width: 9, height: 1 })).toEqual({ width: 8, height: 1 })
  })

  it('laisse la fenêtre entière au contenu sans contrôle partagé', () => {
    expect(contentViewport([{ direction: 'DOWN', item: { x: 8, y: 0 } }], { width: 9, height: 3 }))
      .toEqual({ width: 9, height: 3 })
  })
})

describe('drawnScrollArrows', () => {
  const strip = { virtualWidth: 16, virtualHeight: 1 }
  const content = { width: 8, height: 1 }

  it('ne dessine que la case du sens disponible pour une paire partagée', () => {
    const atOrigin = drawnScrollArrows(arrows(0, 8, 0), scrollAvailability({ x: 0, y: 0 }, strip, content))
    expect(atOrigin).toEqual([{ direction: 'RIGHT', anchor: 'RIGHT', merged: true, hasNext: true, hasPrevious: false }])
  })

  // Moteur corrigé le 28/09 (R3.8 g) : à la butée, le contrôle prend le visuel de « précédent » mais
  // GARDE la case de « suivant » — il sautait en x=0 et le clic droit attendu tombait dans le vide.
  it('garde la case de droite à la butée, au visuel de la flèche gauche', () => {
    const atEnd = drawnScrollArrows(arrows(0, 8, 0), scrollAvailability({ x: 8, y: 0 }, strip, content))
    expect(atEnd).toEqual([{ direction: 'LEFT', anchor: 'RIGHT', merged: true, hasNext: false, hasPrevious: true }])
  })

  it('ne dessine aucune flèche quand rien ne peut bouger', () => {
    const fixed = { virtualWidth: 8, virtualHeight: 1 }
    expect(drawnScrollArrows(arrows(0, 8, 0), scrollAvailability({ x: 0, y: 0 }, fixed, content))).toEqual([])
  })

  it('dessine chaque flèche séparée selon son propre sens', () => {
    const buttons = [
      { direction: 'UP', item: { x: 8, y: 0 } },
      { direction: 'DOWN', item: { x: 8, y: 2 } },
    ]
    const tall = { virtualWidth: 9, virtualHeight: 20 }
    const seen = drawnScrollArrows(buttons, scrollAvailability({ x: 0, y: 0 }, tall, { width: 9, height: 3 }))
    expect(seen.map((a) => a.direction)).toEqual(['DOWN'])
    expect(seen[0].merged).toBe(false)
  })
})

describe('mergedArrowLore', () => {
  it('ajoute le rappel des deux clics à une flèche fusionnée au milieu du contenu', () => {
    const arrow = { direction: 'RIGHT' as const, anchor: 'RIGHT' as const, merged: true, hasNext: true, hasPrevious: true }
    expect(mergedArrowLore(['Onglets suivants'], arrow))
      .toEqual(['Onglets suivants', 'Clic gauche : suivant', 'Clic droit : précédent'])
  })

  it('ne rappelle que le sens disponible à la butée', () => {
    const arrow = { direction: 'LEFT' as const, anchor: 'RIGHT' as const, merged: true, hasNext: false, hasPrevious: true }
    expect(mergedArrowLore([], arrow)).toEqual(['Clic droit : précédent'])
  })

  it('laisse le lore d une flèche non fusionnée intact', () => {
    const arrow = { direction: 'DOWN' as const, anchor: 'DOWN' as const, merged: false, hasNext: true, hasPrevious: false }
    expect(mergedArrowLore(['Descendre'], arrow)).toEqual(['Descendre'])
  })
})

describe('shiftedScroll', () => {
  const strip = { virtualWidth: 16, virtualHeight: 1 }
  // La fenêtre DU CONTENU : la neuvième colonne porte la flèche (moteur corrigé le 28/09, R3.8 f —
  // il bornait sur 9 colonnes et la page 2 s'arrêtait en x=7, C8 affiché deux fois).
  const stripWindow = contentViewport(arrows(0, 8, 0), { width: 9, height: 1 })

  it('borne le défilement à la surface virtuelle moins la fenêtre du contenu', () => {
    const next = shiftedScroll({ x: 0, y: 0 }, { dx: 8, dy: 0, byPage: false }, strip, stripWindow)
    expect(next.x).toBe(8)
  })

  it('ne dépasse jamais la butée, même après plusieurs crans', () => {
    const next = shiftedScroll({ x: 8, y: 0 }, { dx: 8, dy: 0, byPage: false }, strip, stripWindow)
    expect(next.x).toBe(8)
  })

  it('ne descend pas sous zéro', () => {
    const next = shiftedScroll({ x: 2, y: 0 }, { dx: -8, dy: 0, byPage: false }, strip, stripWindow)
    expect(next.x).toBe(0)
  })

  it('un cran de page vaut une fenêtre entière', () => {
    const tall = { virtualWidth: 9, virtualHeight: 20 }
    const window = { width: 9, height: 3 }
    expect(shiftedScroll({ x: 0, y: 0 }, { dx: 0, dy: 1, byPage: true }, tall, window).y).toBe(3)
  })

  it('laisse un axe sans surface connue avancer librement', () => {
    const free = { virtualWidth: null, virtualHeight: null }
    const next = shiftedScroll({ x: 0, y: 40 }, { dx: 0, dy: 5, byPage: false }, free, { width: 9, height: 6 })
    expect(next.y).toBe(45)
  })
})
