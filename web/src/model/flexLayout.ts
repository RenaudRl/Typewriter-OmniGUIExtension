/**
 * Où le moteur pose les items d'un layout `flex`.
 *
 * Miroir de `FlexLayout.getSlots`. Un layout `flex` **ignore** les coordonnées déclarées de ses
 * items : il les range dans l'ordre, les répartit en lignes, puis justifie chaque ligne et aligne
 * le bloc verticalement. L'aperçu qui lisait leurs `x`/`y` les empilait tous à l'origine — c'était
 * le seul écart de placement franc de la campagne éditeur ↔ jeu.
 */

/** Répartition horizontale d'une ligne, telle que `FlexJustify` la nomme. */
export type FlexJustify = 'START' | 'CENTER' | 'END' | 'SPACE_BETWEEN'

/** Alignement vertical du bloc de lignes, tel que `FlexAlign` le nomme. */
export type FlexAlign = 'START' | 'CENTER' | 'END'

export interface FlexGeometry {
  justifyContent: FlexJustify
  alignItems: FlexAlign
  wrap: boolean
  virtualWidth: number
  virtualHeight: number
}

/** Défauts de `FlexLayoutData` : Gson n'applique pas les valeurs par défaut Kotlin sur un champ absent. */
export function flexGeometry(value: Record<string, unknown>, width: number): FlexGeometry {
  const justify = value.justifyContent
  const align = value.alignItems
  return {
    justifyContent: isJustify(justify) ? justify : 'START',
    alignItems: isAlign(align) ? align : 'START',
    wrap: value.wrap !== false,
    virtualWidth: width,
    virtualHeight: typeof value.virtualHeight === 'number' ? value.virtualHeight : 6,
  }
}

/**
 * La case de chaque item, dans l'ordre où ils sont déclarés.
 *
 * Rend `null` pour un item que le moteur laisse tomber — un `x` au-delà de la largeur virtuelle,
 * ce qui arrive sans retour à la ligne. Rendre la place vide plutôt que rien garde l'index de
 * chaque item aligné sur celui de l'appelant.
 */
export function flexPositions(
  count: number,
  geometry: FlexGeometry,
): Array<{ x: number; y: number } | null> {
  const placed: Array<{ x: number; y: number } | null> = new Array(count).fill(null)
  if (count === 0) return placed

  const rows: number[][] = []
  let current: number[] = []
  let cursor = 0
  for (let index = 0; index < count; index++) {
    if (geometry.wrap && cursor >= geometry.virtualWidth) {
      rows.push(current)
      current = []
      cursor = 0
    }
    current.push(index)
    cursor++
  }
  if (current.length > 0) rows.push(current)

  const verticalOffset = offsetOf(geometry.alignItems, geometry.virtualHeight, rows.length)

  rows.forEach((row, rowIndex) => {
    const y = rowIndex + verticalOffset
    if (y < 0 || y >= geometry.virtualHeight) return

    const freeSpace = geometry.virtualWidth - row.length
    const startX = geometry.justifyContent === 'CENTER'
      ? Math.trunc(freeSpace / 2)
      : geometry.justifyContent === 'END' ? freeSpace : 0
    const gap = geometry.justifyContent === 'SPACE_BETWEEN' && row.length > 1
      ? freeSpace / (row.length - 1)
      : 0

    let x = startX
    for (const index of row) {
      const cell = Math.trunc(x)
      if (cell >= 0 && cell < geometry.virtualWidth) placed[index] = { x: cell, y }
      x += 1 + gap
    }
  })

  return placed
}

function offsetOf(align: FlexAlign, virtualHeight: number, rows: number): number {
  switch (align) {
    case 'CENTER': return Math.trunc((virtualHeight - rows) / 2)
    case 'END': return virtualHeight - rows
    default: return 0
  }
}

function isJustify(value: unknown): value is FlexJustify {
  return value === 'START' || value === 'CENTER' || value === 'END' || value === 'SPACE_BETWEEN'
}

function isAlign(value: unknown): value is FlexAlign {
  return value === 'START' || value === 'CENTER' || value === 'END'
}
