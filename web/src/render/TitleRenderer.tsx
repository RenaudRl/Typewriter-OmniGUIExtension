import { Fragment, useMemo } from 'react'
import type { CSSProperties, ReactNode } from 'react'
import { assetPreviewUrl, glyphFor, resolveLayerSrc, type AssetRegistry } from '../assets/assetRegistry'
import { glyphAdvance } from '../assets/assetSize'
import { DEFAULT_TITLE_TINT, fontAscent, GLYPH_TINT } from '../compiler/titleFonts'
import { AssetImage } from './AssetImage'
import type { ContainerMeta } from '../model/container'
import { ui } from '../net/text'
import { charAdvance } from './mcfont'
import { parseMiniMessage, type TextStyle } from './minimessage'
import { TTF_TITLE_FONT, type BitmapGlyph, type TitleFont } from './titleFont'
import { useTitleFont } from './useTitleFont'

/**
 * Renders a menu title MiniMessage string the way the Minecraft client does:
 * a cursor advances left→right; text advances it by glyph widths, <shift:N>
 * tags and negative-space font characters move it, and bitmap glyphs (custom
 * textures mapped to PUA characters) are drawn at the cursor position.
 *
 * Placement follows the vanilla *Screen classes: left-anchored (chests, most
 * blocks), centered (dispenser, furnace, brewing stand, merchant), or absent
 * (beacon). Bitmap glyph verticals use the provider ascent relative to the
 * vanilla text baseline (ascent 7).
 */

interface TitleRendererProps {
  title: string
  registry: AssetRegistry
  meta: ContainerMeta
  /**
   * Caractères que le titre porte mais que le canevas dessine lui-même, avec leur avance : les
   * ninepatch, dont le bitmap n'existe que côté serveur. Sans eux, le curseur les prenait pour du
   * texte et décalait toute la suite du titre.
   */
  drawnByCanvas?: ReadonlyMap<number, number>
  /** Bande à peindre (voir `Placed.band`) ; la 0 est celle d'avant tout ninepatch. */
  band?: number
  /** Dernière bande que l'appelant peint : un titre qui porte plus de ninepatch que de calques y range le reste. */
  bandCount?: number
}

const NO_ADVANCES: ReadonlyMap<number, number> = new Map()

interface Placed {
  key: string
  node: ReactNode
  /**
   * Nombre de caractères que le canevas dessine (ninepatch) passés avant cet élément. En jeu tout
   * le titre est une seule chaîne, dans l'ordre de l'arbre ; ici le canevas peint ses ninepatch par
   * des calques CSS, donc la bande dit sous lequel de ces calques l'élément doit passer.
   */
  band: number
}

const VANILLA_ASCENT = 7
const TITLE_LINE_HEIGHT = 8

/**
 * Zones à usage privé : c'est là que vivent glyphes bitmap et caractères d'espacement — celle du plan
 * de base ET les plans 15-16, où `ninePatchCodepoint` place les textures 9-slice (F0000+).
 */
function isPrivateUse(codepoint: number): boolean {
  return (codepoint >= 0xe000 && codepoint <= 0xf8ff) || (codepoint >= 0xf0000 && codepoint <= 0x10fffd)
}

export function TitleRenderer({ title, registry, meta, drawnByCanvas = NO_ADVANCES, band = 0, bandCount = 0 }: TitleRendererProps) {
  const font = useTitleFont()
  const { placed: allPlaced, advance } = useMemo(
    () => layoutTitle(title, registry, drawnByCanvas, font),
    [title, registry, drawnByCanvas, font],
  )
  const placed = allPlaced.filter((item) => Math.min(item.band, bandCount) === band)

  if (meta.titleMode === 'none' || placed.length === 0) return null

  let originX = meta.titleOrigin.x
  if (meta.titleMode === 'centered') {
    // Screens center on font.width(title): the total cursor advance.
    const start = meta.titleCenterStartX ?? 0
    originX = start + Math.round((meta.widthPx - start - Math.max(0, advance)) / 2)
  }

  return (
    <div
      className="title-layer"
      // Posée par-dessus des calques, une bande ne doit pas leur voler le clic : ils restent sélectionnables.
      style={{ position: 'absolute', left: originX, top: meta.titleOrigin.y, height: 8, pointerEvents: band > 0 ? 'none' : undefined }}
    >
      {placed.map((item) => (
        <Fragment key={item.key}>{item.node}</Fragment>
      ))}
    </div>
  )
}

/**
 * Exporté pour les tests : l'aperçu doit relire un titre compilé aux positions de la compilation.
 * [font] ne change que le dessin des lettres : leurs positions viennent toujours de `charAdvance`.
 */
export function layoutTitle(
  title: string,
  registry: AssetRegistry,
  drawnByCanvas: ReadonlyMap<number, number> = NO_ADVANCES,
  font: TitleFont = TTF_TITLE_FONT,
  /** Color of the runs that name none: a text layer keeps its own color under tags that set none. */
  baseColor?: string,
): { placed: Placed[]; advance: number } {
  const tokens = parseMiniMessage(title).map((token) =>
    baseColor && token.kind !== 'shift' && !token.style.color ? { ...token, style: { ...token.style, color: baseColor } } : token,
  )
  const placed: Placed[] = []
  let cursor = 0
  let sequence = 0
  let band = 0

  for (const token of tokens) {
    if (token.kind === 'shift') {
      cursor += token.px
      continue
    }

    if (token.kind === 'image') {
      const asset = registry.byId.get(token.id)
      if (!asset) {
        // Une texture absente du registre n'a ni taille ni fichier à demander : un repère nommant
        // l'id remplace l'image (forcée à 8 px, elle ressemblait à un défaut du titre). Le curseur ne
        // bouge pas ; les titres CraftEngine positionnent de toute façon chaque élément par un
        // `<shift:N>` explicite.
        placed.push({
          key: `i${sequence++}`,
          band,
          node: (
            <span
              className="title-image unresolved"
              title={unresolvedImageTitle(token.id)}
              style={{ position: 'absolute', left: cursor, top: 0, width: TITLE_LINE_HEIGHT, height: TITLE_LINE_HEIGHT }}
            >
              {unresolvedMark(font)}
            </span>
          ),
        })
        continue
      }
      const width = asset.width
      placed.push({
        key: `i${sequence++}`,
        band,
        node: titleImage({
          src: resolveLayerSrc(token.id, registry),
          assetId: token.id,
          alt: '',
          title: token.id,
          className: 'title-image',
          left: cursor,
          top: VANILLA_ASCENT - (asset.ascent ?? VANILLA_ASCENT),
          width,
          height: asset.height ?? TITLE_LINE_HEIGHT,
          tint: glyphTint(token.style),
        }),
      })
      // Une image résolue est un glyphe de police pour le client : il avance de l'avance mesurée
      // (largeur opaque PLUS l'espacement d'un pixel), comme pour les glyphes PUA plus bas.
      // L'omettre décalait de 1 px toute image de titre, écart mesuré au banc sur la batterie A5.
      cursor += asset.advance ?? (width === undefined ? 0 : width + 1)
      continue
    }

    // Split the text run into glyph chars, space-font chars, and plain runs.
    let plainRun = ''
    // Chaque lettre est posée à SA position, calculée avec les avances du client. Laisser le
    // navigateur enchaîner la série appliquait les avances du TTF, qui n'est qu'une approximation :
    // « Menu » sortait 2 px trop court, écart mesuré au pixel contre le vrai client (R4.9, 28/09).
    const flushPlain = () => {
      if (!plainRun) return
      const runWidth = measurePlain(plainRun, token.style)
      let offset = 0
      for (const char of plainRun) {
        placed.push({
          key: `t${sequence++}`,
          band,
          node: letterNode(font, char, token.style, cursor + offset, { runWidth, offset }),
        })
        offset += measurePlain(char, token.style)
      }
      cursor += runWidth
      plainRun = ''
    }

    for (const char of token.text) {
      const codepoint = char.codePointAt(0) ?? 0
      const asset = glyphFor(registry, char, token.style.font)

      if (asset) {
        flushPlain()
        // Le client dessine la case entière (`asset.width`) et n'avance que de la partie opaque
        // (`glyphAdvance`) : un seul nombre pour les deux écrasait les textures à marge transparente.
        const width = asset.width ?? 16
        const height = asset.height ?? width
        // Un glyphe déplacé verticalement est rangé dans `gui:ascent_<n>` : c'est cette police, pas
        // l'asset, qui fixe sa hauteur en jeu.
        const ascent = fontAscent(token.style.font) ?? asset.ascent ?? VANILLA_ASCENT
        const x = cursor
        placed.push({
          key: `g${sequence++}`,
          band,
          node: titleImage({
            src: assetPreviewUrl(asset),
            assetId: asset.id,
            alt: asset.name,
            left: x,
            // Font provider math: glyph top = baseline - ascent.
            // Baseline sits VANILLA_ASCENT px below the title origin.
            top: VANILLA_ASCENT - ascent,
            width,
            height,
            tint: glyphTint(token.style),
          }),
        })
        cursor += glyphAdvance(asset, registry, codepoint)
        continue
      }

      const canvasAdvance = drawnByCanvas.get(codepoint)
      if (canvasAdvance !== undefined) {
        flushPlain()
        band++
        cursor += canvasAdvance
        continue
      }

      const knownWidth = registry.glyphWidths.get(codepoint)
      if (knownWidth !== undefined && isPrivateUse(codepoint)) {
        // Negative-space font character: pure cursor movement, nothing drawn.
        // La condition sur la zone privée n'est pas une précaution : `glyphWidths` porte AUSSI la
        // largeur des caractères de texte ordinaires (GuiTextFontCache). Sans elle, chaque lettre
        // d'un titre était prise pour un espacement et le texte disparaissait de l'aperçu.
        flushPlain()
        cursor += knownWidth
        continue
      }

      if (fontAscent(token.style.font) !== undefined) {
        // Une police `gui:ascent_<n>` ne porte que des glyphes de titre : une lettre n'y existe pas,
        // et le client dessine à sa place le glyphe manquant. Vu au pixel (R4.9, 28/09) : l'aperçu
        // montrait un « B » abaissé là où le joueur voit un rectangle vide.
        flushPlain()
        placed.push({ key: `m${sequence++}`, band, node: <span style={missingGlyphCss(cursor, token.style)} /> })
        cursor += MISSING_GLYPH_ADVANCE
        continue
      }

      plainRun += char
    }
    flushPlain()
  }

  return { placed, advance: cursor }
}

function unresolvedImageTitle(id: string): string {
  return ui(
    `Image « ${id} » non résolue : absente du registre des assets. Importez-la ou corrigez l’identifiant.`,
    `Image “${id}” not resolved: it is missing from the asset registry. Import it or fix the id.`,
  )
}

/** The "?" of a missing image: a letter of the sheets when the title is drawn from them, so no system font paints it. */
function unresolvedMark(font: TitleFont): ReactNode {
  if (font.source === 'ttf') return '?'
  return letterNode(font, '?', { color: UNRESOLVED_COLOR }, 0, { runWidth: charAdvance('?'), offset: 0 })
}

const UNRESOLVED_COLOR = 'var(--danger, #d9534f)'

/**
 * Teinte que le client multiplie à un glyphe : la couleur du texte, ou le gris du titre sans couleur.
 * Le blanc laisse la texture intacte (c'est ce que pose la compilation) ; sous un dégradé la couleur
 * dépend du caractère, on ne devine pas.
 */
function glyphTint(style: TextStyle): string | undefined {
  if (style.gradient) return undefined
  const tint = style.color ?? DEFAULT_TITLE_TINT
  return tint.toUpperCase() === GLYPH_TINT ? undefined : tint
}

interface TitleImageSpec {
  src: string
  assetId: string
  alt: string
  title?: string
  className?: string
  left: number
  top: number
  width?: number
  height?: number
  tint?: string
}

/**
 * Image de titre posée à sa place. Avec une teinte, le navigateur ne sait pas multiplier une image par
 * une couleur : on superpose un aplat de la teinte (`multiply`) découpé à l'alpha de l'image, dans un
 * groupe isolé pour que seul le glyphe soit teinté. La boîte porte `left`/`top`/`width`/`height`
 * dans les deux cas. Sans taille connue, pas de teinte (l'aplat n'aurait pas de boîte à remplir).
 */
function titleImage({ src, assetId, alt, title, className, left, top, width, height, tint }: TitleImageSpec): ReactNode {
  const box: CSSProperties = { position: 'absolute', left, top, width, height }
  if (!tint || width === undefined || height === undefined) {
    return (
      <AssetImage
        src={src}
        assetId={assetId}
        alt={alt}
        title={title}
        className={className}
        draggable={false}
        style={{ ...box, imageRendering: 'pixelated' }}
      />
    )
  }
  const mask = `url("${src}")`
  return (
    <span className="title-tinted" data-tint={tint} style={{ ...box, isolation: 'isolate' }}>
      <AssetImage
        src={src}
        assetId={assetId}
        alt={alt}
        title={title}
        className={className}
        draggable={false}
        style={{ display: 'block', width: '100%', height: '100%', imageRendering: 'pixelated' }}
      />
      <span
        style={{
          position: 'absolute',
          inset: 0,
          background: tint,
          mixBlendMode: 'multiply',
          maskImage: mask,
          WebkitMaskImage: mask,
          maskSize: '100% 100%',
          WebkitMaskSize: '100% 100%',
          pointerEvents: 'none',
        }}
      />
    </span>
  )
}

/** Glyphe manquant du client : cadre de 5 × 8, avance de 6. */
const MISSING_GLYPH_ADVANCE = 6

function missingGlyphCss(x: number, style: TextStyle): CSSProperties {
  return {
    position: 'absolute',
    left: x,
    top: 0,
    width: MISSING_GLYPH_ADVANCE - 1,
    height: TITLE_LINE_HEIGHT,
    boxSizing: 'border-box',
    border: `1px solid ${style.color ?? '#3F3F3F'}`,
  }
}

function measurePlain(text: string, style: TextStyle): number {
  let width = 0
  for (const char of text) {
    width += charAdvance(char) + (style.bold ? 1 : 0)
  }
  return width
}

/** Place d'une lettre dans sa série : un dégradé s'étend sur toute la série, pas sur chaque lettre. */
interface RunSlice {
  runWidth: number
  offset: number
}

/** One letter of a text run, drawn from the sheets of [font]; the TTF only in the inherited profile. */
function letterNode(font: TitleFont, char: string, style: TextStyle, x: number, slice: RunSlice): ReactNode {
  if (font.source === 'ttf') return <span style={textCss(style, x, slice)}>{char}</span>
  const glyph = font.glyph(char.codePointAt(0) ?? 0)
  // No sheet has it: the client's own answer is a box, and a box needs no font.
  if (!glyph) return <span style={missingGlyphCss(x, style)} />
  return bitmapLetter(glyph, char, style, x, slice)
}

/** The strike-through and underline of the client, as 1 px bars below the title origin. */
const STRIKETHROUGH_Y = 4
const UNDERLINE_Y = 8
/** The client shears an italic glyph by a quarter of its height. */
const ITALIC_SKEW = 'skewX(-14deg)'

function bitmapLetter(glyph: BitmapGlyph, char: string, style: TextStyle, x: number, slice: RunSlice): ReactNode {
  const top = VANILLA_ASCENT - glyph.ascent
  const width = glyph.cellWidth * glyph.scale
  const height = glyph.cellHeight * glyph.scale
  const boldOffset = style.bold ? 1 : 0
  const advance = charAdvance(char) + boldOffset

  const paint = (dx: number): CSSProperties => {
    const sheet = `url("${glyph.sheetUrl}")`
    const css: CSSProperties = {
      position: 'absolute',
      left: dx,
      top: 0,
      width,
      height,
      backgroundColor: style.color ?? '#3F3F3F', // vanilla title color
      maskImage: sheet,
      WebkitMaskImage: sheet,
      maskRepeat: 'no-repeat',
      maskSize: `${glyph.sheetWidth * glyph.scale}px ${glyph.sheetHeight * glyph.scale}px`,
      maskPosition: `${-glyph.x * glyph.scale}px ${-glyph.y * glyph.scale}px`,
      imageRendering: 'pixelated',
    }
    if (style.gradient && style.gradient.length >= 2) {
      css.backgroundColor = undefined
      css.backgroundImage = `linear-gradient(90deg, ${style.gradient.join(', ')})`
      css.backgroundSize = `${slice.runWidth}px 100%`
      css.backgroundPosition = `${-(slice.offset + dx)}px 0`
    }
    return css
  }
  const bar = (y: number): CSSProperties => ({ ...paint(0), top: y - top, width: advance, height: 1, maskImage: 'none', WebkitMaskImage: 'none' })

  return (
    <span
      className="title-glyph"
      style={{
        position: 'absolute',
        left: x,
        top,
        width: width + boldOffset,
        height,
        transform: style.italic ? ITALIC_SKEW : undefined,
        transformOrigin: `0 ${VANILLA_ASCENT - top}px`,
      }}
    >
      <span style={paint(0)} />
      {style.bold && <span style={paint(boldOffset)} />}
      {style.strikethrough && <span style={bar(STRIKETHROUGH_Y)} />}
      {style.underline && <span style={bar(UNDERLINE_Y)} />}
    </span>
  )
}

function textCss(style: TextStyle, x: number, slice: RunSlice): CSSProperties {
  const css: CSSProperties = {
    position: 'absolute',
    left: x,
    top: 0,
    fontFamily: "'MinecraftPreview', monospace",
    fontSize: 8,
    lineHeight: '8px',
    whiteSpace: 'pre',
    color: style.color ?? '#3F3F3F', // vanilla title color
    fontWeight: style.bold ? 700 : 400,
    fontStyle: style.italic ? 'italic' : 'normal',
  }
  const decorations = [
    style.underline ? 'underline' : null,
    style.strikethrough ? 'line-through' : null,
  ].filter(Boolean)
  if (decorations.length > 0) css.textDecoration = decorations.join(' ')

  if (style.gradient && style.gradient.length >= 2) {
    css.background = `linear-gradient(90deg, ${style.gradient.join(', ')})`
    css.backgroundSize = `${slice.runWidth}px 100%`
    css.backgroundPosition = `${-slice.offset}px 0`
    css.WebkitBackgroundClip = 'text'
    css.backgroundClip = 'text'
    css.color = 'transparent'
  }
  return css
}
