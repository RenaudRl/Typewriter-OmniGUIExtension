import type { GuiLayer } from './layers'
import { readViews } from './menuViews'
import { ninePatchChar } from './ninePatch'

/**
 * Les calques d'un menu à plusieurs vues, et la vue à laquelle chacun appartient.
 *
 * Deux régimes coexistent, selon qu'au moins un calque racine est rattaché à une vue
 * (`GuiLayer.viewId`) :
 * - **rattaché** : un calque sans vue est le décor commun, les autres appartiennent à leur vue
 *   (`layersForAttachedView`, `titleScopes`) ;
 * - **hérité** : aucun rattachement — les pages d'avant ce champ. Tous les calques sont le décor
 *   commun, et l'écran affiché se déduit du titre de la vue (`layersForViewTitle`).
 */

/** Une vue à laquelle un calque peut être rattaché : déclarée par l'entrée elle-même, ni héritée ni gabarit. */
export interface AttachableView {
  id: string
  name: string
}

/**
 * Les vues que l'entrée déclare elle-même dans views[]. Une vue héritée du modèle ne peut pas
 * recevoir de calques : son titre ne s'écrirait pas ici, la redéclarer perdrait ses cadres. Un
 * gabarit non plus — le runtime en dérive une vue par élément.
 */
export function attachableViews(rawEntry: Record<string, unknown> | undefined): AttachableView[] {
  return readViews(rawEntry)
    .filter((view) => !view.template)
    .map((view) => ({ id: view.id, name: view.name }))
}

/**
 * Vue d'un calque racine, ou null pour le décor commun.
 *
 * Un identifiant qui ne désigne plus une vue rattachable (vue supprimée, héritée du modèle) vaut
 * décor commun : le calque ne disparaît pas, et l'auteur peut le rattacher de nouveau.
 */
export function ownerViewId(layer: GuiLayer, attachableIds: ReadonlySet<string>): string | null {
  return layer.viewId && attachableIds.has(layer.viewId) ? layer.viewId : null
}

/** Les vues qui ont au moins un calque racine propre, dans l'ordre de l'arbre. */
export function attachedViewIds(layers: GuiLayer[], attachableIds: ReadonlySet<string>): Set<string> {
  const owners = new Set<string>()
  for (const layer of layers) {
    const owner = ownerViewId(layer, attachableIds)
    if (owner !== null) owners.add(owner)
  }
  return owners
}

export function hasAttachedLayers(layers: GuiLayer[], attachableIds: ReadonlySet<string>): boolean {
  return layers.some((layer) => ownerViewId(layer, attachableIds) !== null)
}

/** Les calques racines du décor commun et de [viewId] (null = le commun seul), dans l'ordre de l'arbre (= z-order). */
export function layersOfScope(
  layers: GuiLayer[],
  attachableIds: ReadonlySet<string>,
  viewId: string | null,
): GuiLayer[] {
  return layers.filter((layer) => {
    const owner = ownerViewId(layer, attachableIds)
    return owner === null || owner === viewId
  })
}

/**
 * Le périmètre peint pour l'écran affiché : le décor commun, plus la vue [scopeViewId].
 * Les calques des autres vues restent dans l'arbre — la compilation mesure leur boîte — mais sont
 * silencieux. Aucune visibilité n'est forcée : un calque masqué par l'auteur l'est partout.
 */
export function layersForAttachedView(
  layers: GuiLayer[],
  attachableIds: ReadonlySet<string>,
  scopeViewId: string | null,
): ViewLayers {
  const silentIds = new Set<string>()
  for (const layer of layers) {
    const owner = ownerViewId(layer, attachableIds)
    if (owner !== null && owner !== scopeViewId) silentIds.add(layer.id)
  }
  return { layers, silentIds }
}

/**
 * La vue dont les calques sont peints, c'est-à-dire celle dont le titre est à l'écran.
 *
 * - une vue qui a ses calques a SON titre compilé : c'est elle ;
 * - sinon, un titre écrit à la main sur la vue ne se relie à aucun calque : le décor commun seul ;
 * - sinon la vue retombe sur le titre du menu, compilé depuis le décor commun et la vue par défaut.
 */
export function displayedViewScope(input: {
  activeViewId: string | null
  defaultViewId: string | null
  /** Vues qui ont au moins un calque propre (`attachedViewIds`). */
  ownerIds: ReadonlySet<string>
  activeOwnsStoredTitle: boolean
}): string | null {
  const { activeViewId, defaultViewId, ownerIds, activeOwnsStoredTitle } = input
  if (activeViewId && ownerIds.has(activeViewId)) return activeViewId
  if (activeOwnsStoredTitle) return null
  return defaultViewId && ownerIds.has(defaultViewId) ? defaultViewId : null
}

/**
 * Les vues qui avaient des calques dans [before] et n'en ont plus dans [after]. Leur titre compilé
 * n'a plus de source : il est retiré à la sauvegarde, au lieu de dessiner en jeu des calques supprimés.
 */
export function releasedViewIds(before: GuiLayer[], after: GuiLayer[], attachableIds: ReadonlySet<string>): string[] {
  const remaining = attachedViewIds(after, attachableIds)
  return [...attachedViewIds(before, attachableIds)].filter((viewId) => !remaining.has(viewId))
}

/** Un nouveau calque est le décor de la vue active, quand elle peut en recevoir ; sinon le décor commun. */
export function attachToView(layer: GuiLayer, activeViewId: string | null, attachableIds: ReadonlySet<string>): GuiLayer {
  return activeViewId && attachableIds.has(activeViewId) ? { ...layer, viewId: activeViewId } : layer
}

/** Le calque rattaché à [viewId], ou commun (null) — sans clé `viewId`, pour que la sauvegarde ne l'écrive pas. */
export function withLayerView(layer: GuiLayer, viewId: string | null): GuiLayer {
  if (viewId !== null) return { ...layer, viewId }
  const common = { ...layer }
  delete common.viewId
  return common
}

/** Ce que la compilation du titre doit composer : le titre du menu, puis celui de chaque vue qui a ses calques. */
export interface TitleScopes {
  /** Calques du titre du menu : le décor commun et la vue par défaut. */
  menu: GuiLayer[]
  views: { id: string; label: string; layers: GuiLayer[] }[]
}

/**
 * Sans rattachement, un seul périmètre : tous les calques, comme avant ce champ.
 *
 * @param attachable vues qui peuvent recevoir des calques, dans l'ordre du menu.
 * @param defaultViewId vue par défaut du runtime : le titre du menu la contient.
 */
export function titleScopes(
  layers: GuiLayer[],
  attachable: readonly AttachableView[],
  defaultViewId: string | null,
): TitleScopes {
  const ids = new Set(attachable.map((view) => view.id))
  const owners = attachedViewIds(layers, ids)
  if (owners.size === 0) return { menu: layers, views: [] }
  return {
    menu: layersOfScope(layers, ids, defaultViewId),
    views: attachable
      .filter((view) => owners.has(view.id))
      .map((view) => ({ id: view.id, label: view.name, layers: layersOfScope(layers, ids, view.id) })),
  }
}

/**
 * Les calques qui appartiennent à l'écran affiché, pour un menu dont les vues ont chacune leur titre
 * mais dont aucun calque n'est rattaché (régime hérité).
 *
 * Le jeu ne dessine que le titre de la vue ouverte. L'éditeur, lui, garde TOUS les calques du menu
 * dans une seule liste, sans lien avec les vues : la page de recette masque ceux des vues B, C et D
 * et laisse visibles ceux de la vue A. Peindre cette liste telle quelle montrait la vue A derrière
 * chaque autre, et privait B et C de leur panneau — dont l'avance manquante décalait aussi toutes
 * leurs images vers la gauche.
 *
 * Le titre est la seule source qui dise à quelle vue appartient un calque : un ninepatch en est
 * quand son caractère y figure, les autres quand le titre dessine déjà leur texture.
 */
export interface ViewLayers {
  /** L'arbre à peindre : les calques de l'écran sont rendus visibles, quel que soit leur indicateur. */
  layers: GuiLayer[]
  /**
   * Calques d'un autre écran. Ils restent dans le DOM — la compilation du titre mesure leur boîte —
   * mais ne se peignent pas et ne comptent ni dans les avances ni dans les bandes du titre.
   */
  silentIds: ReadonlySet<string>
}

/**
 * @param title titre de l'écran affiché, jetons résolus.
 * @param isDrawnByTitle vrai pour un calque non-ninepatch que ce titre dessine déjà (par sa texture).
 *        Un texte n'a pas de texture : il n'est jamais reconnu, donc écarté — shortcut: un calque
 *        texte de l'écran affiché n'est plus sélectionnable sur le canevas, à reprendre si la
 *        sélection des textes en vue compte.
 */
export function layersForViewTitle(
  layers: GuiLayer[],
  title: string,
  isDrawnByTitle: (layer: GuiLayer) => boolean,
): ViewLayers {
  const silentIds = new Set<string>()

  const select = (list: GuiLayer[]): GuiLayer[] =>
    list.map((layer) => {
      const children = select(layer.children)
      const drawn = layer.type === 'ninepatch' ? title.includes(ninePatchChar(layer)) : isDrawnByTitle(layer)
      const belongs = drawn || children.some((child) => !silentIds.has(child.id))
      if (!belongs) silentIds.add(layer.id)
      return { ...layer, visible: belongs || layer.visible, children }
    })

  return { layers: select(layers), silentIds }
}
