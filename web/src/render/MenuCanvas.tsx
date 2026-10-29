import { Fragment, useMemo, useRef } from 'react'
import type { DragEvent, PointerEvent as ReactPointerEvent } from 'react'
import { isBookMenu, readBookPages, type BookPage } from '../model/book'
import { addressableSlots, containerMeta, slotCellPosition } from '../model/container'
import { vanillaTextureUrl } from '../assets/vanillaTextures'
import { useClientJar } from '../clientjar/clientAssets'
import { BookRenderer } from './BookRenderer'

/**
 * Clé de la page courante d'un livre dans `poolPagePreview`.
 *
 * Un livre n'a pas de layout paginé : le `@` la met hors de portée d'un id de layout, qui ne peut
 * pas en contenir.
 */
const BOOK_PREVIEW_KEY = '@book'

const EMPTY_BOOK_PAGES: BookPage[] = []

const EMPTY_LAYERS: GuiLayer[] = []
import { isExtendedMenu, resolveRootLayoutId } from '../model/extendedInventory'
import { withAscentOrigins, type AssetRegistry } from '../assets/assetRegistry'
import { measureAsset } from '../assets/assetSize'
import { ninePatchMinimumSize, type GuiLayer } from '../model/layers'
import { ninePatchAdvances, NO_LAYER_IDS, titleBandsAfterLayers } from '../model/ninePatch'
import type { PoolElement, PoolItem } from '../model/pool'
import { findLayer, flattenLayers, updateLayer } from '../model/layerOps'
import { effectiveTitle, storedAscentProviders } from '../model/menuTitle'
import { readBreadcrumbSeparator, viewOwnsTitle, viewTitle } from '../model/breadcrumb'
import {
  attachToView,
  attachedViewIds,
  displayedViewScope,
  layersForAttachedView,
  layersForViewTitle,
} from '../model/viewLayers'
import { ui } from '../net/text'
import type { GuiMenuInfo } from '../protocol/messages'
import { useActiveDoc, useEditorStore } from '../state/editorStore'
import { LayerRenderer } from './LayerRenderer'
import { PoolRenderer } from './PoolRenderer'
import { TitleRenderer } from './TitleRenderer'
import { useActiveView } from './useActiveView'
import { titleDrawnAssetIds } from './minimessage'

/**
 * WYSIWYG canvas with direct-manipulation editing.
 *
 * Rendering: vanilla container texture (client-accurate blits) + compiled
 * title + layer tree + optional slot grid, at native GUI resolution scaled
 * by an integer zoom.
 *
 * Edit-mode gestures (pointer events, delegated via data attributes):
 * - click            → select layer
 * - drag layer       → move (1px precision, Shift = snap to 18px grid)
 * - drag SE handle   → resize
 * - drag on tilemap  → paint brush asset (Alt/right-button = erase)
 * - drop asset       → create an image layer at the drop point
 */

interface MenuCanvasProps {
  menu: GuiMenuInfo
}

/** Texture que dessine un calque image, qu'il la désigne par id ou par caractère. */
function layerAssetId(layer: GuiLayer, registry: AssetRegistry): string | undefined {
  return layer.src ?? (layer.unicode ? registry.byUnicode.get(layer.unicode)?.id : undefined)
}

/** Finds a pool item by editorId across every child collection of every layout. */
function findPoolItem(pool: PoolElement[], itemEditorId: string): PoolItem | null {
  for (const element of pool) {
    for (const field of ['items', 'frames', 'slots', 'trades', 'buttons'] as const) {
      const children = element.value[field]
      if (!Array.isArray(children)) continue
      for (const child of children) {
        if (typeof child === 'object' && child !== null && (child as PoolItem).editorId === itemEditorId) {
          return child as PoolItem
        }
      }
    }
  }
  return null
}

type Gesture =
  | { kind: 'move'; layerId: string; startX: number; startY: number; layerX: number; layerY: number; snapshot: GuiLayer[]; moved: boolean }
  | { kind: 'resize'; layerId: string; startX: number; startY: number; layerW: number; layerH: number; snapshot: GuiLayer[]; moved: boolean }
  | { kind: 'paint'; layerId: string; erase: boolean; snapshot: GuiLayer[]; moved: boolean }
  | { kind: 'movePool'; itemEditorId: string; startX: number; startY: number; itemX: number; itemY: number; snapshot: PoolElement[]; moved: boolean }

export function MenuCanvas({ menu }: MenuCanvasProps) {
  const registry = useEditorStore((s) => s.assets)
  const vanillaOverrides = useEditorStore((s) => s.vanillaOverrides)
  const clientJar = useClientJar()
  const zoom = useEditorStore((s) => s.zoom)
  const showGrid = useEditorStore((s) => s.showGrid)
  const mode = useEditorStore((s) => s.mode)
  const brushAssetId = useEditorStore((s) => s.brushAssetId)
  const selectedLayerId = useEditorStore((s) => s.selectedLayerId)
  const selectLayer = useEditorStore((s) => s.selectLayer)
  const selectPoolItem = useEditorStore((s) => s.selectPoolItem)
  const patchPoolItem = useEditorStore((s) => s.patchPoolItem)
  const patchLayer = useEditorStore((s) => s.patchLayer)
  const mutateLayers = useEditorStore((s) => s.mutateLayers)
  const commitHistory = useEditorStore((s) => s.commitHistory)
  const addLayer = useEditorStore((s) => s.addLayer)
  const doc = useActiveDoc()

  const meta = containerMeta(menu.containerType)
  const book = isBookMenu(meta.serverKey)
  const bookPages = useMemo(() => (book && doc ? readBookPages(doc.pool) : EMPTY_BOOK_PAGES), [book, doc])
  const bookPageIndex = useEditorStore((s) => s.poolPagePreview[BOOK_PREVIEW_KEY] ?? 0)
  const setPoolPagePreview = useEditorStore((s) => s.setPoolPagePreview)
  // Sans identité stable, la liste vide de repli faisait recalculer les calques rendus à chaque
  // rendu du canevas.
  const layers = doc?.layers ?? EMPTY_LAYERS
  const liveCompile = useEditorStore((s) => s.liveCompile)
  const compiled = effectiveTitle(doc?.rawEntry ?? menu.rawEntry, liveCompile)
  const { views: declaredViews, viewId: titleViewId, defaultViewId, attachableIds } = useActiveView(doc)
  const liveViewCompiles = useEditorStore((s) => s.liveViewCompiles)
  // Le titre d'une vue qui a ses calques est celui que l'édition vient de compiler, pas celui que le
  // serveur détient : sans cela, la vue active montrerait son titre d'avant la dernière retouche.
  const titleViews = useMemo(
    () =>
      declaredViews.map((view) => {
        const compile = liveViewCompiles[view.id]
        return compile ? { ...view, title: compile.elementCount > 0 ? compile.title : null } : view
      }),
    [declaredViews, liveViewCompiles],
  )
  // `{breadcrumb}`, `{view}` et `{root}` sont résolus par le moteur à l'ouverture : les mettre en
  // page tels quels centrait le titre sur la largeur du littéral, pas sur celle du fil d'Ariane.
  const title = useMemo(() => {
    const separator = readBreadcrumbSeparator(doc?.rawEntry ?? menu.rawEntry)
    const context = { activeViewId: titleViewId, views: titleViews, separator }
    return {
      ...compiled,
      raw: viewTitle(compiled.raw, context),
      display: viewTitle(compiled.display, context),
    }
  }, [compiled, titleViewId, titleViews, doc?.rawEntry, menu.rawEntry])
  // La racine rendue est celle que le runtime promeut, pas celle qu'écrit l'entrée : le pool
  // résolu décide, héritage compris (`MenuViewSupport.extendedRootLayoutId`).
  const resolvedPoolIds = useMemo(
    () => new Set([...(doc?.inheritedPool ?? []), ...(doc?.pool ?? [])]
      .map((element) => element.value.id)
      .filter((id): id is string => typeof id === 'string' && id !== '')),
    [doc?.inheritedPool, doc?.pool],
  )
  const rootLayoutId = resolveRootLayoutId(doc?.mainLayoutId, resolvedPoolIds)
  const extended = isExtendedMenu(doc?.rawEntry ?? menu.rawEntry, resolvedPoolIds)
  // Le titre dessine déjà ces calques : les peindre en plus montrait chaque texture et chaque
  // texte deux fois, alors qu'en jeu seul le titre existe. Deux chemins mènent là — le titre
  // compilé depuis les calques, et un titre stocké qui porte déjà la texture en `<image:>` ou
  // en glyphe. Les deux doivent éteindre le calque.
  const compiledLayerIds = useMemo(() => {
    const ids = new Set(title.fromLayers ? liveCompile?.compiledLayerIds ?? [] : [])
    const drawn = titleDrawnAssetIds(title.raw, registry.byUnicode)
    if (drawn.size > 0) {
      for (const layer of flattenLayers(layers)) {
        // Un ninepatch est rendu par son bitmap généré, jamais par le glyphe de sa source : une image
        // qui partage cette source ne doit pas l'éteindre (T8).
        if (layer.type === 'ninepatch') continue
        const assetId = layerAssetId(layer, registry)
        if (assetId && drawn.has(assetId)) ids.add(layer.id)
      }
    }
    return ids
  }, [title.fromLayers, title.raw, liveCompile, layers, registry])
  // Quand la vue affichée a son propre titre, lui seul est dessiné en jeu : les calques des autres
  // vues restent dans le DOM (la compilation les mesure) mais ne se peignent pas, et le panneau de
  // la vue affichée se peint même si son indicateur est masqué.
  const ownsViewTitle = useMemo(
    () => viewOwnsTitle({ activeViewId: titleViewId, views: titleViews }),
    [titleViewId, titleViews],
  )
  // Dès qu'un calque est rattaché à une vue, le rattachement décide ; sinon (pages d'avant), c'est
  // le titre de la vue qui dit à quelle vue appartient chaque calque.
  const ownerViewIds = useMemo(() => attachedViewIds(layers, attachableIds), [layers, attachableIds])
  const viewLayers = useMemo(() => {
    if (ownerViewIds.size > 0) {
      const scopeViewId = displayedViewScope({
        activeViewId: titleViewId,
        defaultViewId,
        ownerIds: ownerViewIds,
        activeOwnsStoredTitle: ownsViewTitle,
      })
      return layersForAttachedView(layers, attachableIds, scopeViewId)
    }
    if (!ownsViewTitle) return { layers, silentIds: NO_LAYER_IDS }
    const drawn = titleDrawnAssetIds(title.raw, registry.byUnicode)
    return layersForViewTitle(layers, title.raw, (layer) => {
      const assetId = layerAssetId(layer, registry)
      return assetId !== undefined && drawn.has(assetId)
    })
  }, [ownerViewIds, titleViewId, defaultViewId, attachableIds, ownsViewTitle, layers, title.raw, registry])
  const titleNinePatches = useMemo(
    () => ninePatchAdvances(viewLayers.layers, viewLayers.silentIds),
    [viewLayers],
  )
  const titleBands = useMemo(
    () => titleBandsAfterLayers(viewLayers.layers, viewLayers.silentIds),
    [viewLayers],
  )
  const titleBandCount = titleBands.reduce((sum, bands) => sum + bands.length, 0)
  // Un glyphe rangé dans `gui:ascent_<n>` ne dit plus de quelle police CraftEngine il vient : le reçu
  // de la compilation (en cours, sinon enregistré) départage les assets qui partagent un codepoint.
  const rawEntry = doc?.rawEntry ?? menu.rawEntry
  const titleRegistry = useMemo(
    () => withAscentOrigins(registry, [...storedAscentProviders(rawEntry), ...(liveCompile?.fontProviders ?? [])]),
    [registry, rawEntry, liveCompile],
  )

  // L'aperçu d'un état ne touche pas aux calques décoratifs : le moteur compile le titre une fois et
  // ne recompose rien par état (S-11), un override par id de calque n'a aucun effet en jeu.
  const renderedLayers = viewLayers.layers

  const canvasRef = useRef<HTMLDivElement>(null)
  const gestureRef = useRef<Gesture | null>(null)

  const slotCells = useMemo(() => {
    if (!showGrid || mode !== 'edit') return []
    return Array.from({ length: addressableSlots(meta, extended) }, (_, index) => ({
      index,
      ...slotCellPosition(meta, index),
      player: index >= meta.totalSlots,
    }))
  }, [meta, extended, showGrid, mode])

  /** Converts a mouse position to native GUI pixels. */
  const toNative = (clientX: number, clientY: number) => {
    const rect = canvasRef.current?.getBoundingClientRect()
    if (!rect) return { x: 0, y: 0 }
    return { x: (clientX - rect.left) / zoom, y: (clientY - rect.top) / zoom }
  }

  // ─── Pointer gestures ──────────────────────────────────────────────────

  const paintTile = (tileIndex: number, erase: boolean, layerId: string) => {
    mutateLayers(
      (current) =>
        updateLayer(current, layerId, (layer) => {
          const tiles = [...(layer.tiles ?? [])]
          const value = erase ? null : brushAssetId
          if (tiles[tileIndex] === value) return layer
          tiles[tileIndex] = value
          return { ...layer, tiles }
        }),
      { history: false },
    )
  }

  const handlePointerDown = (event: ReactPointerEvent) => {
    if (mode !== 'edit' || !doc) return
    const target = event.target as HTMLElement

    // 0. Real pool slot (unified model) → select + grid-snapped move
    const poolEl = target.closest<HTMLElement>('[data-pool-item-id]')
    if (poolEl) {
      const itemEditorId = poolEl.dataset.poolItemId!
      selectPoolItem(itemEditorId)
      // Une position répétée sélectionne son item mais ne se déplace pas : `count`/`repeatY`
      // dérivent toutes les copies de la position de base, il n'y a rien à y bouger séparément.
      const item = poolEl.dataset.poolRepeated === 'true' ? null : findPoolItem(doc.pool, itemEditorId)
      if (item) {
        gestureRef.current = {
          kind: 'movePool',
          itemEditorId,
          startX: event.clientX,
          startY: event.clientY,
          itemX: item.x ?? 0,
          itemY: item.y ?? 0,
          snapshot: doc.pool,
          moved: false,
        }
        canvasRef.current?.setPointerCapture(event.pointerId)
      }
      event.stopPropagation()
      return
    }

    // 1. Resize handle
    const resizeEl = target.closest<HTMLElement>('[data-resize-handle]')
    if (resizeEl) {
      const layerId = resizeEl.dataset.resizeHandle!
      const layer = findLayer(layers, layerId)
      if (layer) {
        gestureRef.current = {
          kind: 'resize',
          layerId,
          startX: event.clientX,
          startY: event.clientY,
          layerW: layer.width,
          layerH: layer.height,
          snapshot: layers,
          moved: false,
        }
        canvasRef.current?.setPointerCapture(event.pointerId)
      }
      event.stopPropagation()
      return
    }

    // 2. Tilemap painting (selected tilemap layer + a brush or erase intent)
    const tileEl = target.closest<HTMLElement>('[data-tile-index]')
    const ownerLayerEl = target.closest<HTMLElement>('[data-layer-id]')
    if (tileEl && ownerLayerEl && ownerLayerEl.dataset.layerId === selectedLayerId) {
      const layer = findLayer(layers, selectedLayerId!)
      if (layer?.type === 'tilemap' && !layer.locked) {
        const erase = event.button === 2 || event.altKey
        if (erase || brushAssetId) {
          gestureRef.current = {
            kind: 'paint',
            layerId: layer.id,
            erase,
            snapshot: layers,
            moved: true,
          }
          paintTile(Number(tileEl.dataset.tileIndex), erase, layer.id)
          canvasRef.current?.setPointerCapture(event.pointerId)
          event.preventDefault()
          return
        }
      }
    }

    // 3. Layer selection + move
    if (ownerLayerEl) {
      const layerId = ownerLayerEl.dataset.layerId!
      selectLayer(layerId)
      const locked = ownerLayerEl.dataset.layerLocked === 'true'
      const inFlex = ownerLayerEl.dataset.inFlex === 'true'
      const layer = findLayer(layers, layerId)
      if (layer && !locked && !inFlex) {
        gestureRef.current = {
          kind: 'move',
          layerId,
          startX: event.clientX,
          startY: event.clientY,
          layerX: layer.x,
          layerY: layer.y,
          snapshot: layers,
          moved: false,
        }
        canvasRef.current?.setPointerCapture(event.pointerId)
      }
      event.stopPropagation()
      return
    }

    // 4. Empty area → clear selection
    selectLayer(null)
  }

  const handlePointerMove = (event: ReactPointerEvent) => {
    const gesture = gestureRef.current
    if (!gesture) return

    if (gesture.kind === 'paint') {
      const target = document.elementFromPoint(event.clientX, event.clientY) as HTMLElement | null
      const tileEl = target?.closest<HTMLElement>('[data-tile-index]')
      const ownerEl = target?.closest<HTMLElement>('[data-layer-id]')
      if (tileEl && ownerEl?.dataset.layerId === gesture.layerId) {
        paintTile(Number(tileEl.dataset.tileIndex), gesture.erase, gesture.layerId)
      }
      return
    }

    if (gesture.kind === 'movePool') {
      // Grid-snapped: one cell per 18 native px.
      const gridDx = Math.round((event.clientX - gesture.startX) / zoom / 18)
      const gridDy = Math.round((event.clientY - gesture.startY) / zoom / 18)
      // Un simple clic produit un déplacement nul. Écrire quand même marquait le document modifié
      // et, pour un item d'un layout à largeur virtuelle, le bornage ci-dessous ramenait sa colonne
      // dans 0..8 — le clic déplaçait donc les slots qu'il était censé seulement sélectionner.
      if (gridDx === 0 && gridDy === 0) return
      gesture.moved = true
      patchPoolItem(
        gesture.itemEditorId,
        {
          x: Math.max(0, gesture.itemX + gridDx),
          y: Math.max(0, gesture.itemY + gridDy),
        },
        { history: false },
      )
      return
    }

    const dx = (event.clientX - gesture.startX) / zoom
    const dy = (event.clientY - gesture.startY) / zoom
    const snap = event.shiftKey ? 18 : 1
    const round = (value: number) => Math.round(value / snap) * snap

    if (gesture.kind === 'move') {
      gesture.moved = true
      patchLayer(
        gesture.layerId,
        { x: round(gesture.layerX + dx), y: round(gesture.layerY + dy) },
        { history: false },
      )
    } else {
      gesture.moved = true
      const resizingLayer = findLayer(layers, gesture.layerId)
      const minimum = resizingLayer?.type === 'ninepatch' ? ninePatchMinimumSize(resizingLayer) : { width: 1, height: 1 }
      patchLayer(
        gesture.layerId,
        {
          width: Math.max(minimum.width, round(gesture.layerW + dx)),
          height: Math.max(minimum.height, round(gesture.layerH + dy)),
        },
        { history: false },
      )
    }
  }

  const handlePointerUp = (event: ReactPointerEvent) => {
    const gesture = gestureRef.current
    gestureRef.current = null
    if (canvasRef.current?.hasPointerCapture(event.pointerId)) {
      canvasRef.current.releasePointerCapture(event.pointerId)
    }
    if (gesture?.moved) {
      if (gesture.kind === 'movePool') commitHistory({ pool: gesture.snapshot })
      else commitHistory({ layers: gesture.snapshot })
    }
  }

  // ─── Asset drop → new image layer ──────────────────────────────────────

  const handleDragOver = (event: DragEvent) => {
    if (mode !== 'edit') return
    if (event.dataTransfer.types.includes('application/x-gui-asset')) {
      event.preventDefault()
      event.dataTransfer.dropEffect = 'copy'
    }
  }

  const handleDrop = async (event: DragEvent) => {
    if (mode !== 'edit') return
    const assetId = event.dataTransfer.getData('application/x-gui-asset')
    if (!assetId) return
    event.preventDefault()

    const asset = registry.byId.get(assetId)
    // La position du curseur doit être lue avant l'await : l'événement est recyclé après.
    const { x, y } = toNative(event.clientX, event.clientY)
    // Une texture arrive à sa taille réelle. Le serveur ne renvoie de métriques que pour les
    // glyphes ; sans mesure du PNG, toute autre texture atterrissait en 16×16.
    const { width, height } = await measureAsset(assetId, registry)

    const layer: GuiLayer = {
      id: crypto.randomUUID(),
      type: 'image',
      name: asset?.name ?? assetId,
      visible: true,
      locked: false,
      x: Math.round(x - width / 2),
      y: Math.round(y - height / 2),
      width,
      height,
      src: assetId,
      alignment: 'left',
      children: [],
      lockToViewport: false,
      opacity: 1,
    }
    addLayer(attachToView(layer, titleViewId, attachableIds))
  }

  return (
    <div
      className="menu-canvas-wrapper"
      style={{
        width: meta.widthPx * zoom,
        height: meta.heightPx * zoom,
      }}
    >
      <div
        ref={canvasRef}
        id="menu-canvas-root"
        className={`menu-canvas mode-${mode}`}
        style={{
          width: meta.widthPx,
          height: meta.heightPx,
          transform: `scale(${zoom})`,
          transformOrigin: 'top left',
        }}
        onPointerDown={handlePointerDown}
        onPointerMove={handlePointerMove}
        onPointerUp={handlePointerUp}
        onContextMenu={(e) => mode === 'edit' && e.preventDefault()}
        onDragOver={handleDragOver}
        onDrop={(e) => void handleDrop(e)}
      >
        {/* 1. Container texture — composited exactly like the client's renderBg blits */}
        {meta.regions.map((region, index) => (
          <div
            key={index}
            className="container-texture"
            style={{
              position: 'absolute',
              left: region.destX,
              top: region.destY,
              width: region.width,
              height: region.height,
              backgroundImage: `url(${vanillaTextureUrl(meta.texture, vanillaOverrides, clientJar)})`,
              backgroundPosition: `${-region.srcX}px ${-region.srcY}px`,
              backgroundSize: `${meta.textureSize.w}px ${meta.textureSize.h}px`,
              backgroundRepeat: 'no-repeat',
              imageRendering: 'pixelated',
            }}
          />
        ))}

        {/* 2. Title — live-compiled from the current layers when available,
               otherwise the stored entry title (`title` or `inventoryTitle`). */}
        {title.raw && (
          <TitleRenderer
            title={title.raw}
            registry={titleRegistry}
            meta={meta}
            drawnByCanvas={titleNinePatches}
            bandCount={titleBandCount}
          />
        )}

        {/* 3. Real layoutPool slots (unified model — read-only projection for now) */}
        {doc && !book && (
          <PoolRenderer pool={doc.pool} meta={meta} mainLayoutId={rootLayoutId} extended={extended} />
        )}

        {/* 3 bis. Un livre n'a pas de case : sa page remplace la projection du pool. */}
        {doc && book && (
          <BookRenderer
            pages={bookPages}
            pageIndex={bookPageIndex}
            onPageChange={(index) => setPoolPagePreview(BOOK_PREVIEW_KEY, index)}
          />
        )}

        {/* 4. Visual layers (with active state overrides applied) */}
        {renderedLayers.map((layer, index) => (
          <Fragment key={layer.id}>
            <LayerRenderer
              layer={layer}
              registry={registry}
              mode={mode}
              selectedLayerId={selectedLayerId}
              compiledLayerIds={compiledLayerIds}
              silentLayerIds={viewLayers.silentIds}
            />
            {/* Le titre passe sous les calques ; ce qui suit un ninepatch dans l'arbre le recouvre (T8). */}
            {title.raw &&
              titleBands[index].map((band) => (
                <TitleRenderer
                  key={band}
                  title={title.raw}
                  registry={titleRegistry}
                  meta={meta}
                  drawnByCanvas={titleNinePatches}
                  band={band}
                  bandCount={titleBandCount}
                />
              ))}
          </Fragment>
        ))}

        {/* 5. Slot grid overlay (edit mode only) */}
        {slotCells.map((cell) => (
          <div
            key={cell.index}
            className={cell.player ? 'slot-grid-cell player' : 'slot-grid-cell'}
            style={{ left: cell.x, top: cell.y }}
            title={cell.player ? ui(`Slot ${cell.index} — inventaire du joueur`, `Slot ${cell.index} — player inventory`) : `Slot ${cell.index}`}
          />
        ))}
      </div>
    </div>
  )
}
