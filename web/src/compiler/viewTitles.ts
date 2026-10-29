import type { AssetRegistry } from '../assets/assetRegistry'
import type { ContainerMeta } from '../model/container'
import type { TitleScopes } from '../model/viewLayers'
import { ui } from '../net/text'
import { compileTitle, type CompileResult, type FontProviderOverride } from './titleCompiler'

/**
 * Compilation du titre du menu et du titre de chaque vue qui a ses propres calques.
 *
 * La compilation mesure le DOM du canevas. Aucune vue n'est rendue à part : le canevas garde TOUS
 * les calques dans son arbre (ceux des autres vues sont silencieux : `visibility: hidden`, donc
 * mesurables), et chaque périmètre est compilé sur ce même DOM avec la liste de calques qui lui
 * revient. C'est exact parce qu'un calque racine est positionné en absolu : sa boîte ne dépend ni
 * d'un frère racine, ni d'une autre vue. Un calque imbriqué suit la vue de sa racine, donc un
 * conteneur flex ne se partage jamais entre deux périmètres. Rendre chaque vue hors écran
 * demanderait un second arbre React, ses chargements d'images et ses polices, pour mesurer les
 * mêmes boîtes.
 */

export interface ScopeCompiles {
  /**
   * Ce que l'éditeur persiste en une fois : titre du menu, mais fournisseurs de polices, calques
   * compilés et avertissements de TOUS les périmètres — le reçu `_compiled_font_providers` est unique
   * par entrée et le serveur y cherche les glyphes des titres de vue comme celui du menu
   * (`GuiFontSet.compiledOf`). `elementCount`, lui, reste celui du seul périmètre du menu : il décide
   * qui possède le titre du menu, et des calques sur une autre vue ne le lui donnent pas.
   */
  merged: CompileResult
  /** Compilation de chaque vue qui a ses calques, par identifiant de vue. */
  views: Record<string, CompileResult>
}

export function compileScopes(
  canvasRoot: HTMLElement,
  scopes: TitleScopes,
  registry: AssetRegistry,
  meta: ContainerMeta,
  zoom: number,
): ScopeCompiles {
  const menu = compileTitle(canvasRoot, scopes.menu, registry, meta, zoom)
  if (scopes.views.length === 0) return { merged: menu, views: {} }

  const views: Record<string, CompileResult> = {}
  for (const view of scopes.views) views[view.id] = compileTitle(canvasRoot, view.layers, registry, meta, zoom)
  return { merged: mergeCompiles(menu, scopes, views), views }
}

function mergeCompiles(menu: CompileResult, scopes: TitleScopes, views: Record<string, CompileResult>): CompileResult {
  const all = [menu, ...scopes.views.map((view) => views[view.id])]
  const providers = new Map<string, FontProviderOverride>()
  for (const compile of all) {
    for (const provider of compile.fontProviders) providers.set(`${provider.assetId}@${provider.ascent}`, provider)
  }

  const titles = [
    ...(menu.elementCount > 0 ? [{ label: ui('Titre du menu', 'Menu title'), title: menu.title }] : []),
    ...scopes.views.flatMap((view) =>
      views[view.id].elementCount > 0 ? [{ label: view.label, title: views[view.id].title }] : []),
  ]

  return {
    ...menu,
    fontProviders: [...providers.values()],
    warnings: [...new Set([...all.flatMap((compile) => compile.warnings), ...indistinguishableTitleWarnings(titles)])],
    compiledLayerIds: [...new Set(all.flatMap((compile) => compile.compiledLayerIds))],
    guiLineLayerIds: [...new Set(all.flatMap((compile) => compile.guiLineLayerIds))],
    // Même règle que le reçu de polices : un seul champ par entrée, pour le menu et toutes ses vues.
    ...mergedViewports(all),
  }
}

function mergedViewports(all: readonly CompileResult[]): Pick<CompileResult, 'viewports'> {
  const byKey = new Map(all.flatMap((compile) => compile.viewports ?? []).map((viewport) => [viewport.key, viewport]))
  return byKey.size > 0 ? { viewports: [...byKey.values()] } : {}
}

/**
 * Le titre tel que `GuiFactory.applyTitle` le compare : sans police. Le jeu rapproche des chaînes
 * legacy, qui ignorent `<font:…>`; la hauteur d'une `<gui_line>` ne vit, elle aussi, que dans la
 * police dérivée. Approximation : les `<shift:N>` restent, ils ont un texte propre.
 */
export function legacyTitle(title: string): string {
  return title.replace(/<font:[^>]*>|<\/font>/g, '').replace(/<gui_line:-?\d+:/g, '<gui_line:')
}

/**
 * Piège F7 : deux titres qui ne diffèrent que par la police ont le même texte legacy, donc le jeu ne
 * renvoie pas le titre en passant de l'un à l'autre — l'écran garde l'ancien. Un avertissement par
 * groupe de titres distincts au même texte legacy.
 *
 * @param titles les titres que le joueur peut voir tour à tour, avec le nom qui les désigne.
 */
export function indistinguishableTitleWarnings(titles: readonly { label: string; title: string }[]): string[] {
  const groups = new Map<string, { label: string; title: string }[]>()
  for (const entry of titles) {
    const key = legacyTitle(entry.title)
    groups.set(key, [...(groups.get(key) ?? []), entry])
  }
  return [...groups.values()]
    .filter((group) => new Set(group.map((entry) => entry.title)).size > 1)
    .map((group) =>
      ui(
        `${group.map((entry) => `« ${entry.label} »`).join(' et ')} ne diffèrent que par la police de leur titre : `
          + `en jeu, le titre n'est pas renvoyé quand on passe de l'un à l'autre — l'écran garderait l'ancien (F7).`,
        `${group.map((entry) => `"${entry.label}"`).join(' and ')} only differ by the font of their title: `
          + `in game, the title is not sent again when switching from one to the other — the screen would keep the old one (F7).`,
      ))
}
