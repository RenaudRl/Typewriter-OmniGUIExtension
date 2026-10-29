import { addressableSlots, containerMeta } from '../model/container'
import { drawnSlots } from '../model/drawnSlots'
import { isExtendedMenu, resolveRootLayoutId } from '../model/extendedInventory'
import { activeView, authoringViewId, declaredDefaultViewId, readViews } from '../model/menuViews'
import { parsePool } from '../model/pool'
import type { NavAction } from '../model/navigation'
import { EMPTY_REGISTRY } from '../assets/assetRegistry'
import { projectPool } from './poolProjection'

/** Un menu tel que `fetchMenu` le rend, avec le conteneur résolu par le serveur. */
export interface MenuPayload {
  entry: Record<string, unknown>
  templates?: Record<string, unknown>[]
  containerType: string
}

/** Une case telle que l'éditeur la dessine, dans les termes où le jeu la photographie. */
export interface ProjectedSlot {
  slot: number
  x: number
  y: number
  left: number
  top: number
  material: string
  name: string
  lore: string[]
  amount: number
  buttonType: string
  inherited: boolean
  nav: NavAction | null
  bearing: boolean
}

export interface GameProjection {
  entryId: string
  containerType: string
  extended: boolean
  activeViewId: string | null
  mode: 'nav' | 'edition'
  slotCount: number
  slots: ProjectedSlot[]
}

/**
 * Ce que l'éditeur dessine d'un menu à son ouverture — sans page, scroll ni état d'aperçu, sans pile
 * de navigation : exactement ce que `testMenuInGame` ouvre en jeu.
 *
 * Même traversée que le canevas (`projectPool`). En mode `nav`, les réductions du moteur
 * (`MenuSlotResolution.drawnSlots`) s'appliquent : c'est ce que le client peint. Les conditions de
 * slot ne sont pas jouées (joueur de test vide, cases conservées) : le banc mesure avec un opérateur.
 */
export function projectForGame(payload: MenuPayload, nav: boolean): GameProjection {
  const { entry, containerType } = payload
  const templates = payload.templates ?? []
  // Le conteneur vient du serveur : l'entrée ne porte souvent qu'une `size`, et en déduire le
  // conteneur rate les types non-coffre.
  const meta = containerMeta(containerType)
  const ownPool = parsePool(entry.layoutPool)
  const templatePool = templates.flatMap((template) => parsePool(template.layoutPool))
  const poolIds = new Set(
    [...templatePool, ...ownPool]
      .map((element) => element.value.id)
      .filter((id): id is string => typeof id === 'string' && id !== ''),
  )
  const rootLayoutId = resolveRootLayoutId(
    typeof entry.mainLayoutId === 'string' ? entry.mainLayoutId : null,
    poolIds,
  )
  const extended = isExtendedMenu(entry, poolIds)
  const views = readViews(...[...templates].reverse(), entry)
  // L'éditeur ouvre un menu sur SA vue ; le runtime, sur la vue par défaut déclarée. Comparer les
  // deux écrans donnerait des écarts qui disent seulement « ce ne sont pas les mêmes écrans ».
  const declaredDefault = declaredDefaultViewId(entry, ...templates)
  const viewId = activeView(
    views, null, nav ? declaredDefault : authoringViewId(views, entry, declaredDefault),
  )?.id ?? null
  const slotCount = addressableSlots(meta, extended)

  const { slots: rendered } = projectPool({
    pool: ownPool,
    inheritedPool: templatePool,
    meta,
    slotCount,
    mainLayoutId: rootLayoutId,
    pagePreview: {},
    scrollPreview: {},
    slotOverrides: {},
    layoutOverrides: {},
    assets: EMPTY_REGISTRY,
    views,
    activeViewId: viewId,
    inheritedOwners: {},
    testPlayer: null,
    // Masque ce que le moteur ne dessine pas (flèche ou bouton de page en butée).
    hideUnmetSlots: nav,
  })
  const drawn = nav ? drawnSlots(rendered, 0) : rendered

  return {
    entryId: String(entry.id ?? entry.entryId ?? ''),
    containerType,
    extended,
    activeViewId: viewId,
    mode: nav ? 'nav' : 'edition',
    slotCount,
    slots: drawn.map((slot) => ({
      slot: slot.slot,
      x: slot.slot % 9,
      y: Math.floor(slot.slot / 9),
      left: slot.x,
      top: slot.y,
      material: slot.material ?? '',
      name: slot.displayName,
      lore: slot.lore,
      amount: slot.amount,
      buttonType: slot.buttonType ?? '',
      inherited: slot.inherited,
      nav: slot.nav,
      bearing: slot.bearing,
    })),
  }
}
