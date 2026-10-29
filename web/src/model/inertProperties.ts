import { imageAsset, type AssetRegistry } from '../assets/assetRegistry'
import { knownAssetSize } from '../assets/assetSize'
import { ui } from '../net/text'
import type { GuiLayer } from './layers'

/**
 * Propriétés d'un calque que l'inspecteur propose mais que le jeu n'applique pas.
 *
 * En jeu, seul le titre compilé est dessiné (`compileTitle`) : une propriété qu'il ne lit pas n'a
 * aucun effet. L'inspecteur le dit plutôt que de laisser croire à un réglage.
 */

// Functions, not constants: the profile is only known after the first health call, long after this module loads.
export const noEffectInGame = () => ui('sans effet en jeu', 'no effect in game')
export const guiLineOnly = () => ui('n’agit qu’en ligne de police (<gui_line>)', 'only applies to a font line (<gui_line>)')
const glyphKeepsItsSize = () =>
  ui('sans effet en jeu : le glyphe garde la taille de sa texture', 'no effect in game: the glyph keeps the size of its texture')
export const editorOnly = () => ui('éditeur seulement : le jeu ne lit pas ce réglage', 'editor only: the game does not read this setting')
export const followsFlexFlow = () =>
  ui('sans effet en jeu : la position suit le conteneur flex', 'no effect in game: the position follows the flex container')
export const viewportWheelEditorOnly = () =>
  ui(
    'La molette ne défile que dans l’éditeur (mode Navigation) : en jeu, seules les actions gui:viewport des boutons font défiler.',
    'The wheel only scrolls in the editor (Navigation mode): in game, only the gui:viewport actions of buttons scroll.',
  )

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
    opacity: { hint: noEffectInGame(), disabled: true },
    name: { hint: editorOnly(), disabled: false },
  }

  if (parent?.type === 'container') {
    hints.x = { hint: followsFlexFlow(), disabled: true }
    hints.y = { hint: followsFlexFlow(), disabled: true }
  }

  if (layer.type === 'image' && knownAssetSize(imageAsset(layer, registry)) !== null) {
    hints.width = { hint: glyphKeepsItsSize(), disabled: true }
    hints.height = { hint: glyphKeepsItsSize(), disabled: true }
  }

  if (layer.type === 'text') {
    hints.height = { hint: noEffectInGame(), disabled: false }
    if (guiLineLayerIds && !guiLineLayerIds.includes(layer.id)) {
      hints.width = { hint: guiLineOnly(), disabled: false }
      hints.alignment = { hint: guiLineOnly(), disabled: false }
    }
  }

  return hints
}
