import type { AssetRegistry } from '../assets/assetRegistry'
import { glyphAdvance } from '../assets/assetSize'
import type { ContainerMeta } from '../model/container'
import type { GuiLayer } from '../model/layers'
import { ninePatchChar, ninePatchTextureFile, ninePatchKey } from '../model/ninePatch'
import { defaultTextColor } from '../model/textColor'
import { ui } from '../net/text'
import { charAdvance } from '../render/mcfont'
import { ascentFont, glyphMarkup, isValidTextureId } from './titleFonts'
import { compileViewport, type CompiledViewport } from './titleViewport'

/**
 * The Flexbox → MiniMessage compiler (Phase 1-3 of the architecture docs).
 *
 * 1. SPATIAL EXTRACTION — reads the RESOLVED positions of every visual layer
 *    from the live canvas DOM (getBoundingClientRect). The browser's native
 *    flexbox engine has already done the layout math; flex children get their
 *    final coordinates for free.
 * 2. VERTICAL PASS — each drawn glyph needs a font-provider ascent matching
 *    its Y: ascent = (titleOrigin.y + 7) - y. Glyphs whose required ascent
 *    differs from their provider default are collected as font provider
 *    overrides, written by the server into the font `gui:ascent_<n>`, and the
 *    glyph is emitted inside that font (titleFonts.ts).
 * 3. HORIZONTAL PASS — simulates the Minecraft text cursor and emits
 *    <shift:N> tags to move it to each element's X, walking layers in tree
 *    order (= in-game z-order). The server resolves <shift:N> into the
 *    `gui:space` font, whose advances are exact (negative included).
 */

export interface FontProviderOverride {
  assetId: string
  file: string
  char: string
  charEscaped: string
  height: number
  ascent: number
  defaultAscent: number
}

export interface CompileResult {
  /** MiniMessage title string with real glyph characters. */
  title: string
  /** Same string with PUA characters escaped () for display/copy. */
  titleEscaped: string
  fontProviders: FontProviderOverride[]
  warnings: string[]
  elementCount: number
  /**
   * Calques que la compilation a repris dans le titre.
   *
   * En jeu, un tel calque n'existe pas : seul le titre le dessine. Le canvas doit donc cesser de
   * le peindre, sans quoi la même texture apparaît deux fois — une fois comme calque, une fois
   * dans le titre. Le nœud reste en place et mesurable : c'est de lui que la compilation tire
   * les positions.
   */
  compiledLayerIds: string[]
  /** Calques texte écrits en `<gui_line>` ; les autres textes partent en chemin historique (ni alignement ni largeur). */
  guiLineLayerIds: string[]
  /** Viewports défilants à cuire côté serveur (`_compiled_viewports`) ; absent = aucun. */
  viewports?: CompiledViewport[]
}

interface VisualElement {
  kind: 'glyph' | 'text' | 'tile' | 'ninepatch' | 'viewport'
  /** Viewport : clé de sa balise `<gui_viewport:KEY>`. */
  viewportKey?: string
  x: number
  y: number
  layer: GuiLayer
  char?: string
  assetId?: string
  width: number
  height: number
}

const VANILLA_ASCENT = 7

export function compileTitle(
  canvasRoot: HTMLElement,
  layers: GuiLayer[],
  registry: AssetRegistry,
  meta: ContainerMeta,
  zoom: number,
): CompileResult {
  const warnings: string[] = []
  const elements: VisualElement[] = []
  const viewports: CompiledViewport[] = []
  const viewportLineLayerIds: string[] = []
  const canvasRect = canvasRoot.getBoundingClientRect()
  const baselineY = meta.titleOrigin.y + VANILLA_ASCENT

  /** DOM-resolved position of a layer, in native GUI pixels, as if no viewport were scrolled. */
  const resolvedRect = (layerId: string): { x: number; y: number } | null => {
    const el = canvasRoot.querySelector<HTMLElement>(`[data-layer-id="${layerId}"]`)
    if (!el) return null
    const rect = el.getBoundingClientRect()
    const scroll = viewportScroll(el)
    return {
      x: Math.round((rect.left - canvasRect.left) / zoom + scroll.x),
      y: Math.round((rect.top - canvasRect.top) / zoom + scroll.y),
    }
  }

  // ─── Phase 1: collect visual elements in tree order (z-order) ───────────
  const walk = (list: GuiLayer[]) => {
    for (const layer of list) {
      if (!layer.visible) continue

      // Seul le titre compilé est dessiné en jeu : l'opacité n'y existe pas.
      if (layer.opacity !== 1) {
        warnings.push(
          ui(
            `Layer "${layer.name}" : opacité ${Math.round(layer.opacity * 100)} % sans effet en jeu — le calque s'affiche plein.`,
            `Layer "${layer.name}": opacity ${Math.round(layer.opacity * 100)}% has no effect in game — the layer is drawn fully opaque.`,
          ),
        )
      }

      if (layer.type === 'viewport') {
        // Ses enfants partent dans la planche que le serveur découpe ; seuls ses textes restent au titre.
        const pos = resolvedRect(layer.id)
        if (!pos) continue
        const compiled = compileViewport(layer, pos, baselineY, registry, resolvedRect)
        warnings.push(...compiled.warnings)
        viewportLineLayerIds.push(...compiled.lineLayerIds)
        if (compiled.viewport) {
          viewports.push(compiled.viewport)
          elements.push({ kind: 'viewport', x: pos.x, y: pos.y, layer, width: layer.width, height: layer.height, viewportKey: compiled.viewport.key })
        }
        walk(compiled.texts)
        continue
      }

      if (layer.type === 'image') {
        const assetId = layer.src ?? (layer.unicode ? registry.byUnicode.get(layer.unicode)?.id : undefined)
        const asset = assetId ? registry.byId.get(assetId) : undefined
        const pos = resolvedRect(layer.id)
        if (!pos) continue
        if (assetId && !asset) {
          warnings.push(
            ui(
              `Layer "${layer.name}" : asset « ${assetId} » introuvable (supprimé, renommé ou identifiant invalide) — invisible en jeu.`,
              `Layer "${layer.name}": asset "${assetId}" not found (deleted, renamed or invalid id) — invisible in game.`,
            ),
          )
        } else if (!asset || !asset.unicode) {
          warnings.push(
            ui(`Layer "${layer.name}" : aucun glyphe unicode associé — ignoré.`, `Layer "${layer.name}": no unicode glyph assigned — skipped.`),
          )
        } else {
          elements.push({
            kind: 'glyph',
            x: pos.x,
            y: pos.y,
            layer,
            assetId: asset.id,
            char: decodeChar(asset.unicode),
            width: asset.width ?? layer.width,
            height: asset.height ?? layer.height,
          })
        }
      } else if (layer.type === 'text' && (layer.text ?? '').length > 0) {
        const pos = resolvedRect(layer.id)
        if (pos && lineAlphabet(layer, registry, pos.y !== meta.titleOrigin.y)) {
          elements.push({ kind: 'text', x: pos.x, y: pos.y, layer, width: layer.width, height: 8 })
        } else if (pos) {
          // Sans alphabet, le texte part dans la police par défaut : en jeu, il reste sur la ligne du titre.
          if (pos.y !== meta.titleOrigin.y) {
            warnings.push(
              ui(
                `Layer "${layer.name}" : un texte s'affiche en jeu sur la ligne du titre (y = ${meta.titleOrigin.y}), pas à y = ${pos.y}.`,
                `Layer "${layer.name}": in game, text is drawn on the title line (y = ${meta.titleOrigin.y}), not at y = ${pos.y}.`,
              ),
            )
          }
          if (TAG_PATTERN.test(layer.text ?? '')) {
            warnings.push(
              ui(
                `Layer "${layer.name}" : balises et placeholders d'un calque texte s'affichent tels quels en jeu — les mettre dans le nom ou la lore d'un slot.`,
                `Layer "${layer.name}": tags and placeholders of a text layer are shown as is in game — put them in the name or lore of a slot instead.`,
              ),
            )
          }
          elements.push({ kind: 'text', x: pos.x, y: pos.y, layer, width: layer.width, height: 8 })
        }
      } else if (layer.type === 'tilemap') {
        const pos = resolvedRect(layer.id)
        if (pos) {
          const size = layer.tileSize ?? 18
          const cols = layer.tileCols ?? 1
          const tiles = layer.tiles ?? []
          const missingIds: string[] = []
          let missingCount = 0
          let noGlyphCount = 0
          tiles.forEach((assetId, index) => {
            if (!assetId) return
            const asset = registry.byId.get(assetId)
            if (!asset) {
              missingCount++
              if (!missingIds.includes(assetId)) missingIds.push(assetId)
              return
            }
            if (!asset.unicode) {
              noGlyphCount++
              return
            }
            const col = index % cols
            const row = Math.floor(index / cols)
            elements.push({
              kind: 'tile',
              x: pos.x + col * size,
              y: pos.y + row * size,
              layer,
              assetId,
              char: decodeChar(asset.unicode),
              width: asset.width ?? size,
              height: asset.height ?? size,
            })
          })
          if (missingCount > 0) {
            const shown = missingIds.slice(0, 3).join(', ') + (missingIds.length > 3 ? ', …' : '')
            warnings.push(
              ui(
                `Tilemap "${layer.name}" : ${missingCount} case(s) avec un asset introuvable (${shown}) — invisibles en jeu.`,
                `Tilemap "${layer.name}": ${missingCount} cell(s) with a missing asset (${shown}) — invisible in game.`,
              ),
            )
          }
          if (noGlyphCount > 0) {
            warnings.push(
              ui(
                `Tilemap "${layer.name}" : ${noGlyphCount} case(s) dont l'asset n'a pas de glyphe unicode — invisibles en jeu.`,
                `Tilemap "${layer.name}": ${noGlyphCount} cell(s) whose asset has no unicode glyph — invisible in game.`,
              ),
            )
          }
        }
      } else if (layer.type === 'ninepatch') {
        const pos = resolvedRect(layer.id)
        if (pos) {
          const sourceId = layer.src ?? (layer.unicode ? registry.byUnicode.get(layer.unicode)?.id : undefined)
          if (!sourceId || !registry.byId.has(sourceId)) {
            warnings.push(
              ui(`Layer "${layer.name}" : aucun asset source pour le ninepatch — ignoré.`, `Layer "${layer.name}": no source asset for the ninepatch — skipped.`),
            )
          } else if (baselineY - pos.y > layer.height) {
            // Le bitmap d'un ninepatch n'existe que dans `gui:ascent_<n>` : sans repli à sa hauteur d'origine, il disparaît.
            warnings.push(
              ui(
                `Layer "${layer.name}" : ninepatch trop haut (ascent ${baselineY - pos.y} > hauteur ${layer.height}), le client refuserait la police — invisible en jeu. Descendre son bord bas à y = ${baselineY} au moins.`,
                `Layer "${layer.name}": ninepatch too tall (ascent ${baselineY - pos.y} > height ${layer.height}), the client would reject the font — invisible in game. Lower its bottom edge to y = ${baselineY} at least.`,
              ),
            )
          } else {
            elements.push({
              kind: 'ninepatch',
              x: pos.x,
              y: pos.y,
              layer,
              assetId: `ninepatch:${ninePatchKey(layer)}`,
              char: ninePatchChar(layer),
              width: layer.width,
              height: layer.height,
            })
          }
        }
      }

      walk(layer.children)
    }
  }
  walk(layers)

  // ─── Phase 2: font provider ascents per glyph Y ─────────────────────────
  // A glyph drawn at another height than its own goes into the font `gui:ascent_<n>` with the SAME
  // character (see titleFonts.ts). Every other glyph stays in the font that defines it.
  const providerMap = new Map<string, FontProviderOverride>()
  const fontByElement = new Map<VisualElement, string | undefined>()

  const addOverride = (element: VisualElement, file: string, ascent: number, defaultAscent: number) => {
    const key = `${element.assetId}@${ascent}`
    if (!providerMap.has(key)) {
      providerMap.set(key, {
        assetId: element.assetId!,
        file,
        char: element.char!,
        charEscaped: escapeChar(element.char!),
        height: element.height,
        ascent,
        defaultAscent,
      })
    }
    fontByElement.set(element, ascentFont(ascent))
  }

  for (const element of elements) {
    if (element.kind === 'text') {
      warnIfLineTooHigh(element, baselineY, registry, warnings)
      continue
    }
    if (!element.assetId || !element.char) continue
    const requiredAscent = baselineY - element.y
    if (element.kind === 'ninepatch') {
      addOverride(element, ninePatchTextureFile(element.layer), requiredAscent, VANILLA_ASCENT)
      continue
    }
    const asset = registry.byId.get(element.assetId)
    const defaultAscent = asset?.ascent ?? VANILLA_ASCENT
    fontByElement.set(element, asset?.font)
    if (requiredAscent === defaultAscent) continue

    const file = asset?.path ?? ''
    if (!isValidTextureId(file)) {
      warnings.push(
        ui(
          `Layer "${element.layer.name}" : la texture "${file || element.assetId}" n'a pas d'identifiant de pack valide — glyphe laissé à sa hauteur d'origine.`,
          `Layer "${element.layer.name}": texture "${file || element.assetId}" has no valid pack id — glyph left at its original height.`,
        ),
      )
    } else if (requiredAscent > element.height) {
      warnings.push(
        ui(
          `Layer "${element.layer.name}" : trop haut (ascent ${requiredAscent} > hauteur ${element.height}), le client refuserait la police — glyphe laissé à sa hauteur d'origine.`,
          `Layer "${element.layer.name}": too tall (ascent ${requiredAscent} > height ${element.height}), the client would reject the font — glyph left at its original height.`,
        ),
      )
    } else {
      addOverride(element, file, requiredAscent, defaultAscent)
    }
  }

  const providers = [...providerMap.values()]

  // ─── Phase 3: horizontal cursor simulation ──────────────────────────────
  let cursor = 0
  let title = ''
  const centered = meta.titleMode === 'centered'
  const originX = centered ? (meta.titleCenterStartX ?? 0) : meta.titleOrigin.x

  for (const element of elements) {
    const targetX = element.x - originX
    const delta = Math.round(targetX - cursor)
    if (delta !== 0) {
      title += `<shift:${delta}>`
      cursor += delta
    }

    if (element.kind === 'text') {
      const text = element.layer.text ?? ''
      const color = element.layer.color ?? defaultTextColor(registry)
      const alphabet = lineAlphabet(element.layer, registry, element.y !== meta.titleOrigin.y)
      if (alphabet) {
        // Le serveur mesure le texte résolu et ramène le curseur ici : il n'avance pas.
        const { alignment, width } = element.layer
        title += `<gui_line:${baselineY - element.y}:${alignment}:${Math.max(0, Math.round(width))}:${alphabet}>`
          + `<color:${color}>${escapeGuiLineTags(text)}</color></gui_line>`
        continue
      }
      title += `<color:${color}>${escapeMiniMessage(text)}</color>`
      let advance = 0
      for (const char of text) advance += charAdvance(char)
      cursor += advance
    } else if (element.kind === 'viewport') {
      // La trame posée par le serveur recule de sa propre avance : le curseur ne bouge pas.
      title += `<gui_viewport:${element.viewportKey}>`
    } else if (element.char) {
      title += glyphMarkup(element.char, fontByElement.get(element))
      const codepoint = element.char.codePointAt(0) ?? 0
      // Generated ninepatch bitmaps have the exact destination width. Other glyphs advance by the
      // provider's measured advance, which is not the width they are drawn at (assetSize.ts).
      cursor += element.kind === 'ninepatch'
        ? element.width + 1
        : glyphAdvance(registry.byId.get(element.assetId ?? ''), registry, codepoint, element.width)
    }
  }

  // Un écran qui centre son titre (distributeur, four…) le pose en `start + (largeur − start − avance) / 2` :
  // finir à `largeur − start` ramène l'origine sur `start`, où les calques ont été placés. Ailleurs, retour à 0.
  const finalCursor = centered && elements.length > 0 ? meta.widthPx - originX : 0
  if (cursor !== finalCursor) {
    title += `<shift:${Math.round(finalCursor - cursor)}>`
  }

  // Un menu sans aucun calque décoratif n'a rien à compiler : c'est son état normal, pas un
  // avertissement. Ne le signaler que si l'auteur a posé des calques qui n'ont rien produit.
  if (elements.length === 0 && layers.length > 0) {
    warnings.push(
      ui(
        'Aucun élément visuel compilable (image avec glyphe, texte, tilemap, ninepatch).',
        'No compilable visual element (image with a glyph, text, tilemap, ninepatch).',
      ),
    )
  }

  return {
    title,
    titleEscaped: escapeString(title),
    fontProviders: providers,
    warnings,
    elementCount: elements.length,
    // Un ninepatch reste peint par le canevas : son bitmap n'existe que côté serveur, l'aperçu du
    // titre ne peut que réserver sa place (`ninePatchAdvances`).
    // Un texte `<gui_line>` aussi : l'aperçu du titre ne le montre pas, le canevas le place.
    // Un viewport aussi : ses trames n'existent que dans le pack généré par le serveur.
    compiledLayerIds: [...new Set(elements
      .filter((e) => e.kind !== 'ninepatch' && e.kind !== 'viewport' && !(e.kind === 'text' && lineAlphabet(e.layer, registry, e.y !== meta.titleOrigin.y)))
      .map((e) => e.layer.id))],
    guiLineLayerIds: [
      ...elements
        .filter((e) => e.kind === 'text' && lineAlphabet(e.layer, registry, e.y !== meta.titleOrigin.y))
        .map((e) => e.layer.id),
      ...viewportLineLayerIds,
    ],
    ...(viewports.length > 0 ? { viewports } : {}),
  }
}

/**
 * Défilement cumulé, en pixels natifs, des viewports qui contiennent `el` (`data-scroll-x/y` posés par
 * le canevas). Le jeu ne défile jamais : ce décalage de navigation ne doit pas entrer dans le titre.
 */
function viewportScroll(el: HTMLElement): { x: number; y: number } {
  const scroll = { x: 0, y: 0 }
  for (let node = el.parentElement; node; node = node.parentElement) {
    scroll.x += Number(node.dataset.scrollX ?? 0)
    scroll.y += Number(node.dataset.scrollY ?? 0)
  }
  return scroll
}

/**
 * Alphabet du `<gui_line>` d'un calque texte, ou `undefined` pour la sortie historique : seulement
 * si le calque a une police, est hors de la ligne du titre ou porte des balises, et qu'un alphabet existe.
 */
function lineAlphabet(layer: GuiLayer, registry: AssetRegistry, offTitleLine: boolean): string | undefined {
  const needsLine = Boolean(layer.textFont) || offTitleLine || TAG_PATTERN.test(layer.text ?? '')
  return needsLine ? layer.textFont || registry.textAlphabets?.[0] : undefined
}

/**
 * Le serveur écarte du pack la police dérivée d'une `<gui_line>` quand l'ascent demandé fait dépasser
 * la hauteur d'un bitmap de l'alphabet (`GuiFontSet.deriveLine`) : le texte reste alors sur la ligne du
 * titre. Sans limite connue pour l'alphabet, rien n'est vérifié.
 */
function warnIfLineTooHigh(element: VisualElement, baselineY: number, registry: AssetRegistry, warnings: string[]): void {
  const alphabet = lineAlphabet(element.layer, registry, true)
  const limit = alphabet ? registry.textAlphabetMaxAscent?.[alphabet] : undefined
  const ascent = baselineY - element.y
  if (alphabet && limit !== undefined && ascent > limit) {
    warnings.push(
      ui(
        `Layer "${element.layer.name}" : trop haut pour l'alphabet « ${alphabet} » (ascent ${ascent} > maximum ${limit}) — le serveur écarte la police, le texte reste sur la ligne du titre.`,
        `Layer "${element.layer.name}": too tall for the "${alphabet}" alphabet (ascent ${ascent} > maximum ${limit}) — the server drops the font, the text stays on the title line.`,
      ),
    )
  }
}

const TAG_PATTERN =/<[a-z_#!/]/i

function decodeChar(raw: string): string {
  const match = /^\\u([0-9A-Fa-f]{4,6})$/.exec(raw)
  if (match) {
    const codepoint = Number.parseInt(match[1], 16)
    if (Number.isFinite(codepoint)) return String.fromCodePoint(codepoint)
  }
  return raw
}

function escapeChar(char: string): string {
  const codepoint = char.codePointAt(0) ?? 0
  return `\\u${codepoint.toString(16).toUpperCase().padStart(4, '0')}`
}

function escapeString(value: string): string {
  return [...value]
    .map((char) => {
      const codepoint = char.codePointAt(0) ?? 0
      return codepoint >= 0xe000 ? escapeChar(char) : char
    })
    .join('')
}

function escapeMiniMessage(text: string): string {
  return text.replace(/</g, '\\<')
}

/** Line text keeps its tags and placeholders; only a nested gui_line tag would cut the enclosing one (L-14). */
export function escapeGuiLineTags(text: string): string {
  return text.replace(/<(\/?gui_line\b)/gi, '\\<$1')
}
