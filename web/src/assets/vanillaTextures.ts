/**
 * Choix de la texture d'un élément vanilla : celle du resource pack du serveur, ou la copie
 * embarquée.
 *
 * L'éditeur embarque une copie de chaque fond de conteneur pour pouvoir travailler sans serveur.
 * Mais un serveur qui repeint ses menus doit voir **ses** menus : dès que le pack redéfinit la
 * texture, c'est elle qu'il faut peindre, sinon l'aperçu ment sur ce que le joueur verra.
 */

import type { LoadedClientJar } from '../clientjar/clientAssets'
import { textureUrl } from './assetRegistry'

/**
 * URL de la texture à peindre pour [key] (`generic_54.png`, `scroller`, …).
 *
 * [overrides] vient de `fetchVanillaOverrides` : une clé absente veut dire que le pack ne redéfinit
 * rien, pas que la requête a échoué. Dans ce cas on lit le jar client que l'utilisateur a importé
 * ([clientJar]), qui remplace les textures Mojang que le profil public ne livre pas ; sans lui, la
 * copie embarquée (profil hérité) est le bon rendu.
 */
export function vanillaTextureUrl(
  key: string,
  overrides: Readonly<Record<string, string>>,
  clientJar: LoadedClientJar | null,
): string {
  const path = overrides[key]
  if (path) return textureUrl(`/vanilla-textures?path=${encodeURIComponent(path)}`)
  return clientJar?.containerUrl(key) ?? `./container-textures/${key}`
}

/** Vrai quand le pack du serveur redéfinit [key] — pour le dire à l'auteur dans l'interface. */
export function isOverridden(key: string, overrides: Readonly<Record<string, string>>): boolean {
  return Boolean(overrides[key])
}
