/**
 * Polices des titres compilés — miroir de `GuiFonts.kt` et `TextureIds.kt` côté serveur.
 *
 * Aucun glyphe de titre ne vit dans `minecraft:default` (décision D-F2, 2026-09-27). Un glyphe placé
 * à une autre hauteur que la sienne va dans la police `gui:ascent_<n>` : le même caractère peut
 * ainsi exister à plusieurs hauteurs, car deux polices distinctes ne se masquent pas. Dans une même
 * police, le premier fournisseur qui définit un caractère l'emporte — c'est pourquoi l'ancien
 * override, qui réutilisait le caractère dans `minecraft:default`, était ignoré.
 */

const DEFAULT_FONT = 'minecraft:default'

/** Police d'un glyphe de titre placé à la hauteur `ascent` (`neg` pour un ascent négatif). */
export function ascentFont(ascent: number): string {
  return ascent < 0 ? `gui:ascent_neg${-ascent}` : `gui:ascent_${ascent}`
}

/** Inverse de [ascentFont] : l'ascent qu'impose la police, ou `undefined` pour toute autre police. */
export function fontAscent(font: string | undefined): number | undefined {
  const match = /^gui:ascent_(neg)?(\d+)$/.exec(font ?? '')
  if (!match) return undefined
  const value = Number.parseInt(match[2], 10)
  return match[1] ? -value : value
}

/**
 * Teinte d'un glyphe de titre. Le client MULTIPLIE la texture d'un glyphe par la couleur du texte,
 * et un titre de conteneur est gris foncé par défaut (`0x404040`). Un glyphe sans couleur sortait
 * donc à 25 % de sa luminosité : mesuré au pixel le 28/09 (R3.4, orange 255,123,0 rendu 49,25,6),
 * alors que le canevas de l'éditeur le peint en pleine couleur. Le blanc laisse la texture intacte.
 */
export const GLYPH_TINT = '#FFFFFF'

/** Gris foncé du titre d'un conteneur : la teinte d'un glyphe dont le texte n'a pas de couleur. */
export const DEFAULT_TITLE_TINT = '#404040'

/** Le caractère teint en blanc, enveloppé dans sa police sauf si c'est celle du texte environnant. */
export function glyphMarkup(char: string, font: string | undefined): string {
  const glyph = !font || font === DEFAULT_FONT ? char : `<font:${font}>${char}</font>`
  return `<color:${GLYPH_TINT}>${glyph}</color>`
}

const NAMESPACE = /^[a-z0-9_.-]+$/
const PATH = /^[a-z0-9_./-]+\.png$/

/**
 * Vrai pour un identifiant de texture qu'un fournisseur de police accepte (`ns:chemin.png` ou
 * `chemin.png`). Un identifiant invalide fait tomber toute la police côté client : le serveur
 * l'écarte de toute façon (`GuiFontSet`), l'éditeur le signale avant.
 */
export function isValidTextureId(id: string): boolean {
  const separator = id.indexOf(':')
  const namespace = separator < 0 ? 'minecraft' : id.slice(0, separator)
  const path = separator < 0 ? id : id.slice(separator + 1)
  return NAMESPACE.test(namespace) && PATH.test(path) && !path.includes('..')
}
