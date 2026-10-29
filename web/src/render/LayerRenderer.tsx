import { useEffect, useState } from 'react'
import type { CSSProperties, ReactNode, WheelEvent } from 'react'
import { assetPreviewUrl, imageAsset, resolveLayerSrc, type AssetRegistry } from '../assets/assetRegistry'
import { knownAssetSize, loadNaturalSize } from '../assets/assetSize'
import { UNSET_FLEX, type FlexProps, type GuiLayer } from '../model/layers'
import { insetOf, ninePatchCenterTiles } from '../model/ninePatch'
import { defaultTextColor } from '../model/textColor'
import { isDynamicViewportText, overlayFits, viewportGeometry, viewportOffset } from '../model/viewport'
import { isPublicProfile } from '../net/health'
import { ui } from '../net/text'
import type { EditorMode } from '../state/editorStore'
import { AssetImage } from './AssetImage'
import { BitmapText } from './BitmapText'
import { MC_FONT_FAMILY } from './mcfont'
import { parseMiniMessage } from './minimessage'

/**
 * Recursive renderer for the visual layer tree.
 *
 * - image     → texture drawn at (x, y), pixelated
 * - text      → Minecraft-font text
 * - container → NATIVE CSS FLEXBOX (the browser is the layout engine)
 * - viewport  → clipped area; scrollable with the wheel in navigation mode
 * - tilemap   → cols×rows glyph matrix, paintable in edit mode
 *
 * Interaction is delegated to MenuCanvas through data attributes
 * (data-layer-id, data-tile-index, data-resize-handle) so this component
 * stays presentational.
 */

interface LayerRendererProps {
  layer: GuiLayer
  registry: AssetRegistry
  mode: EditorMode
  /** True when the parent is a flex container (position comes from flexbox). */
  inFlexFlow?: boolean
  selectedLayerId?: string | null
  /**
   * Calques que le titre compilé dessine déjà. Leur nœud reste en place — la compilation le
   * mesure — mais sa peinture est éteinte : c'est le titre qui montre le vrai rendu.
   */
  compiledLayerIds?: ReadonlySet<string>
  /**
   * Calques d'un autre écran que celui affiché (voir `layersForViewTitle`). Le nœud reste — la
   * compilation du titre mesure sa boîte — mais il ne se peint ni ne reçoit le clic.
   */
  silentLayerIds?: ReadonlySet<string>
}

export function LayerRenderer({
  layer,
  registry,
  mode,
  inFlexFlow = false,
  selectedLayerId,
  compiledLayerIds,
  silentLayerIds,
}: LayerRendererProps) {
  if (!layer.visible) return null

  const isSelected = mode === 'edit' && selectedLayerId === layer.id
  const drawnByTitle = compiledLayerIds?.has(layer.id) ?? false
  const base: CSSProperties = inFlexFlow
    ? { position: 'relative', flexShrink: 0 }
    : { position: 'absolute', left: layer.x, top: layer.y }

  const common: CSSProperties = {
    ...base,
    width: layer.width,
    height: layer.height,
    // Pas d'`opacity` : le jeu ne l'applique pas (seul le titre compilé est dessiné), le canevas non plus.
    outline: isSelected ? '1px solid #4f8cff' : undefined,
    outlineOffset: 1,
    visibility: silentLayerIds?.has(layer.id) ? 'hidden' : undefined,
    // Les calques sont peints après les slots : sans cela, le calque d'un bouton en recouvre la case
    // et le clic ne l'atteint jamais. En jeu les calques n'existent pas, seul le slot répond. Le
    // viewport garde la molette : il défile en navigation. `auto` explicite, la propriété s'hérite
    // et un viewport imbriqué reprendrait le `none` de son conteneur.
    pointerEvents: mode !== 'nav' ? undefined : layer.type === 'viewport' ? 'auto' : 'none',
  }

  const dataProps = {
    'data-layer-id': layer.id,
    'data-layer-locked': layer.locked ? 'true' : undefined,
    'data-in-flex': inFlexFlow ? 'true' : undefined,
    // Un attribut plutôt qu'une classe : trois types de calque posent déjà la leur, et l'étalement
    // de `dataProps` l'écraserait. L'attribut éteint la peinture des enfants sans toucher au nœud,
    // qui garde sa taille, sa position et ses événements — la compilation le mesure toujours.
    'data-drawn-by-title': drawnByTitle ? 'true' : undefined,
    title: drawnByTitle ? `${layer.name} — ${ui('rendu par le titre', 'drawn by the title')}` : layer.name,
  }

  // Un glyphe se rend à la taille de son provider : `titleCompiler` prend `asset.width` et ignore
  // celle du calque. Offrir la poignée laissait croire à un redimensionnement qui n'arrive jamais
  // en jeu. Seul le `ninepatch` étire réellement une texture.
  const fixedByGlyph = layer.type === 'image' && knownAssetSize(imageAsset(layer, registry)) !== null

  // La grille d'un tilemap recalcule sa taille (colonnes × lignes × tuile) : la poignée n'y changerait rien.
  const resizeHandle = isSelected && !layer.locked && !inFlexFlow && !fixedByGlyph && layer.type !== 'tilemap' && (
    <div className="resize-handle" data-resize-handle={layer.id} />
  )

  switch (layer.type) {
    case 'image': {
      const src = layer.src ?? (layer.unicode ? registry.byUnicode.get(layer.unicode)?.id : undefined)
      return (
        <div style={common} {...dataProps}>
          {src ? (
            <AssetImage
              src={resolveLayerSrc(src, registry)}
              assetId={src}
              alt={layer.name}
              draggable={false}
              style={{ width: '100%', height: '100%', imageRendering: 'pixelated', display: 'block' }}
            />
          ) : (
            <div className="layer-missing-texture" />
          )}
          {resizeHandle}
        </div>
      )
    }

    case 'text': {
      const color = layer.color ?? defaultTextColor(registry)
      // The public profile draws the text letter by letter from the font sheets; the inherited one keeps the TTF.
      // Read once, not through a hook: this function is called directly by its tests, and the profile is fixed
      // by the first health call, long before any canvas exists.
      if (isPublicProfile()) {
        return (
          <div style={common} {...dataProps}>
            {/* The compiled title already shows this text: the canvas keeps the box, not the paint. */}
            {!drawnByTitle && (
              <BitmapText
                text={layer.text ?? ''}
                registry={registry}
                color={color}
                shadow={TEXT_SHADOW_COLOR}
                align={layer.alignment}
                boxWidth={layer.width}
              />
            )}
            {resizeHandle}
          </div>
        )
      }
      return (
        <div
          style={{
            ...common,
            fontFamily: MC_FONT_FAMILY,
            fontSize: 8,
            lineHeight: '8px',
            whiteSpace: 'pre',
            // Le style en ligne bat la feuille de style : sans ce cas, le texte d'un calque déjà
            // rendu par le titre restait peint et le doublon subsistait pour les seuls textes.
            color: drawnByTitle ? 'transparent' : color,
            textAlign: layer.alignment,
            textShadow: drawnByTitle ? 'none' : `1px 1px 0 ${TEXT_SHADOW_COLOR}`,
          }}
          {...dataProps}
        >
          {drawnByTitle ? layer.text ?? '' : miniMessageRuns(layer.text ?? '')}
          {resizeHandle}
        </div>
      )
    }

    case 'container':
      return (
        <div
          style={{ ...common, ...flexCss(layer.flexProps) }}
          className="layer-flex-container"
          {...dataProps}
        >
          {layer.children.map((child) => (
            <LayerRenderer
              key={child.id}
              layer={child}
              registry={registry}
              mode={mode}
              inFlexFlow
              selectedLayerId={selectedLayerId}
              compiledLayerIds={compiledLayerIds}
              silentLayerIds={silentLayerIds}
            />
          ))}
          {resizeHandle}
        </div>
      )

    case 'viewport':
      return (
        <ViewportLayer
          layer={layer}
          registry={registry}
          mode={mode}
          selectedLayerId={selectedLayerId}
          compiledLayerIds={compiledLayerIds}
          silentLayerIds={silentLayerIds}
          style={common}
          dataProps={dataProps}
          resizeHandle={resizeHandle}
        />
      )

    case 'tilemap':
      return (
        <TilemapLayer
          layer={layer}
          registry={registry}
          mode={mode}
          isSelected={isSelected}
          style={common}
          dataProps={dataProps}
          resizeHandle={resizeHandle}
        />
      )

    case 'ninepatch':
      return (
        <NinePatchLayer
          layer={layer}
          registry={registry}
          style={common}
          dataProps={dataProps}
          resizeHandle={resizeHandle}
        />
      )
  }
}

const TEXT_SHADOW_COLOR = 'rgba(0,0,0,0.55)'

/**
 * Un texte à balises part en `<gui_line>` et le serveur en résout le MiniMessage : « <gold>Dore »
 * se lit « Dore » en or. Le canevas rend les balises comme le titre (même analyseur) ; les placeholders
 * et balises inconnues restent littéraux. Sans couleur propre, une portée garde celle du calque.
 * Seuls couleur, gras et italique sont rendus : un dégradé ou un soulignement prend le style du calque.
 */
function miniMessageRuns(text: string): ReactNode {
  return parseMiniMessage(text).flatMap((token, index) =>
    token.kind === 'text'
      ? [
          <span
            key={index}
            style={{
              color: token.style.color,
              fontWeight: token.style.bold ? 700 : undefined,
              fontStyle: token.style.italic ? 'italic' : undefined,
            }}
          >
            {token.text}
          </span>,
        ]
      : [],
  )
}

interface NinePatchLayerProps {
  layer: GuiLayer
  registry: AssetRegistry
  style: CSSProperties
  dataProps: Record<string, unknown>
  resizeHandle: React.ReactNode
}

/** Browser preview of the same nine-patch geometry used by the pack generator. */
function NinePatchLayer({ layer, registry, style, dataProps, resizeHandle }: NinePatchLayerProps) {
  const sourceRef = layer.src ?? (layer.unicode ? registry.byUnicode.get(layer.unicode)?.id : undefined)
  const insets = layer.ninePatchInsets ?? { top: 4, right: 4, bottom: 4, left: 4 }
  const edgeMode = layer.ninePatchEdgeMode ?? 'stretch'
  const source = sourceRef ? resolveLayerSrc(sourceRef, registry) : null
  // `border-image` ne peint que les bords : son centre suit les bords, alors que le générateur lui
  // donne son propre mode (`ninePatchCenterMode`), tuilé depuis le coin haut gauche.
  const slice = `${insets.top} ${insets.right} ${insets.bottom} ${insets.left}`
  const natural = useNaturalSize(source)
  const centerTiles = natural
    ? ninePatchCenterTiles(
        layer.ninePatchCenterMode ?? 'stretch',
        layer.ninePatchFill !== false,
        natural,
        insets,
        layer,
      )
    : []
  const centerWidth = natural ? natural.width - insetOf(insets.left) - insetOf(insets.right) : 1
  const centerHeight = natural ? natural.height - insetOf(insets.top) - insetOf(insets.bottom) : 1

  return (
    <div
      className={`layer-ninepatch ${source ? '' : 'missing'}`}
      style={{
        ...style,
        boxSizing: 'border-box',
        borderStyle: 'solid',
        borderWidth: `${insets.top}px ${insets.right}px ${insets.bottom}px ${insets.left}px`,
        borderImageSource: source ? `url(${source})` : undefined,
        borderImageSlice: source ? slice : undefined,
        borderImageWidth: '1',
        borderImageRepeat: edgeMode,
        imageRendering: 'pixelated',
      }}
      {...dataProps}
    >
      {source && natural && centerTiles.length > 0 && (
        // Le contenu d'une boîte à bordure est son centre : la zone qui coupe les tuiles trop grandes.
        <div style={{ position: 'absolute', inset: 0, overflow: 'hidden' }}>
          {centerTiles.map((tile) => {
            const scaleX = tile.width / centerWidth
            const scaleY = tile.height / centerHeight
            return (
              <div
                key={`${tile.x}:${tile.y}`}
                style={{
                  position: 'absolute',
                  left: tile.x,
                  top: tile.y,
                  width: tile.width,
                  height: tile.height,
                  backgroundImage: `url(${source})`,
                  backgroundRepeat: 'no-repeat',
                  backgroundSize: `${natural.width * scaleX}px ${natural.height * scaleY}px`,
                  backgroundPosition: `${-insetOf(insets.left) * scaleX}px ${-insetOf(insets.top) * scaleY}px`,
                  imageRendering: 'pixelated',
                }}
              />
            )
          })}
        </div>
      )}
      {resizeHandle}
    </div>
  )
}

/** Dimensions du PNG de la source, une fois lues ; `null` d'ici là ou si l'image ne charge pas. */
function useNaturalSize(source: string | null): { width: number; height: number } | null {
  const [measured, setMeasured] = useState<{ source: string; width: number; height: number } | null>(null)

  useEffect(() => {
    if (!source) return
    let cancelled = false
    void loadNaturalSize(source).then((size) => {
      if (!cancelled && !size.failed) setMeasured({ source, width: size.width, height: size.height })
    })
    return () => {
      cancelled = true
    }
  }, [source])

  return measured?.source === source ? measured : null
}

// ─── Viewport (scrollable in navigation mode) ───────────────────────────────

interface ViewportLayerProps {
  layer: GuiLayer
  registry: AssetRegistry
  mode: EditorMode
  selectedLayerId?: string | null
  compiledLayerIds?: ReadonlySet<string>
  silentLayerIds?: ReadonlySet<string>
  style: CSSProperties
  dataProps: Record<string, unknown>
  resizeHandle: React.ReactNode
}

function ViewportLayer({
  layer,
  registry,
  mode,
  selectedLayerId,
  compiledLayerIds,
  silentLayerIds,
  style,
  dataProps,
  resizeHandle,
}: ViewportLayerProps) {
  // Position en pas, comme `gui:viewport` en jeu : colonne et ligne de la trame affichée.
  const [position, setPosition] = useState({ column: 0, row: 0 })

  // Le défilement n'existe qu'en navigation : revenu en édition, la vue repart de zéro (BD-02).
  // Le compilateur le retranche de toute façon (`data-scroll-*`), mais l'édition ne doit pas rester décalée.
  useEffect(() => {
    if (mode !== 'nav') setPosition((current) => (current.column === 0 && current.row === 0 ? current : { column: 0, row: 0 }))
  }, [mode])

  const { contentWidth, contentHeight, stepX, stepY, columns, rows } = viewportGeometry(layer)
  const column = Math.min(position.column, columns - 1)
  const row = Math.min(position.row, rows - 1)
  const scroll = {
    x: viewportOffset(column, stepX, contentWidth, layer.width),
    y: viewportOffset(row, stepY, contentHeight, layer.height),
  }
  const maxX = Math.max(0, contentWidth - layer.width)
  const maxY = Math.max(0, contentHeight - layer.height)

  const handleWheel = (event: WheelEvent) => {
    if (mode !== 'nav') return
    event.preventDefault()
    event.stopPropagation()
    // Un cran = un pas réglé du viewport ; la dernière position colle au bord du monde, comme en jeu.
    const delta = Math.sign(event.deltaY)
    if (event.shiftKey || maxY === 0) {
      setPosition({ column: Math.max(0, Math.min(columns - 1, column + delta)), row })
    } else {
      setPosition({ column, row: Math.max(0, Math.min(rows - 1, row + delta)) })
    }
  }

  return (
    <div
      style={{ ...style, overflow: 'hidden' }}
      className={`layer-viewport ${mode === 'nav' ? 'nav-scrollable' : ''}`}
      onWheel={handleWheel}
      {...dataProps}
    >
      <div
        data-scroll-x={scroll.x}
        data-scroll-y={scroll.y}
        style={{
          position: 'absolute',
          left: -scroll.x,
          top: -scroll.y,
          width: contentWidth,
          height: contentHeight,
          transition: mode === 'nav' ? 'left 80ms linear, top 80ms linear' : undefined,
        }}
      >
        {layer.children.map((child) => {
          const rendered = (
            <LayerRenderer
              key={child.id}
              layer={child}
              registry={registry}
              mode={mode}
              selectedLayerId={selectedLayerId}
              compiledLayerIds={compiledLayerIds}
              silentLayerIds={silentLayerIds}
            />
          )
          // En jeu, un texte dynamique est posé par le titre, qui ne découpe pas : il n'apparaît qu'entier
          // dans la fenêtre (`ViewportOverlay`). La navigation le montre pareil ; l'édition le garde visible.
          // shortcut: seuls les enfants directs sont testés, un texte dans un conteneur garde la découpe CSS.
          const hidden = mode === 'nav' && child.type === 'text' && isDynamicViewportText(child.text ?? '')
            && !overlayFits(child, scroll, { width: Math.round(layer.width), height: Math.round(layer.height) })
          return hidden ? <div key={child.id} style={{ visibility: 'hidden' }}>{rendered}</div> : rendered
        })}
      </div>
      {mode === 'nav' && (maxX > 0 || maxY > 0) && (
        <div className="viewport-scroll-hint">⇅</div>
      )}
      {resizeHandle}
    </div>
  )
}

// ─── Tilemap ────────────────────────────────────────────────────────────────

interface TilemapLayerProps {
  layer: GuiLayer
  registry: AssetRegistry
  mode: EditorMode
  isSelected: boolean
  style: CSSProperties
  dataProps: Record<string, unknown>
  resizeHandle: React.ReactNode
}

function TilemapLayer({ layer, registry, mode, isSelected, style, dataProps, resizeHandle }: TilemapLayerProps) {
  const cols = layer.tileCols ?? 1
  const rows = layer.tileRows ?? 1
  const size = layer.tileSize ?? 18
  const tiles = layer.tiles ?? []

  const cells = []
  for (let row = 0; row < rows; row++) {
    for (let col = 0; col < cols; col++) {
      const index = row * cols + col
      const assetId = tiles[index] ?? null
      const asset = assetId ? registry.byId.get(assetId) : null
      cells.push(
        <div
          key={index}
          className={`tile-cell ${mode === 'edit' && isSelected ? 'paintable' : ''}`}
          data-tile-index={index}
          style={{ position: 'absolute', left: col * size, top: row * size, width: size, height: size }}
        >
          {asset && (
            <AssetImage
              src={assetPreviewUrl(asset)}
              assetId={asset.id}
              alt={asset.name}
              draggable={false}
              style={{ width: '100%', height: '100%', imageRendering: 'pixelated', display: 'block' }}
            />
          )}
        </div>,
      )
    }
  }

  return (
    <div
      className={`layer-tilemap ${isSelected ? 'painting' : ''}`}
      style={{ ...style, width: cols * size, height: rows * size }}
      {...dataProps}
    >
      {cells}
      {resizeHandle}
    </div>
  )
}

// ─── Shared bits ────────────────────────────────────────────────────────────

/** Maps the stored flex props straight onto CSS — the browser does the math. */
function flexCss(flex: FlexProps = UNSET_FLEX): CSSProperties {
  const justifyMap: Record<FlexProps['justify'], CSSProperties['justifyContent']> = {
    start: 'flex-start',
    center: 'center',
    end: 'flex-end',
    'space-between': 'space-between',
    'space-evenly': 'space-evenly',
  }
  const alignMap: Record<FlexProps['align'], CSSProperties['alignItems']> = {
    start: 'flex-start',
    center: 'center',
    end: 'flex-end',
    stretch: 'stretch',
  }
  return {
    display: 'flex',
    flexDirection: flex.direction,
    justifyContent: justifyMap[flex.justify],
    alignItems: alignMap[flex.align],
    flexWrap: flex.wrap,
    rowGap: flex.rowGap,
    columnGap: flex.columnGap,
  }
}
