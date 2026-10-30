import type { ReactNode } from 'react'
import type { FlexProps, GuiLayer, NinePatchRepeat } from '../model/layers'
import { ninePatchMinimumSize, UNSET_FLEX } from '../model/layers'
import { findLayer, findParentId, updateLayer } from '../model/layerOps'
import { defaultTextColor } from '../model/textColor'
import { ownerViewId, withLayerView } from '../model/viewLayers'
import { VIEWPORT_LIMITS, viewportGeometry, viewportName } from '../model/viewport'
import { useActiveView } from '../render/useActiveView'
import { inertHints, noEffectInGame, viewportWheelEditorOnly, type InertHint } from '../model/inertProperties'
import { ui } from '../net/text'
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
          <h2>{ui('Propriétés', 'Properties')}</h2>
        </div>
        <p className="panel-info">{ui('Sélectionnez un layer sur le canvas ou dans l’arbre.', 'Select a layer on the canvas or in the tree.')}</p>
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
        <h2>{ui('Propriétés', 'Properties')} — {layer.type}</h2>
      </div>

      <Field label={ui('Nom', 'Name')} inert={inert.name}>
        <input value={layer.name} onChange={(e) => patch({ name: e.target.value })} />
      </Field>

      {/* Seule une racine se rattache : un calque imbriqué suit la vue de sa racine. */}
      {attachable.length > 0 && doc?.layers.some((root) => root.id === layer.id) && (
        <Field label={ui('Vue', 'View')}>
          <select
            value={ownerViewId(layer, attachableIds) ?? ''}
            onChange={(e) =>
              mutateLayers((layers) => updateLayer(layers, layer.id, (current) => withLayerView(current, e.target.value || null)))
            }
          >
            <option value="">{ui('Décor commun (toutes les vues)', 'Shared backdrop (all views)')}</option>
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
          <Field label={ui('Largeur', 'Width')} inert={inert.width}>
            <NumberInput
              value={layer.width}
              min={layer.type === 'ninepatch' ? ninePatchMinimumSize(layer).width : 1}
              disabled={inert.width?.disabled}
              onChange={(width) => patch({ width })}
            />
          </Field>
          <Field label={ui('Hauteur', 'Height')} inert={inert.height}>
            <NumberInput
              value={layer.height}
              min={layer.type === 'ninepatch' ? ninePatchMinimumSize(layer).height : 1}
              disabled={inert.height?.disabled}
              onChange={(height) => patch({ height })}
            />
          </Field>
        </div>
      )}

      <Field label={`${ui('Opacité', 'Opacity')} — ${Math.round(layer.opacity * 100)}%`} inert={inert.opacity}>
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
            <option value="">{none()}</option>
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
          <Field label={ui('Texte', 'Text')}>
            <textarea
              rows={2}
              value={layer.text ?? ''}
              onChange={(e) => patch({ text: e.target.value })}
            />
          </Field>
          <div className="field-row">
            <Field label={ui('Couleur', 'Color')}>
              <input
                type="color"
                value={(layer.color ?? defaultTextColor(assets)).toLowerCase()}
                onChange={(e) => patch({ color: e.target.value })}
              />
            </Field>
            <Field label={ui('Alignement', 'Alignment')} inert={inert.alignment}>
              <select
                value={layer.alignment}
                onChange={(e) => patch({ alignment: e.target.value as GuiLayer['alignment'] })}
              >
                <option value="left">{ui('Gauche', 'Left')}</option>
                <option value="center">{ui('Centre', 'Center')}</option>
                <option value="right">{ui('Droite', 'Right')}</option>
              </select>
            </Field>
          </div>
          {/* Alphabets du pack : placent le texte à sa hauteur en jeu, placeholders compris (`<gui_line>`). */}
          <Field label={ui('Police', 'Font')}>
            <select
              value={layer.textFont ?? ''}
              onChange={(e) => patch({ textFont: e.target.value || undefined })}
            >
              <option value="">
                {assets.textAlphabets?.length
                  ? ui(`Par défaut (${assets.textAlphabets[0]})`, `Default (${assets.textAlphabets[0]})`)
                  : ui('Aucun alphabet dans le pack', 'No alphabet in the pack')}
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
                <option value="row">{ui('Ligne', 'Row')}</option>
                <option value="column">{ui('Colonne', 'Column')}</option>
              </select>
            </Field>
            <Field label="Wrap">
              <select
                value={flex.wrap}
                onChange={(e) => patchFlex({ wrap: e.target.value as FlexProps['wrap'] })}
              >
                <option value="nowrap">{ui('Non', 'No')}</option>
                <option value="wrap">{ui('Oui', 'Yes')}</option>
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
                <option value="stretch" disabled>Stretch ({noEffectInGame()})</option>
              </select>
            </Field>
          </div>
          <div className="field-row">
            <Field label={ui('Gap colonne', 'Column gap')}>
              <NumberInput
                value={flex.columnGap}
                min={0}
                onChange={(columnGap) => patchFlex({ columnGap })}
              />
            </Field>
            <Field label={ui('Gap ligne', 'Row gap')}>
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
            <Field label={ui('Colonnes', 'Columns')}>
              <NumberInput
                value={layer.tileCols ?? 1}
                min={1}
                max={64}
                onChange={(tileCols) => patch(resizeTilemap(layer, tileCols, layer.tileRows ?? 1))}
              />
            </Field>
            <Field label={ui('Lignes', 'Rows')}>
              <NumberInput
                value={layer.tileRows ?? 1}
                min={1}
                max={64}
                onChange={(tileRows) => patch(resizeTilemap(layer, layer.tileCols ?? 1, tileRows))}
              />
            </Field>
          </div>
          <Field label={ui('Taille de tuile (px)', 'Tile size (px)')}>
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
            {ui(
              'Sélectionnez un asset (pinceau) dans le panneau du bas puis peignez les cellules. Alt/clic droit = gomme.',
              'Select an asset (brush) in the bottom panel, then paint the cells. Alt/right click = eraser.',
            )}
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
      <Field label={ui('Nom (actions gui:viewport)', 'Name (gui:viewport actions)')}>
        <input
          value={layer.scrollId ?? ''}
          placeholder={layer.id}
          onChange={(e) => patch({ scrollId: e.target.value.trim() || undefined })}
        />
      </Field>
      <div className="field-row">
        <Field label={ui('Pas horizontal (px)', 'Horizontal step (px)')}>
          <NumberInput value={geometry.stepX} min={1} max={VIEWPORT_LIMITS.maxSide} onChange={(v) => patch({ scrollStepX: v })} />
        </Field>
        <Field label={ui('Pas vertical (px)', 'Vertical step (px)')}>
          <NumberInput value={geometry.stepY} min={1} max={VIEWPORT_LIMITS.maxSide} onChange={(v) => patch({ scrollStepY: v })} />
        </Field>
      </div>
      <div className="field-row">
        <Field label={ui('Largeur du monde (0 = auto)', 'World width (0 = auto)')}>
          <NumberInput
            value={layer.scrollContentWidth ?? 0}
            min={0}
            max={VIEWPORT_LIMITS.maxContentSide}
            onChange={(v) => patch({ scrollContentWidth: optional(v) })}
          />
        </Field>
        <Field label={ui('Hauteur du monde (0 = auto)', 'World height (0 = auto)')}>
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
        {ui('Boutons :', 'Buttons:')} <code>gui:viewport {name} 1 0</code> ({ui('droite', 'right')}), <code>-1 0</code> ({ui('gauche', 'left')}), <code>0 1</code> ({ui('bas', 'down')}), <code>0 -1</code> ({ui('haut', 'up')}).
      </p>
      <p className="panel-info">{viewportWheelEditorOnly()}</p>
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
      <Field label={ui('Asset source', 'Source asset')}>
        <select value={layer.src ?? ''} onChange={(e) => patch({ src: e.target.value || undefined })}>
          <option value="">{none()}</option>
          {assets.map((asset) => (
            <option key={asset.id} value={asset.id}>
              {asset.name} ({asset.id})
            </option>
          ))}
        </select>
      </Field>
      <p className="panel-info">
        {ui(
          'Les marges sont des pixels de la texture source. Les coins restent toujours à taille fixe.',
          'The margins are pixels of the source texture. The corners always keep a fixed size.',
        )}
      </p>
      <div className="field-row">
        <Field label={ui('Haut', 'Top')}><NumberInput value={insets.top} min={0} onChange={(value) => updateInset('top', value)} /></Field>
        <Field label={ui('Droite', 'Right')}><NumberInput value={insets.right} min={0} onChange={(value) => updateInset('right', value)} /></Field>
      </div>
      <div className="field-row">
        <Field label={ui('Bas', 'Bottom')}><NumberInput value={insets.bottom} min={0} onChange={(value) => updateInset('bottom', value)} /></Field>
        <Field label={ui('Gauche', 'Left')}><NumberInput value={insets.left} min={0} onChange={(value) => updateInset('left', value)} /></Field>
      </div>
      <div className="field-row">
        <Field label={ui('Bords', 'Edges')}>
          <select
            value={layer.ninePatchEdgeMode ?? 'stretch'}
            onChange={(e) => patch({ ninePatchEdgeMode: e.target.value as NinePatchRepeat })}
          >
            <option value="stretch">{ui('Étirement', 'Stretch')}</option>
            <option value="repeat">{ui('Répétition', 'Repeat')}</option>
            <option value="round">{ui('Répétition ajustée', 'Round')}</option>
          </select>
        </Field>
        <Field label={ui('Centre', 'Center')}>
          <select
            value={layer.ninePatchCenterMode ?? 'stretch'}
            onChange={(e) => patch({ ninePatchCenterMode: e.target.value as GuiLayer['ninePatchCenterMode'] })}
          >
            <option value="stretch">{ui('Étirement', 'Stretch')}</option>
            <option value="repeat">{ui('Répétition', 'Repeat')}</option>
            <option value="round">{ui('Répétition ajustée', 'Round')}</option>
            <option value="none">{ui('Transparent', 'Transparent')}</option>
          </select>
        </Field>
      </div>
      <label className="prop-field prop-checkbox">
        <span className="prop-label">{ui('Remplir le centre', 'Fill the center')}</span>
        <input
          type="checkbox"
          checked={layer.ninePatchFill !== false}
          onChange={(e) => patch({ ninePatchFill: e.target.checked })}
        />
      </label>
    </>
  )
}

const none = () => ui('— aucun —', '— none —')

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

/** `inert` : le jeu n'applique pas ce réglage (mention sous le champ et infobulle) ; grisé si le champ n'a aucun usage. */
function Field({ label, children, inert }: { label: string; children: ReactNode; inert?: InertHint }) {
  return (
    <label
      className={inert?.disabled ? 'prop-field prop-field-inert' : 'prop-field'}
      title={inert?.hint}
    >
      <span className="prop-label">{label}</span>
      {children}
      {inert && <small className="prop-inert-hint">{inert.hint}</small>}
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
