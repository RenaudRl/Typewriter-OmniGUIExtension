/**
 * Container type metadata with EXACT vanilla client values.
 *
 * Slot positions come from the vanilla `*Menu` classes (Slot constructor
 * coordinates = top-left of the 16×16 slot interior). Texture compositing
 * mirrors the `*Screen.renderBg` implementations — generic chests are drawn
 * as two blits (top rows + player inventory section), exactly like the client.
 *
 * All coordinates are native GUI pixels (1 unit = 1 texture pixel).
 */

import { PLAYER_INVENTORY_SLOTS } from './extendedInventory'

export interface TextureRegion {
  srcX: number
  srcY: number
  width: number
  height: number
  destX: number
  destY: number
}

export interface ContainerMeta {
  serverKey: string
  displayName: string
  texture: string
  /** Size of the source PNG file (background-size for region math). */
  textureSize: { w: number; h: number }
  /** Blit list — drawn in order, like the client's renderBg. */
  regions: TextureRegion[]
  /** Total rendered GUI size. */
  widthPx: number
  heightPx: number
  /** Menu slots only (player inventory excluded). */
  totalSlots: number
  columns: number
  /** Top-left of slot 0's 16×16 interior (grid fallback). */
  slotOrigin: { x: number; y: number }
  /** Explicit per-slot interiors for irregular containers (overrides the grid). */
  slotPositions?: { x: number; y: number }[]
  /** Title placement, from the *Screen classes. 'none' = screen draws no title (beacon). */
  titleMode: 'left' | 'centered' | 'none'
  titleOrigin: { x: number; y: number }
  /** For centered titles constrained to a sub-area (merchant): centering starts here. */
  titleCenterStartX?: number
  /**
   * Player-inventory slot geometry, present only on containers a menu can project itself over
   * (`extendToPlayerInventory`). Absent means the container has no such section to address.
   */
  playerInventory?: PlayerInventoryGeometry
}

/** Top-left of the 16×16 interiors of the player-inventory rows and of the hotbar row. */
export interface PlayerInventoryGeometry {
  originX: number
  originY: number
  hotbarY: number
}

/**
 * GenericContainerScreen.renderBg:
 *   blit(x, y,               0, 0,   176, rows*18+17)
 *   blit(x, y + rows*18+17,  0, 126, 176, 96)
 * imageHeight = rows*18 + 114. Player inventory section is 96px tall.
 */
function chest(rows: number, overrides: Partial<ContainerMeta> = {}): ContainerMeta {
  const topHeight = rows * 18 + 17
  return {
    serverKey: `CHEST_${rows}_ROW`,
    displayName: `Chest ${rows} Row${rows > 1 ? 's' : ''}`,
    texture: 'generic_54.png',
    textureSize: { w: 256, h: 256 },
    regions: [
      { srcX: 0, srcY: 0, width: 176, height: topHeight, destX: 0, destY: 0 },
      { srcX: 0, srcY: 126, width: 176, height: 96, destX: 0, destY: topHeight },
    ],
    widthPx: 176,
    heightPx: topHeight + 96,
    totalSlots: rows * 9,
    columns: 9,
    slotOrigin: { x: 8, y: 18 },
    titleMode: 'left',
    titleOrigin: { x: 8, y: 6 },
    // ChestMenu adds the player slots at y = 103 + (rows - 4) * 18 and the hotbar 58px lower.
    playerInventory: { originX: 8, originY: topHeight + 14, hotbarY: topHeight + 72 },
    ...overrides,
  }
}

/** Single full-texture blit (fixed-size vanilla screens). */
function single(width: number, height: number, texture: string, textureSize = { w: 256, h: 256 }) {
  return {
    texture,
    textureSize,
    regions: [{ srcX: 0, srcY: 0, width, height, destX: 0, destY: 0 }],
    widthPx: width,
    heightPx: height,
  }
}

export const CONTAINERS: Record<string, ContainerMeta> = {
  CHEST_1_ROW: chest(1),
  CHEST_2_ROW: chest(2),
  CHEST_3_ROW: chest(3),
  CHEST_4_ROW: chest(4),
  CHEST_5_ROW: chest(5),
  CHEST_6_ROW: chest(6),
  BARREL: chest(3, { serverKey: 'BARREL', displayName: 'Barrel' }),

  /**
   * BookViewScreen : 192×192 blités depuis le coin de `book.png`, aucun inventaire.
   *
   * Le livre est le seul écran de ce registre qui ne porte pas une seule case. Le décrire ici avec
   * `totalSlots: 0` est ce qui empêche le canevas de dessiner une grille de coffre — un menu `book`
   * s'affichait en coffre six rangées vide, ce qui laissait croire à un menu cassé.
   */
  BOOK: {
    serverKey: 'BOOK',
    displayName: 'Book',
    ...single(192, 192, 'book.png'),
    totalSlots: 0,
    columns: 9,
    slotOrigin: { x: 0, y: 0 },
    titleMode: 'none',
    titleOrigin: { x: 0, y: 0 },
  },

  // ShulkerBoxScreen: fixed 176×166 texture, 3 rows at (8,18), title (8,6).
  SHULKER_BOX: {
    serverKey: 'SHULKER_BOX',
    displayName: 'Shulker Box',
    ...single(176, 166, 'shulker_box.png'),
    totalSlots: 27,
    columns: 9,
    slotOrigin: { x: 8, y: 18 },
    titleMode: 'left',
    titleOrigin: { x: 8, y: 6 },
  },

  // DispenserMenu: 3×3 grid, slots at (62 + col*18, 17 + row*18). Title centered.
  DISPENSER: {
    serverKey: 'DISPENSER',
    displayName: 'Dispenser',
    ...single(176, 166, 'dispenser.png'),
    totalSlots: 9,
    columns: 3,
    slotOrigin: { x: 62, y: 17 },
    titleMode: 'centered',
    titleOrigin: { x: 0, y: 6 },
  },

  // HopperMenu: 5 slots at (44 + i*18, 20). HopperScreen: 176×133, title (8,6).
  HOPPER: {
    serverKey: 'HOPPER',
    displayName: 'Hopper',
    ...single(176, 133, 'hopper.png'),
    totalSlots: 5,
    columns: 5,
    slotOrigin: { x: 44, y: 20 },
    titleMode: 'left',
    titleOrigin: { x: 8, y: 6 },
  },

  // AbstractFurnaceMenu: input (56,17), fuel (56,53), result (116,35). Title centered.
  FURNACE: {
    serverKey: 'FURNACE',
    displayName: 'Furnace',
    ...single(176, 166, 'furnace.png'),
    totalSlots: 3,
    columns: 3,
    slotOrigin: { x: 56, y: 17 },
    titleMode: 'centered',
    titleOrigin: { x: 0, y: 6 },
    slotPositions: [
      { x: 56, y: 17 },
      { x: 56, y: 53 },
      { x: 116, y: 35 },
    ],
  },

  // AnvilMenu (ItemCombinerMenu): (27,47), (76,47), result (134,47). AnvilScreen: titleLabelX = 60.
  ANVIL: {
    serverKey: 'ANVIL',
    displayName: 'Anvil',
    ...single(176, 166, 'anvil.png'),
    totalSlots: 3,
    columns: 3,
    slotOrigin: { x: 27, y: 47 },
    titleMode: 'left',
    titleOrigin: { x: 60, y: 6 },
    slotPositions: [
      { x: 27, y: 47 },
      { x: 76, y: 47 },
      { x: 134, y: 47 },
    ],
  },

  // BrewingStandMenu: bottles (56,51) (79,58) (102,51), ingredient (79,17), fuel (17,17). Title centered.
  BREWING_STAND: {
    serverKey: 'BREWING_STAND',
    displayName: 'Brewing Stand',
    ...single(176, 166, 'brewing_stand.png'),
    totalSlots: 5,
    columns: 5,
    slotOrigin: { x: 56, y: 51 },
    titleMode: 'centered',
    titleOrigin: { x: 0, y: 6 },
    slotPositions: [
      { x: 56, y: 51 },
      { x: 79, y: 58 },
      { x: 102, y: 51 },
      { x: 79, y: 17 },
      { x: 17, y: 17 },
    ],
  },

  // EnchantmentMenu: item (15,47), lapis (35,47). Title default (8,6).
  ENCHANTING_TABLE: {
    serverKey: 'ENCHANTING_TABLE',
    displayName: 'Enchanting Table',
    ...single(176, 166, 'enchanting_table.png'),
    totalSlots: 2,
    columns: 2,
    slotOrigin: { x: 15, y: 47 },
    titleMode: 'left',
    titleOrigin: { x: 8, y: 6 },
    slotPositions: [
      { x: 15, y: 47 },
      { x: 35, y: 47 },
    ],
  },

  // GrindstoneMenu: top (49,19), bottom (49,40), result (129,34). Title default (8,6).
  GRINDSTONE: {
    serverKey: 'GRINDSTONE',
    displayName: 'Grindstone',
    ...single(176, 166, 'grindstone.png'),
    totalSlots: 3,
    columns: 3,
    slotOrigin: { x: 49, y: 19 },
    titleMode: 'left',
    titleOrigin: { x: 8, y: 6 },
    slotPositions: [
      { x: 49, y: 19 },
      { x: 49, y: 40 },
      { x: 129, y: 34 },
    ],
  },

  // StonecutterMenu: input (20,33), result (143,33). Title default (8,6).
  STONECUTTER: {
    serverKey: 'STONECUTTER',
    displayName: 'Stonecutter',
    ...single(176, 166, 'stonecutter.png'),
    totalSlots: 2,
    columns: 2,
    slotOrigin: { x: 20, y: 33 },
    titleMode: 'left',
    titleOrigin: { x: 8, y: 6 },
    slotPositions: [
      { x: 20, y: 33 },
      { x: 143, y: 33 },
    ],
  },

  // CartographyTableMenu: map (15,15), paper (15,52), result (145,39). Title default (8,6).
  CARTOGRAPHY_TABLE: {
    serverKey: 'CARTOGRAPHY_TABLE',
    displayName: 'Cartography Table',
    ...single(176, 166, 'cartography_table.png'),
    totalSlots: 3,
    columns: 3,
    slotOrigin: { x: 15, y: 15 },
    titleMode: 'left',
    titleOrigin: { x: 8, y: 6 },
    slotPositions: [
      { x: 15, y: 15 },
      { x: 15, y: 52 },
      { x: 145, y: 39 },
    ],
  },

  // LoomMenu: banner (13,26), dye (33,26), pattern (23,45), result (143,58). Title default (8,6).
  LOOM: {
    serverKey: 'LOOM',
    displayName: 'Loom',
    ...single(176, 166, 'loom.png'),
    totalSlots: 4,
    columns: 4,
    slotOrigin: { x: 13, y: 26 },
    titleMode: 'left',
    titleOrigin: { x: 8, y: 6 },
    slotPositions: [
      { x: 13, y: 26 },
      { x: 33, y: 26 },
      { x: 23, y: 45 },
      { x: 143, y: 58 },
    ],
  },

  // BeaconMenu: payment slot (136,110). BeaconScreen: 230×219, draws NO title.
  BEACON: {
    serverKey: 'BEACON',
    displayName: 'Beacon',
    ...single(230, 219, 'beacon.png'),
    totalSlots: 1,
    columns: 1,
    slotOrigin: { x: 136, y: 110 },
    titleMode: 'none',
    titleOrigin: { x: 0, y: 0 },
    slotPositions: [{ x: 136, y: 110 }],
  },

  // SmithingMenu (1.20+): template (8,48), base (26,48), addition (44,48), result (98,48).
  // SmithingScreen: titleLabelX = 44.
  SMITHING_TABLE: {
    serverKey: 'SMITHING_TABLE',
    displayName: 'Smithing Table',
    ...single(176, 166, 'smithing.png'),
    totalSlots: 4,
    columns: 4,
    slotOrigin: { x: 8, y: 48 },
    titleMode: 'left',
    titleOrigin: { x: 44, y: 6 },
    slotPositions: [
      { x: 8, y: 48 },
      { x: 26, y: 48 },
      { x: 44, y: 48 },
      { x: 98, y: 48 },
    ],
  },

  // CraftingMenu: result (124,35) then the 3×3 grid at (30 + col*18, 17 + row*18).
  // Slot order follows the menu: the result is slot 0, the grid follows.
  CRAFTING_TABLE: {
    serverKey: 'CRAFTING_TABLE',
    displayName: 'Crafting Table',
    ...single(176, 166, 'crafting_table.png'),
    totalSlots: 10,
    columns: 3,
    slotOrigin: { x: 30, y: 17 },
    titleMode: 'left',
    titleOrigin: { x: 28, y: 6 },
    slotPositions: [
      { x: 124, y: 35 },
      { x: 30, y: 17 }, { x: 48, y: 17 }, { x: 66, y: 17 },
      { x: 30, y: 35 }, { x: 48, y: 35 }, { x: 66, y: 35 },
      { x: 30, y: 53 }, { x: 48, y: 53 }, { x: 66, y: 53 },
    ],
  },

  // MerchantMenu: inputs (136,37) (162,37), result (220,37). MerchantScreen: 276×166,
  // texture 512×256, title centered over the trade area (from x=49).
  MERCHANT: {
    serverKey: 'MERCHANT',
    displayName: 'Merchant',
    ...single(276, 166, 'villager.png', { w: 512, h: 256 }),
    totalSlots: 3,
    columns: 3,
    slotOrigin: { x: 136, y: 37 },
    titleMode: 'centered',
    titleOrigin: { x: 0, y: 6 },
    titleCenterStartX: 49,
    slotPositions: [
      { x: 136, y: 37 },
      { x: 162, y: 37 },
      { x: 220, y: 37 },
    ],
  },
}

export function containerMeta(serverKey: string): ContainerMeta {
  return CONTAINERS[serverKey] ?? CONTAINERS.CHEST_6_ROW
}

/**
 * Number of slots a menu can address on this container: its own, plus the player-inventory rows
 * when the menu projects itself over them.
 */
export function addressableSlots(meta: ContainerMeta, extended: boolean): number {
  return extended && meta.playerInventory ? meta.totalSlots + PLAYER_INVENTORY_SLOTS : meta.totalSlots
}

/**
 * Rectangle exact couvert par un bloc de cases, du coin haut-gauche au coin bas-droit.
 *
 * La grille n'est pas régulière : entre la dernière rangée du conteneur et l'inventaire du joueur,
 * puis entre l'inventaire et la hotbar, le client laisse un écart. Un cadre dessiné en
 * `hauteur × 18` se termine donc au-dessus de sa dernière rangée dès qu'il franchit une de ces
 * coupures — c'est ce qui décalait les cadres des menus étendus par rapport à leurs propres cases.
 * La mesure se prend sur les cases réelles, jamais sur un multiple du pas.
 */
export function slotSpanBox(
  meta: ContainerMeta,
  x: number,
  y: number,
  width: number,
  height: number,
): { left: number; top: number; width: number; height: number } {
  const first = slotCellPosition(meta, y * meta.columns + x)
  const lastRow = Math.max(0, height - 1)
  const lastCol = Math.max(0, width - 1)
  const last = slotCellPosition(meta, (y + lastRow) * meta.columns + x + lastCol)
  return {
    left: first.x,
    top: first.y,
    width: last.x + SLOT_CELL - first.x,
    height: last.y + SLOT_CELL - first.y,
  }
}

/** Pas d'une case : 16 px d'intérieur bordés d'un pixel de chaque côté. */
export const SLOT_CELL = 18

/** Returns the top-left pixel of a slot's 18×18 cell (1px border around the 16×16 interior). */
export function slotCellPosition(meta: ContainerMeta, slotIndex: number): { x: number; y: number } {
  const player = meta.playerInventory
  if (player && slotIndex >= meta.totalSlots && slotIndex < meta.totalSlots + PLAYER_INVENTORY_SLOTS) {
    const offset = slotIndex - meta.totalSlots
    const row = Math.floor(offset / 9)
    const isHotbar = row === 3
    return {
      x: player.originX - 1 + (offset % 9) * 18,
      y: (isHotbar ? player.hotbarY : player.originY + row * 18) - 1,
    }
  }
  if (meta.slotPositions && slotIndex < meta.slotPositions.length) {
    const pos = meta.slotPositions[slotIndex]
    return { x: pos.x - 1, y: pos.y - 1 }
  }
  const col = slotIndex % meta.columns
  const row = Math.floor(slotIndex / meta.columns)
  return {
    x: meta.slotOrigin.x - 1 + col * 18,
    y: meta.slotOrigin.y - 1 + row * 18,
  }
}
