import { describe, expect, test } from 'vitest'
import { isExtendedMenu, isExtendedRootLayout, resolveRootLayoutId } from './extendedInventory'
import { addressableSlots, containerMeta, slotCellPosition, slotSpanBox } from './container'

describe('isExtendedMenu', () => {
  test('le champ explicite suffit', () => {
    expect(isExtendedMenu({ extendToPlayerInventory: true })).toBe(true)
  })

  test('un layout racine suffixé `_extended` suffit', () => {
    expect(isExtendedMenu({ mainLayoutId: 'shell_root_extended' })).toBe(true)
  })

  test('un châssis nommé autrement mais suffixé compte aussi', () => {
    expect(isExtendedRootLayout('tycoon_chassis_extended')).toBe(true)
  })

  test('un menu sans aucune des deux marques reste sur ses slots', () => {
    expect(isExtendedMenu({ mainLayoutId: 'shell_root' })).toBe(false)
  })

  test('un conteneur autre que CUSTOM ne peut pas s’étendre', () => {
    expect(isExtendedMenu({ guiType: 'ANVIL', extendToPlayerInventory: true })).toBe(false)
  })

  test('un guiType absent vaut CUSTOM, comme le défaut de OpenGuiActionEntry', () => {
    expect(isExtendedMenu({ extendToPlayerInventory: true })).toBe(true)
  })

  test('une entrée absente n’est pas étendue', () => {
    expect(isExtendedMenu(undefined)).toBe(false)
  })
})

describe('promotion vers la racine étendue', () => {
  const pool = (...ids: string[]) => new Set(ids)

  test('la variante `_extended` du pool remplace la racine demandée', () => {
    expect(resolveRootLayoutId('shell_root', pool('shell_root', 'shell_root_extended')))
      .toBe('shell_root_extended')
  })

  test('un châssis nommé autrement est promu de la même façon', () => {
    expect(resolveRootLayoutId('tycoon_root', pool('tycoon_root', 'tycoon_root_extended')))
      .toBe('tycoon_root_extended')
  })

  test('sans variante dans le pool la racine demandée est gardée', () => {
    expect(resolveRootLayoutId('shell_root', pool('shell_root'))).toBe('shell_root')
  })

  test('une racine introuvable retombe sur le châssis hérité étendu', () => {
    expect(resolveRootLayoutId('absente', pool('shell_root', 'shell_root_extended')))
      .toBe('shell_root_extended')
  })

  test('une racine introuvable retombe sur le châssis simple à défaut', () => {
    expect(resolveRootLayoutId('absente', pool('shell_root'))).toBe('shell_root')
  })

  test('une racine absente reste absente', () => {
    expect(resolveRootLayoutId(null, pool('shell_root_extended'))).toBeNull()
  })

  test('un menu promu se projette sur l’inventaire du joueur', () => {
    expect(isExtendedMenu({ mainLayoutId: 'shell_root' }, pool('shell_root', 'shell_root_extended')))
      .toBe(true)
  })

  test('la promotion ne s’applique pas hors conteneur CUSTOM', () => {
    expect(isExtendedMenu(
      { guiType: 'ANVIL', mainLayoutId: 'shell_root' },
      pool('shell_root', 'shell_root_extended'),
    )).toBe(false)
  })
})

describe('slots adressables', () => {
  test('un coffre 6 rangées étendu adresse 90 slots', () => {
    expect(addressableSlots(containerMeta('CHEST_6_ROW'), true)).toBe(90)
  })

  test('sans extension le coffre garde ses 54 slots', () => {
    expect(addressableSlots(containerMeta('CHEST_6_ROW'), false)).toBe(54)
  })

  test('un conteneur sans section inventaire ignore l’extension', () => {
    expect(addressableSlots(containerMeta('ANVIL'), true)).toBe(3)
  })

  test('la table de craft expose son résultat puis sa grille 3×3', () => {
    const bench = containerMeta('CRAFTING_TABLE')
    expect(bench.totalSlots).toBe(10)
    expect(slotCellPosition(bench, 0)).toEqual({ x: 123, y: 34 })
    expect(slotCellPosition(bench, 1)).toEqual({ x: 29, y: 16 })
    expect(slotCellPosition(bench, 9)).toEqual({ x: 65, y: 52 })
  })
})

describe('rectangle d’un bloc de cases', () => {
  const chest = containerMeta('CHEST_6_ROW')

  test('un cadre qui ne franchit aucune coupure garde le pas régulier', () => {
    expect(slotSpanBox(chest, 0, 2, 9, 3)).toEqual({
      left: slotCellPosition(chest, 18).x,
      top: slotCellPosition(chest, 18).y,
      width: 9 * 18,
      height: 3 * 18,
    })
  })

  test('un cadre qui descend jusqu’à la hotbar dépasse la hauteur régulière', () => {
    // Le cadre `content` du châssis étendu : y=2, hauteur 7 — il franchit l’écart entre le coffre
    // et l’inventaire du joueur, puis celui de la hotbar.
    const box = slotSpanBox(chest, 0, 2, 9, 7)
    expect(box.height).toBeGreaterThan(7 * 18)
    expect(box.top + box.height).toBe(slotCellPosition(chest, 8 * 9).y + 18)
  })

  test('le bas du cadre tombe exactement sous sa dernière rangée de cases', () => {
    const box = slotSpanBox(chest, 0, 0, 9, 10)
    expect(box.top).toBe(slotCellPosition(chest, 0).y)
    expect(box.top + box.height).toBe(slotCellPosition(chest, 81).y + 18)
  })

  test('une seule case donne une boîte d’une case', () => {
    expect(slotSpanBox(chest, 3, 1, 1, 1)).toEqual({
      left: slotCellPosition(chest, 12).x,
      top: slotCellPosition(chest, 12).y,
      width: 18,
      height: 18,
    })
  })
})

describe('géométrie des slots projetés', () => {
  const chest = containerMeta('CHEST_6_ROW')

  test('le slot 54 tombe sur la première case de l’inventaire du joueur', () => {
    // ChestMenu, rows=6 : x = 8, y = 103 + (6 - 4) * 18 = 139 ; la cellule borde l’intérieur.
    expect(slotCellPosition(chest, 54)).toEqual({ x: 7, y: 138 })
  })

  test('la troisième rangée projetée suit de deux pas de 18 px', () => {
    expect(slotCellPosition(chest, 72)).toEqual({ x: 7, y: 174 })
  })

  test('le slot 81 ouvre la hotbar, 22 px sous la dernière rangée', () => {
    // Hotbar : y = 161 + (6 - 4) * 18 = 197.
    expect(slotCellPosition(chest, 81)).toEqual({ x: 7, y: 196 })
  })

  test('le dernier slot projeté est la neuvième case de la hotbar', () => {
    expect(slotCellPosition(chest, 89)).toEqual({ x: 7 + 8 * 18, y: 196 })
  })

  test('la projection tient dans la hauteur dessinée du conteneur', () => {
    expect(slotCellPosition(chest, 89).y + 18).toBeLessThanOrEqual(chest.heightPx)
  })

  test('un coffre 3 rangées place sa projection sous sa propre grille', () => {
    const small = containerMeta('CHEST_3_ROW')
    expect(slotCellPosition(small, 27).y).toBe(small.totalSlots / 9 * 18 + 17 + 14 - 1)
  })
})
