/**
 * Saisies qui casseraient le menu en jeu, signalées PENDANT la frappe.
 *
 * Mêmes règles que la validation serveur (`MenuValidationService.validateInputs`,
 * `MiniMessageTextValidator`), qui reste seule à refuser l'enregistrement : l'API de l'éditeur se
 * passe de cette interface. Ici, on prévient seulement plus tôt.
 */

import { ui } from '../net/text'

/** Nœud de permission : pas d'espace ni de ponctuation hors `. _ - *`. */
const PERMISSION_NODE = /^[A-Za-z0-9_.*-]+$/

export function permissionIssue(value: string | undefined): string | null {
  if (!value) return null
  return PERMISSION_NODE.test(value)
    ? null
    : ui(
        'Permission mal formée (espace ou caractère interdit) : elle ne correspondra à aucun joueur. Autorisés : lettres, chiffres, . _ - *',
        'Malformed permission (space or forbidden character): it will match no player. Allowed: letters, digits, . _ - *',
      )
}

export function commandIssue(value: string): string | null {
  return value.trim() === ''
    ? ui('Commande vide : le clic enverrait une commande sans texte.', 'Empty command: the click would send a command with no text.')
    : null
}

const TAG = /<(\/?)(!?)([a-zA-Z0-9_#-]+)((?::[^<>]*)?)>/g
const FONT_KEY = /^([a-z0-9_.-]+:)?[a-z0-9_.\-/]+$/
const SHIFT_AMOUNT = /^-?\d{1,5}$/

/** Problèmes CERTAINS d'un texte MiniMessage : décalage illisible, clé de police invalide. */
export function textIssues(text: string | undefined): string[] {
  if (!text) return []
  const issues: string[] = []
  for (const match of text.matchAll(TAG)) {
    if (match[1] === '/') continue
    const name = match[3].toLowerCase()
    const argument = match[4].replace(/^:/, '')
    if (name === 'shift' && !SHIFT_AMOUNT.test(argument)) {
      issues.push(
        ui(
          `${match[0]} : le décalage doit être un entier de pixels (ex. <shift:-8>) ; tel quel il vaut 0.`,
          `${match[0]}: the shift must be a whole number of pixels (e.g. <shift:-8>); as is, it counts as 0.`,
        ),
      )
    } else if (name === 'font' && !FONT_KEY.test(argument)) {
      issues.push(
        ui(
          `${match[0]} : « ${argument} » n'est pas une clé de police (minuscules, chiffres, _ - .).`,
          `${match[0]}: "${argument}" is not a font key (lowercase letters, digits, _ - .).`,
        ),
      )
    }
  }
  return issues
}

/** Balises MiniMessage standard et balises du GUI : tout autre nom est un placeholder. */
const NON_PLACEHOLDER_TAGS = new Set([
  'black', 'dark_blue', 'dark_green', 'dark_aqua', 'dark_red', 'dark_purple', 'gold', 'gray', 'grey',
  'dark_gray', 'dark_grey', 'blue', 'green', 'aqua', 'red', 'light_purple', 'yellow', 'white',
  'color', 'colour', 'c', 'gradient', 'rainbow', 'transition', 'pride', 'shadow', 'reset',
  'bold', 'b', 'italic', 'i', 'em', 'underlined', 'u', 'strikethrough', 'st', 'obfuscated', 'obf',
  'font', 'click', 'hover', 'insertion', 'key', 'lang', 'tr', 'translate', 'lang_or', 'tr_or',
  'translate_or', 'selector', 'sel', 'score', 'nbt', 'data', 'sprite', 'head', 'newline', 'br',
  'shift', 'image', 'confirmation_key', 'line',
])

/** Ce qui se pose au pixel dans un titre : décalage, image, police `gui:*`, glyphe de la zone privée. */
const POSITIONED = /<shift:|<image:|<font:gui:|[\uE000-\uF8FF]/

/**
 * Un placeholder a une largeur VARIABLE (un pseudo de 3 ou de 16 lettres) : tout élément posé au
 * pixel APRÈS lui se déplace avec sa longueur. Rend le premier placeholder fautif, ou null.
 */
export function titlePlaceholderIssue(title: string | undefined): string | null {
  if (!title) return null
  for (const match of title.matchAll(TAG)) {
    if (match[1] === '/' || match[3].startsWith('#')) continue
    if (NON_PLACEHOLDER_TAGS.has(match[3].toLowerCase())) continue
    const after = title.slice((match.index ?? 0) + match[0].length)
    if (!POSITIONED.test(after)) return null
    return ui(
      `${match[0]} a une largeur variable : les éléments posés au pixel après lui (décalage, image, glyphe) ` +
        'bougeront avec sa longueur. Placez les placeholders en fin de titre, après les éléments positionnés.',
      `${match[0]} has a variable width: the pixel-positioned elements after it (shift, image, glyph) ` +
        'will move with its length. Put placeholders at the end of the title, after the positioned elements.',
    )
  }
  return null
}