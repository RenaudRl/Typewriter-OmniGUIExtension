import type { ReactNode } from 'react'
import type { FlexProps, GuiLayer, NinePatchRepeat } from '../model/layers'
import { ninePatchMinimumSize, UNSET_FLEX } from '../model/layers'
import { findLayer, findParentId, updateLayer } from '../model/layerOps'
import { defaultTextColor } from '../model/textColor'
import { ownerViewId, withLayerView } from '../model/viewLayers'
import { VIEWPORT_LIMITS, viewportGeometry, viewportName } from '../model/viewport'
import { useActiveView } from '../render/useActiveView'
import { inertHints, NO_EFFECT_IN_GAME, VIEWPORT_WHEEL_EDITOR_ONLY, type InertHint } from '../model/inertProperties'
import { useActiveDoc, useEditorStore } from '../state/editorStore'

/**
 * Context-sensitive property inspector for the selected layer.
 * Every change goes through patchLayer → undo/redo aware.
 */

export function PropertiesPanel() {
  const doc = useActiveDoc()
  const selectedLayerId = useEditorStore((s) => s.selectedLayerId)
  const patchLayer = useEditorStore((s) => s.patchLayer)
  const mutateLayers = useEditorStore((s) => s.mutateLayers)
  const { attachable, attachableIds } = useActiveView(doc)
  const assets = useEditorStore((s) => s.assets)
  const guiLineLayerIds = useEditorStore((s) => s.liveCompile?.guiLineLayerIds ?? null)

  const layer = doc && selectedLayerId ? findLayer(doc.layers, selectedLayerId) : null

  if (!layer) {
    return (
      <div className="properties-panel">
        <div className="panel-header">
          <h2>Propriétés</h2>
        </div>
        <p className="panel-info">Sélectionnez un layer sur le canvas ou dans l’arbre.</p>
      </div>
    )
  }

  const parentId = doc ? findParentId(doc.layers, layer.id) : null
  const parent = parentId && doc ? findLayer(doc.layers, parentId) : null
  const inert = inertHints(layer, assets, guiLineLayerIds, parent)
  const patch = (partial: Partial<GuiLayer>) => patchLayer(layer.id, partial)
  // Sans réglage enregistré, le canevas (donc le jeu) applique `UNSET_FLEX` : l'inspecteur affiche la même chose.
  const flex = layer.flexProps ?? UNSET_FLEX
  const patchFlex = (partial: Partial<FlexProps>) => patch({ flexProps: { ...flex, ...partial } })

  return (
    <div className="properties-panel">
      <div className="panel-header">
        <h2>Propriétés — {layer.type}</h2>
      </div>

      <Field label="Nom" inert={inert.name}>
        <input value={layer.name} onChange={(e) => patch({ name: e.target.value })} />
      </Field>

      {/* Seule une racine se rattache : un calque imbriqué suit la vue de sa racine. */}
      {attachable.length > 0 && doc?.layers.some((root) => root.id === layer.id) && (
        <Field label="Vue">
          <select
            value={ownerViewId(layer, attachableIds) ?? ''}
            onChange={(e) =>
              mutateLayers((layers) => updateLayer(layers, layer.id, (current) => withLayerView(current, e.target.value || null)))
            }
          >
            <option value="">Décor commun (toutes les vues)</option>
            {attachable.map((view) => (
              <option key={view.id} value={view.id}>
                {view.name}
              </option>
            ))}
          </select>
        </Field>
      )}

      <div className="field-row">
        <Field label="X" inert={inert.x}>
          <NumberInput value={layer.x} disabled={inert.x?.disabled} onChange={(x) => patch({ x })} />
        </Field>
        <Field label="Y" inert={inert.y}>
          <NumberInput value={layer.y} disabled={inert.y?.disabled} onChange={(y) => patch({ y })} />
        </Field>
      </div>
      {/* La grille d'un tilemap recalcule sa taille : colonnes × lignes × tuile. */}
      {layer.type !== 'tilemap' && (
        <div className="field-row">
          <Field label="Largeur" inert={inert.width}>
            <NumberInput
              value={layer.width}
              min={layer.type === 'ninepatch' ? ninePatchMinimumSize(layer).width : 1}
              disabled={inert.width?.disabled}
              onChange={(width) => patch({ width })}
            />
          </Field>
          <Field label="Hauteur" inert={inert.height}>
            <NumberInput
              value={layer.height}
              min={layer.type === 'ninepatch' ? ninePatchMinimumSize(layer).height : 1}
              disabled={inert.height?.disabled}
              onChange={(height) => patch({ height })}
            />
          </Field>
        </div>
      )}

      <Field label={`Opacité — ${Math.round(layer.opacity * 100)}%`} inert={inert.opacity}>
        <input
          type="range"
          min={0}
          max={1}
          step={0.05}
          value={layer.opacity}
          disabled={inert.opacity?.disabled}
          onChange={(e) => patch({ opacity: Number(e.target.value) })}
        />
      </Field>

      {layer.type === 'image' && (
        <Field label="Asset (texture)">
          <select value={layer.src ?? ''} onChange={(e) => patch({ src: e.target.value || undefined })}>
            <option value="">— aucun —</option>
            {assets.assets.map((asset) => (
              <option key={asset.id} value={asset.id}>
                {asset.name} ({asset.id})
              </option>
            ))}
          </select>
        </Field>
      )}

      {layer.type === 'text' && (
        <>
          <Field label="Texte">
            <textarea
              rows={2}
              value={layer.text ?? ''}
              onChange={(e) => patch({ text: e.target.value })}
            />
          </Field>
          <div className="field-row">
            <Field label="Couleur">
              <input
                type="color"
                value={(layer.color ?? defaultTextColor(assets)).toLowerCase()}
                onChange={(e) => patch({ color: e.target.value })}
              />
            </Field>
            <Field label="Alignement" inert={inert.alignment}>
              <select
                value={layer.alignment}
                onChange={(e) => patch({ alignment: e.target.value as GuiLayer['alignment'] })}
              >
                <option value="left">Gauche</option>
                <option value="center">Centre</option>
                <option value="right">Droite</option>
              </select>
            </Field>
          </div>
          {/* Alphabets du pack : placent le texte à sa hauteur en jeu, placeholders compris (`<gui_line>`). */}
          <Field label="Police">
            <select
              value={layer.textFont ?? ''}
              onChange={(e) => patch({ textFont: e.target.value || undefined })}
            >
              <option value="">
                {assets.textAlphabets?.length ? `Par défaut (${assets.textAlphabets[0]})` : 'Aucun alphabet dans le pack'}
              </option>
              {(assets.textAlphabets ?? []).map((key) => (
                <option key={key} value={key}>{key}</option>
              ))}
            </select>
          </Field>
        </>
      )}

      {layer.type === 'container' && (
        <>
          <div className="section-title">Flexbox</div>
          <div className="field-row">
            <Field label="Direction">
              <select
                value={flex.direction}
                onChange={(e) => patchFlex({ direction: e.target.value as FlexProps['direction'] })}
              >
                <option value="row">Ligne</option>
                <option value="column">Colonne</option>
              </select>
            </Field>
            <Field label="Wrap">
              <select
                value={flex.wrap}
                onChange={(e) => patchFlex({ wrap: e.target.value as FlexProps['wrap'] })}
              >
                <option value="nowrap">Non</option>
                <option value="wrap">Oui</option>
              </select>
            </Field>
          </div>
          <div className="field-row">
            <Field label="Justify">
              <select
                value={flex.justify}
                onChange={(e) => patchFlex({ justify: e.target.value as FlexProps['justify'] })}
              >
                <option value="start">Start</option>
                <option value="center">Center</option>
                <option value="end">End</option>
                <option value="space-between">Space between</option>
                <option value="space-evenly">Space evenly</option>
              </select>
            </Field>
            <Field label="Align">
              <select
                value={flex.align}
                onChange={(e) => patchFlex({ align: e.target.value as FlexProps['align'] })}
              >
                <option value="start">Start</option>
                <option value="center">Center</option>
                <option value="end">End</option>
                {/* Les enfants ont une taille explicite : rien à étirer, ni dans le canevas ni en jeu. */}
                <option value="stretch" disabled>Stretch ({NO_EFFECT_IN_GAME})</option>
              </select>
            </Field>
          </div>
          <div className="field-row">
            <Field label="Gap colonne">
              <NumberInput
                value={flex.columnGap}
                min={0}
                onChange={(columnGap) => patchFlex({ columnGap })}
              />
            </Field>
            <Field label="Gap ligne">
              <NumberInput
                value={flex.rowGap}
                min={0}
                onChange={(rowGap) => patchFlex({ rowGap })}
              />
            </Field>
          </div>
        </>
      )}

      {layer.type === 'tilemap' && (
        <>
          <div className="section-title">Tilemap</div>
          <div className="field-row">
            <Field label="Colonnes">
              <NumberInput
                value={layer.tileCols ?? 1}
                min={1}
                max={64}
                onChange={(tileCols) => patch(resizeTilemap(layer, tileCols, layer.tileRows ?? 1))}
              />
            </Field>
            <Field label="Lignes">
              <NumberInput
                value={layer.tileRows ?? 1}
                min={1}
                max={64}
                onChange={(tileRows) => patch(resizeTilemap(layer, layer.tileCols ?? 1, tileRows))}
              />
            </Field>
          </div>
          <Field label="Taille de tuile (px)">
            <NumberInput
              value={layer.tileSize ?? 18}
              min={2}
              max={64}
              onChange={(tileSize) =>
                patch({
                  tileSize,
                  width: (layer.tileCols ?? 1) * tileSize,
                  height: (layer.tileRows ?? 1) * tileSize,
                })
              }
            />
          </Field>
          <p className="panel-info">
            Sélectionnez un asset (pinceau) dans le panneau du bas puis peignez les cellules.
            Alt/clic droit = gomme.
          </p>
        </>
      )}

      {layer.type === 'ninepatch' && (
        <NinePatchProperties layer={layer} patch={patch} assets={assets.assets} />
      )}

      {layer.type === 'viewport' && <ViewportProperties layer={layer} patch={patch} />}
    </div>
  )
}

/** Réglages du défilement en jeu : nom ciblé par les boutons, pas par axe, taille du monde. */
function ViewportProperties({ layer, patch }: { layer: GuiLayer; patch: (partial: Partial<GuiLayer>) => void }) {
  const geometry = viewportGeometry(layer)
  const name = viewportName(layer)
  const optional = (value: number) => (value > 0 ? value : undefined)
  return (
    <>
      <div className="section-title">Viewport</div>
      <Field label="Nom (actions gui:viewport)">
        <input
          value={layer.scrollId ?? ''}
          placeholder={layer.id}
          onChange={(e) => patch({ scrollId: e.target.value.trim() || undefined })}
        />
      </Field>
      <div className="field-row">
        <Field label="Pas horizontal (px)">
          <NumberInput value={geometry.stepX} min={1} max={VIEWPORT_LIMITS.maxSide} onChange={(v) => patch({ scrollStepX: v })} />
        </Field>
        <Field label="Pas vertical (px)">
          <NumberInput value={geometry.stepY} min={1} max={VIEWPORT_LIMITS.maxSide} onChange={(v) => patch({ scrollStepY: v })} />
        </Field>
      </div>
      <div className="field-row">
        <Field label="Largeur du monde (0 = auto)">
          <NumberInput
            value={layer.scrollContentWidth ?? 0}
            min={0}
            max={VIEWPORT_LIMITS.maxContentSide}
            onChange={(v) => patch({ scrollContentWidth: optional(v) })}
          />
        </Field>
        <Field label="Hauteur du monde (0 = auto)">
          <NumberInput
            value={layer.scrollContentHeight ?? 0}
            min={0}
            max={VIEWPORT_LIMITS.maxContentSide}
            onChange={(v) => patch({ scrollContentHeight: optional(v) })}
          />
        </Field>
      </div>
      <p className="panel-info">
        {geometry.columns * geometry.rows} position(s) ({geometry.columns} × {geometry.rows}, maximum {VIEWPORT_LIMITS.maxFrames}).
        Boutons : <code>gui:viewport {name} 1 0</code> (droite), <code>-1 0</code> (gauche), <code>0 1</code> (bas), <code>0 -1</code> (haut).
      </p>
      <p className="panel-info">{VIEWPORT_WHEEL_EDITOR_ONLY}</p>
    </>
  )
}

function NinePatchProperties({
  layer,
  patch,
  assets,
}: {
  layer: GuiLayer
  patch: (partial: Partial<GuiLayer>) => void
  assets: Array<{ id: string; name: string }>
}) {
  const insets = layer.ninePatchInsets ?? { top: 4, right: 4, bottom: 4, left: 4 }
  const updateInset = (key: keyof typeof insets, value: number) => {
    const next = { ...insets, [key]: Math.max(0, Math.round(value)) }
    const minimum = ninePatchMinimumSize({ ninePatchInsets: next })
    // The inspector refuses an impossible destination instead of silently
    // shrinking a fixed corner or deforming it at compile time.
    if (layer.width < minimum.width || layer.height < minimum.height) return
    patch({ ninePatchInsets: next })
  }

  return (
    <>
      <div className="section-title">Ninepatch</div>
      <Field label="Asset source">
        <select value={layer.src ?? ''} onChange={(e) => patch({ src: e.target.value || undefined })}>
          <option value="">— aucun —</option>
          {assets.map((asset) => (
            <option key={asset.id} value={asset.id}>
              {asset.name} ({asset.id})
            </option>
          ))}
        </select>
      </Field>
      <p className="panel-info">Les marges sont des pixels de la texture source. Les coins restent toujours à taille fixe.</p>
      <div className="field-row">
        <Field label="Haut"><NumberInput value={insets.top} min={0} onChange={(value) => updateInset('top', value)} /></Field>
        <Field label="Droite"><NumberInput value={insets.right} min={0} onChange={(value) => updateInset('right', value)} /></Field>
      </div>
      <div className="field-row">
        <Field label="Bas"><NumberInput value={insets.bottom} min={0} onChange={(value) => updateInset('bottom', value)} /></Field>
        <Field label="Gauche"><NumberInput value={insets.left} min={0} onChange={(value) => updateInset('left', value)} /></Field>
      </div>
      <div className="field-row">
        <Field label="Bords">
          <select
            value={layer.ninePatchEdgeMode ?? 'stretch'}
            onChange={(e) => patch({ ninePatchEdgeMode: e.target.value as NinePatchRepeat })}
          >
            <option value="stretch">Étirement</option>
            <option value="repeat">Répétition</option>
            <option value="round">Répétition ajustée</option>
          </select>
        </Field>
        <Field label="Centre">
          <select
            value={layer.ninePatchCenterMode ?? 'stretch'}
            onChange={(e) => patch({ ninePatchCenterMode: e.target.value as GuiLayer['ninePatchCenterMode'] })}
          >
            <option value="stretch">Étirement</option>
            <option value="repeat">Répétition</option>
            <option value="round">Répétition ajustée</option>
            <option value="none">Transparent</option>
          </select>
        </Field>
      </div>
      <label className="prop-field prop-checkbox">
        <span className="prop-label">Remplir le centre</span>
        <input
          type="checkbox"
          checked={layer.ninePatchFill !== false}
          onChange={(e) => patch({ ninePatchFill: e.target.checked })}
        />
      </label>
    </>
  )
}

/** Rebuilds the tile array on grid resize, preserving overlapping cells. */
function resizeTilemap(layer: GuiLayer, cols: number, rows: number): Partial<GuiLayer> {
  const oldCols = layer.tileCols ?? 1
  const oldTiles = layer.tiles ?? []
  const size = layer.tileSize ?? 18
  const tiles = Array<string | null>(cols * rows).fill(null)
  for (let row = 0; row < rows; row++) {
    for (let col = 0; col < cols; col++) {
      if (col < oldCols) {
        tiles[row * cols + col] = oldTiles[row * oldCols + col] ?? null
      }
    }
  }
  return { tileCols: cols, tileRows: rows, tiles, width: cols * size, height: rows * size }
}

/** `inert` : le jeu n'applique pas ce réglage (infobulle) ; grisé si le champ n'a aucun usage. */
function Field({ label, children, inert }: { label: string; children: ReactNode; inert?: InertHint }) {
  return (
    <label
      className={inert?.disabled ? 'prop-field prop-field-inert' : 'prop-field'}
      title={inert?.hint}
    >
      <span className="prop-label">{label}</span>
      {children}
    </label>
  )
}

function NumberInput({
  value,
  onChange,
  min,
  max,
  disabled,
}: {
  value: number
  onChange: (value: number) => void
  min?: number
  max?: number
  disabled?: boolean
}) {
  return (
    <input
      type="number"
      value={value}
      min={min}
      max={max}
      disabled={disabled}
      onChange={(e) => {
        const parsed = Number(e.target.value)
        if (Number.isFinite(parsed)) onChange(parsed)
      }}
    />
  )
}
