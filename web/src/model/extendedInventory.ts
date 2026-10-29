/**
 * Whether a menu projects itself over the player-inventory rows.
 *
 * Mirrors the runtime decision taken in `OpenGuiActionEntry` when it builds the `MenuDefinition`:
 * the projection is a CUSTOM-container feature, and it is requested either by the explicit
 * `extendToPlayerInventory` field or by a root layout whose id carries the `_extended` suffix
 * (`MenuViewSupport.isExtendedRoot`). A menu that declares neither stays on its container slots.
 *
 * The extended grid is 9 × 10: rows 1–6 are the chest, rows 7–9 the player inventory and row 10
 * the hotbar. Slots 54 to 89 are written into the open window and never touch the real inventory.
 */

const EXTENDED_ROOT_SUFFIX = '_extended'

/** Number of virtual slots the projection adds: 27 inventory cells plus the 9 hotbar cells. */
export const PLAYER_INVENTORY_SLOTS = 36

export function isExtendedRootLayout(mainLayoutId: unknown): boolean {
  return typeof mainLayoutId === 'string' && mainLayoutId.endsWith(EXTENDED_ROOT_SUFFIX)
}

/** Id du châssis partagé, seul repli du runtime quand la racine demandée est introuvable. */
const SHARED_SHELL_ROOT = 'shell_root'

/**
 * Racine que le runtime rend réellement, miroir de `MenuViewSupport.extendedRootLayoutId`.
 *
 * La promotion se décide sur le **pool résolu**, pas sur l'entrée : un menu qui demande
 * `shell_root` obtient `shell_root_extended` dès que son châssis l'apporte. Toutes les extensions
 * qui ouvrent un menu passent par cette résolution, donc l'aperçu qui rend la racine écrite montre
 * une fenêtre trois fois plus courte que celle du joueur, rangée d'actions comprise.
 */
export function resolveRootLayoutId(
  requestedRootId: string | null | undefined,
  poolIds: ReadonlySet<string>,
): string | null {
  const requested = typeof requestedRootId === 'string' ? requestedRootId.trim() : ''
  if (!requested) return requestedRootId ?? null

  const promoted = `${requested}${EXTENDED_ROOT_SUFFIX}`
  if (poolIds.has(promoted)) return promoted
  if (!poolIds.has(requested)) {
    const sharedExtended = `${SHARED_SHELL_ROOT}${EXTENDED_ROOT_SUFFIX}`
    if (poolIds.has(sharedExtended)) return sharedExtended
    if (poolIds.has(SHARED_SHELL_ROOT)) return SHARED_SHELL_ROOT
  }
  return requested
}

/**
 * Vrai quand le menu se projette sur les rangées de l'inventaire du joueur.
 *
 * @param poolIds ids du pool résolu (héritage compris) — sans eux la promotion vers la variante
 *        `_extended` reste invisible et la fenêtre est mesurée trop courte.
 */
export function isExtendedMenu(
  rawEntry: Record<string, unknown> | undefined,
  poolIds: ReadonlySet<string> = EMPTY_POOL_IDS,
): boolean {
  if (!rawEntry) return false
  const guiType = rawEntry.guiType
  if (typeof guiType === 'string' && guiType !== 'CUSTOM') return false
  if (rawEntry.extendToPlayerInventory === true) return true
  const root = resolveRootLayoutId(rawEntry.mainLayoutId as string | null | undefined, poolIds)
  return isExtendedRootLayout(root)
}

const EMPTY_POOL_IDS: ReadonlySet<string> = new Set()
