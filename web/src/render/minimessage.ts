/**
 * Lightweight MiniMessage parser for the WYSIWYG preview.
 *
 * Supports the subset relevant to menu titles: colors (<#hex>, named,
 * <color:...>), <gradient:...>, decorations (bold/italic/underlined/
 * strikethrough/obfuscated), <reset>, and the CraftEngine <shift:N> tag.
 * Interaction tags (<click>, <hover>) are parsed and ignored visually.
 */

import { NAMED_COLORS } from '../model/textColor'

export interface TextStyle {
  color?: string
  gradient?: string[]
  bold?: boolean
  italic?: boolean
  underline?: boolean
  strikethrough?: boolean
  obfuscated?: boolean
  /** Police de la portée (`<font:gui:ascent_3>`) ; l'aperçu en tire la hauteur des glyphes. */
  font?: string
}

export type MiniToken =
  | { kind: 'text'; text: string; style: TextStyle }
  | { kind: 'shift'; px: number }
  /** `<image:namespace:path>` — CraftEngine draws the texture at the cursor. */
  | { kind: 'image'; id: string; style: TextStyle }


const DECORATIONS: Record<string, keyof TextStyle> = {
  bold: 'bold',
  b: 'bold',
  italic: 'italic',
  i: 'italic',
  em: 'italic',
  underlined: 'underline',
  u: 'underline',
  strikethrough: 'strikethrough',
  st: 'strikethrough',
  obfuscated: 'obfuscated',
  obf: 'obfuscated',
}

// `!` ouvre la forme négative d'une décoration (`<!italic>` = `<italic:false>`). L'omettre
// laissait la balise dans le texte : tous les noms d'items BTC s'affichaient « <!italic>Nom ».
const TAG_REGEX = /<(\/?)([!a-zA-Z_#][^<>]*)>/g

/**
 * Balises que MiniMessage consomme sans changer la couleur ni la décoration.
 *
 * Tout ce qui n'est ni ici, ni une couleur, ni une décoration n'est **pas résolu** par le moteur :
 * le joueur lit alors la balise telle quelle, et l'aperçu doit faire de même.
 */
const STRUCTURAL_TAGS = new Set([
  'click', 'hover', 'key', 'lang', 'tr', 'translate', 'insertion', 'font', 'newline', 'br',
  'score', 'selector', 'sel', 'nbt', 'data', 'transition', 'pride', 'shadow_color', 'shadow_colour',
])

interface StyleFrame {
  tag: string
  style: TextStyle
}

/**
 * The readable text of a MiniMessage string: tags dropped, glyph and spacing characters removed.
 *
 * Used for tooltips and labels, where a raw `<gold><b>Nom` and the private-use characters that
 * carry bitmap glyphs would both be noise.
 */
export function plainText(raw: string): string {
  return parseMiniMessage(raw)
    .filter((token): token is Extract<MiniToken, { kind: 'text' }> => token.kind === 'text')
    .map((token) => token.text)
    .join('')
    .replace(new RegExp('[\u005Cu{E000}-\u005Cu{F8FF}]', 'gu'), '')
    .trim()
}

/**
 * Textures qu'un titre dessine déjà — par `<image:id>` ou par un caractère de glyphe.
 *
 * Le canvas s'en sert pour ne pas repeindre un calque que le titre montre : en jeu le calque
 * n'existe pas, seul le titre le rend. Le peindre en plus affichait la même texture deux fois.
 */
export function titleDrawnAssetIds(
  title: string,
  byUnicode: ReadonlyMap<string, { id: string }>,
): Set<string> {
  const ids = new Set<string>()
  for (const token of parseMiniMessage(title)) {
    if (token.kind === 'image') {
      ids.add(token.id)
      continue
    }
    if (token.kind !== 'text') continue
    for (const char of token.text) {
      const asset = byUnicode.get(char)
      if (asset) ids.add(asset.id)
    }
  }
  return ids
}

export function parseMiniMessage(input: string): MiniToken[] {
  const tokens: MiniToken[] = []
  const stack: StyleFrame[] = []
  let current: TextStyle = {}
  let lastIndex = 0

  const pushText = (text: string) => {
    if (text.length > 0) tokens.push({ kind: 'text', text, style: { ...current } })
  }

  const recompute = () => {
    current = {}
    for (const frame of stack) Object.assign(current, frame.style)
  }

  let skipUntil = 0
  for (const match of input.matchAll(TAG_REGEX)) {
    if (match.index < skipUntil) continue
    pushText(input.slice(lastIndex, match.index))
    lastIndex = match.index + match[0].length

    const closing = match[1] === '/'
    const body = match[2].trim()
    const [rawName, ...args] = body.split(':')
    const name = rawName.toLowerCase()

    // `<gui_line>` remet le curseur à son départ en jeu et son calque reste peint par le canevas :
    // le titre n'en montre rien.
    if (name === 'gui_line' && !closing) {
      const end = input.indexOf('</gui_line>', lastIndex)
      skipUntil = lastIndex = end < 0 ? input.length : end + '</gui_line>'.length
      continue
    }

    // `<gui_viewport>` : trame posée par le serveur, curseur inchangé ; le canevas peint le viewport.
    if (name === 'gui_viewport') continue

    if (closing) {
      // Pop the innermost matching frame (MiniMessage semantics).
      for (let i = stack.length - 1; i >= 0; i--) {
        if (stack[i].tag === name || (name.startsWith('#') && stack[i].tag === 'color')) {
          stack.splice(i, 1)
          break
        }
      }
      recompute()
      continue
    }

    // `<!italic>` désactive la décoration jusqu'à la fin de la portée : elle ne s'empile pas,
    // elle retire ce qu'une balise englobante avait posé.
    if (name.startsWith('!')) {
      const decoration = DECORATIONS[name.slice(1)]
      if (decoration) {
        stack.push({ tag: name, style: { [decoration]: false } as TextStyle })
        recompute()
      }
      continue
    }

    if (name === 'reset') {
      stack.length = 0
      recompute()
      continue
    }

    if (name === 'shift') {
      const px = Number.parseInt(args[0] ?? '0', 10)
      if (Number.isFinite(px) && px !== 0) tokens.push({ kind: 'shift', px })
      continue
    }

    // L'identifiant contient lui-même des ':' (`craftengine:gui/menu.png`) : le rejoindre.
    // Sans ce cas, la balise tombait dans les tags inconnus et le titre s'affichait vide alors
    // que CraftEngine la rend en jeu.
    if (name === 'image' && args.length > 0) {
      const id = args.join(':').trim()
      if (id) tokens.push({ kind: 'image', id, style: { ...current } })
      continue
    }

    if (name.startsWith('#')) {
      stack.push({ tag: 'color', style: { color: normalizeHex(rawName), gradient: undefined } })
      recompute()
      continue
    }

    if (name === 'color' || name === 'colour' || name === 'c') {
      const value = args[0]?.trim() ?? ''
      const color = value.startsWith('#') ? normalizeHex(value) : NAMED_COLORS[value.toLowerCase()]
      if (color) {
        stack.push({ tag: 'color', style: { color, gradient: undefined } })
        recompute()
      }
      continue
    }

    if (name in NAMED_COLORS) {
      stack.push({ tag: name, style: { color: NAMED_COLORS[name], gradient: undefined } })
      recompute()
      continue
    }

    if (name === 'gradient') {
      const colors = args
        .map((c) => (c.trim().startsWith('#') ? normalizeHex(c.trim()) : NAMED_COLORS[c.trim().toLowerCase()]))
        .filter((c): c is string => Boolean(c))
      if (colors.length >= 2) {
        stack.push({ tag: 'gradient', style: { gradient: colors, color: undefined } })
        recompute()
      } else {
        pushText(match[0])
      }
      continue
    }

    if (name === 'rainbow') {
      stack.push({
        tag: 'rainbow',
        style: { gradient: ['#FF5555', '#FFFF55', '#55FF55', '#55FFFF', '#5555FF', '#FF55FF'], color: undefined },
      })
      recompute()
      continue
    }

    if (name in DECORATIONS) {
      stack.push({ tag: name, style: { [DECORATIONS[name]]: true } as TextStyle })
      recompute()
      continue
    }

    // Même identifiant à ':' que `<image>` : `<font:gui:ascent_3>`.
    if (name === 'font' && args.length > 0) {
      stack.push({ tag: name, style: { font: args.join(':').trim() } })
      recompute()
      continue
    }

    // Une balise d'interaction n'a pas de style, mais elle est bien consommée : on l'empile pour
    // retrouver sa fermeture. Une balise que MiniMessage ne résout pas, en revanche, arrive
    // **littéralement** au joueur — `<orange>` n'est pas une couleur nommée, et le joueur lit le
    // tag. La masquer donnait un aperçu plus propre que le jeu.
    if (STRUCTURAL_TAGS.has(name)) {
      stack.push({ tag: name, style: {} })
      continue
    }
    pushText(match[0])
  }

  pushText(input.slice(lastIndex))
  return tokens
}

function normalizeHex(hex: string): string {
  let value = hex.startsWith('#') ? hex : `#${hex}`
  if (value.length === 4) {
    value = `#${value[1]}${value[1]}${value[2]}${value[2]}${value[3]}${value[3]}`
  }
  return value.toUpperCase()
}

/** Strips all tags — used to measure plain-text advance. */
export function stripTags(input: string): string {
  return input.replace(TAG_REGEX, '')
}
