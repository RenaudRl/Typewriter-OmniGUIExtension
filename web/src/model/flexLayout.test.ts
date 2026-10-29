import { describe, expect, it } from 'vitest'
import { flexGeometry, flexPositions } from './flexLayout'

const geometry = (overrides: Partial<ReturnType<typeof flexGeometry>> = {}) => ({
  justifyContent: 'START' as const,
  alignItems: 'START' as const,
  wrap: true,
  virtualWidth: 9,
  virtualHeight: 6,
  ...overrides,
})

describe('flexGeometry', () => {
  it('retombe sur les défauts du moteur quand le champ est absent', () => {
    expect(flexGeometry({}, 9)).toEqual({
      justifyContent: 'START',
      alignItems: 'START',
      wrap: true,
      virtualWidth: 9,
      virtualHeight: 6,
    })
  })

  it('prend la largeur du cadre porteur, jamais celle des données', () => {
    expect(flexGeometry({ virtualWidth: 20 }, 6).virtualWidth).toBe(6)
  })
})

describe('flexPositions', () => {
  it('centre trois items sur la ligne du milieu, comme le jeu les peint', () => {
    const cells = flexPositions(3, geometry({ justifyContent: 'CENTER', alignItems: 'CENTER' }))
    expect(cells).toEqual([{ x: 3, y: 2 }, { x: 4, y: 2 }, { x: 5, y: 2 }])
  })

  it('range les items depuis l origine par défaut', () => {
    expect(flexPositions(2, geometry())).toEqual([{ x: 0, y: 0 }, { x: 1, y: 0 }])
  })

  it('passe à la ligne suivante une fois la largeur atteinte', () => {
    const cells = flexPositions(10, geometry())
    expect(cells[8]).toEqual({ x: 8, y: 0 })
    expect(cells[9]).toEqual({ x: 0, y: 1 })
  })

  it('laisse tomber ce qui déborde quand le retour à la ligne est refusé', () => {
    const cells = flexPositions(10, geometry({ wrap: false }))
    expect(cells[9]).toBeNull()
  })

  it('colle la ligne à droite en justification END', () => {
    expect(flexPositions(2, geometry({ justifyContent: 'END' }))).toEqual([{ x: 7, y: 0 }, { x: 8, y: 0 }])
  })

  it('écarte les items aux deux bords en SPACE_BETWEEN', () => {
    const cells = flexPositions(3, geometry({ justifyContent: 'SPACE_BETWEEN' }))
    expect(cells).toEqual([{ x: 0, y: 0 }, { x: 4, y: 0 }, { x: 8, y: 0 }])
  })

  it('pose le bloc en bas en alignement END', () => {
    expect(flexPositions(1, geometry({ alignItems: 'END' }))).toEqual([{ x: 0, y: 5 }])
  })

  it('ne pose rien sans item', () => {
    expect(flexPositions(0, geometry())).toEqual([])
  })
})
