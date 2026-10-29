import { imageAsset, type AssetRegistry } from '../assets/assetRegistry'
import { knownAssetSize } from '../assets/assetSize'
import type { GuiLayer } from './layers'

/**
 * Propriétés d'un calque que l'inspecteur propose mais que le jeu n'applique pas.
 *
 * En jeu, seul le titre compilé est dessiné (`compileTitle`) : une propriété qu'il ne lit pas n'a
 * aucun effet. L'inspecteur le dit plutôt que de laisser croire à un réglage.
 */

export const NO_EFFECT_IN_GAME = 'sans effet en jeu'
export const GUI_LINE_ONLY = 'n’agit qu’en ligne de police (<gui_line>)'
const GLYPH_KEEPS_ITS_SIZE = 'sans effet en jeu : le glyphe garde la taille de sa texture'
export const EDITOR_ONLY = 'éditeur seulement : le jeu ne lit pas ce réglage'
export const FOLLOWS_FLEX_FLOW = 'sans effet en jeu : la position suit le conteneur flex'
export const VIEWPORT_WHEEL_EDITOR_ONLY =
  'La molette ne défile que dans l’éditeur (mode Navigation) : en jeu, seules les actions gui:viewport des boutons font défiler.'

export type InertField = 'opacity' | 'width' | 'height' | 'alignment' | 'name' | 'x' | 'y'

export interface InertHint {
  hint: string
  /** Le champ n'a aucun usage (désactivé) ; sinon il agit dans certains cas et seule l'infobulle prévient. */
  disabled: boolean
}

/**
 * @param guiLineLayerIds textes que la dernière compilation a écrits en `<gui_line>` ; `null` tant
 *   qu'aucune compilation n'a eu lieu (on ne devine pas le chemin du texte).
 * @param parent calque qui contient celui-ci ; `null` pour une racine. Un conteneur flex pose ses
 *   enfants lui-même : leur X/Y n'est jamais lu.
 */
export function inertHints(
  layer: GuiLayer,
  registry: AssetRegistry,
  guiLineLayerIds: readonly string[] | null,
  parent: GuiLayer | null = null,
): Partial<Record<InertField, InertHint>> {
  const hints: Partial<Record<InertField, InertHint>> = {
    opacity: { hint: NO_EFFECT_IN_GAME, disabled: true },
    name: { hint: EDITOR_ONLY, disabled: false },
  }

  if (parent?.type === 'container') {
    hints.x = { hint: FOLLOWS_FLEX_FLOW, disabled: true }
    hints.y = { hint: FOLLOWS_FLEX_FLOW, disabled: true }
  }

  if (layer.type === 'image' && knownAssetSize(imageAsset(layer, registry)) !== null) {
    hints.width = { hint: GLYPH_KEEPS_ITS_SIZE, disabled: true }
    hints.height = { hint: GLYPH_KEEPS_ITS_SIZE, disabled: true }
  }

  if (layer.type === 'text') {
    hints.height = { hint: NO_EFFECT_IN_GAME, disabled: false }
    if (guiLineLayerIds && !guiLineLayerIds.includes(layer.id)) {
      hints.width = { hint: GUI_LINE_ONLY, disabled: false }
      hints.alignment = { hint: GUI_LINE_ONLY, disabled: false }
    }
  }

  return hints
}
