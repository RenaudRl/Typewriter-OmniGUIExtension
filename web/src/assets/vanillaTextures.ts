/**
 * Choix de la texture d'un élément vanilla : celle du resource pack du serveur, ou la copie
 * embarquée.
 *
 * L'éditeur embarque une copie de chaque fond de conteneur pour pouvoir travailler sans serveur.
 * Mais un serveur qui repeint ses menus doit voir **ses** menus : dès que le pack redéfinit la
 * texture, c'est elle qu'il faut peindre, sinon l'aperçu ment sur ce que le joueur verra.
 */

import { textureUrl } from './assetRegistry'

/**
 * URL de la texture à peindre pour [key] (`generic_54.png`, `scroller`, …).
 *
 * [overrides] vient de `fetchVanillaOverrides` : une clé absente veut dire que le pack ne redéfinit
 * rien, pas que la requête a échoué — les deux mènent à la copie embarquée, qui est alors le bon
 * rendu.
 */
export function vanillaTextureUrl(key: string, overrides: Readonly<Record<string, string>>): string {
  const path = overrides[key]
  if (!path) return `./container-textures/${key}`
  return textureUrl(`/vanilla-textures?path=${encodeURIComponent(path)}`)
}

/** Vrai quand le pack du serveur redéfinit [key] — pour le dire à l'auteur dans l'interface. */
export function isOverridden(key: string, overrides: Readonly<Record<string, string>>): boolean {
  return Boolean(overrides[key])
}
