/**
 * Les couleurs de texte que l'éditeur et le serveur lisent de la même façon : noms MiniMessage,
 * `#rgb` et `#rrggbb`. Une seule table, pour que l'aperçu, le titre compilé et les textes d'un
 * viewport (cuits côté serveur) ne divergent pas.
 */

export const NAMED_COLORS: Record<string, string> = {
  black: '#000000',
  dark_blue: '#0000AA',
  dark_green: '#00AA00',
  dark_aqua: '#00AAAA',
  dark_red: '#AA0000',
  dark_purple: '#AA00AA',
  gold: '#FFAA00',
  gray: '#AAAAAA',
  grey: '#AAAAAA',
  dark_gray: '#555555',
  dark_grey: '#555555',
  blue: '#5555FF',
  green: '#55FF55',
  aqua: '#55FFFF',
  red: '#FF5555',
  light_purple: '#FF55FF',
  yellow: '#FFFF55',
  white: '#FFFFFF',
}

/** Display fallback while the server has not sent its `gui_config.buttonText` colour (offline editor, old server). */
const FALLBACK_TEXT_COLOR = '#FFFFFF'

/** Colour of a text layer that sets none: the server's configured default, else [FALLBACK_TEXT_COLOR]. */
export function defaultTextColor(registry: { textStyle?: { color: string } }): string {
  return (registry.textStyle && resolveTextColor(registry.textStyle.color)) || FALLBACK_TEXT_COLOR
}

const HEX = /^#([0-9a-f]{3}|[0-9a-f]{6})$/i

/** `#RRGGBB` majuscule pour une couleur lisible (nom, `#rgb`, `#rrggbb`), null sinon. */
export function resolveTextColor(color: string): string | null {
  const value = color.trim()
  const hex = HEX.exec(value)
  if (hex) {
    const digits = hex[1].length === 3 ? [...hex[1]].map((c) => c + c).join('') : hex[1]
    return `#${digits.toUpperCase()}`
  }
  return NAMED_COLORS[value.toLowerCase()] ?? null
}
