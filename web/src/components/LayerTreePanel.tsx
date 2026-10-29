import { useState } from 'react'
import type { DragEvent } from 'react'
import type { GuiLayer } from '../model/layers'
import { findParentId } from '../model/layerOps'
import { attachedViewIds, ownerViewId } from '../model/viewLayers'
import { ui } from '../net/text'
import { useActiveView } from '../render/useActiveView'
import { useActiveDoc, useEditorStore } from '../state/editorStore'

/**
 * Hierarchical layer tree (the in-game z-order: later/lower = drawn on top).
 *
 * Drag & drop:
 * - drop on the TOP third of a row    → insert before it
 * - drop on the BOTTOM third          → insert after it
 * - drop on the MIDDLE of a container/viewport row → nest inside it
 *
 * Dans un menu à vues, l'arbre montre le décor commun et les calques de la vue active (les autres
 * restent dans le document). Chaque racine porte l'étiquette de sa vue.
 */

const TYPE_ICONS: Record<GuiLayer['type'], string> = {
  image: '🖼',
  text: 'T',
  container: '⬒',
  viewport: '⇕',
  tilemap: '▦',
  ninepatch: '▣',
}

const NESTABLE = new Set<GuiLayer['type']>(['container', 'viewport'])

type DropZone = 'before' | 'inside' | 'after'

export function LayerTreePanel() {
  const doc = useActiveDoc()
  const selectedLayerId = useEditorStore((s) => s.selectedLayerId)
  const selectLayer = useEditorStore((s) => s.selectLayer)
  const patchLayer = useEditorStore((s) => s.patchLayer)
  const deleteLayer = useEditorStore((s) => s.deleteLayer)
  const moveLayerTo = useEditorStore((s) => s.moveLayerTo)

  const [dropTarget, setDropTarget] = useState<{ id: string; zone: DropZone } | null>(null)
  const { viewId, attachable, attachableIds } = useActiveView(doc)

  if (!doc) return null

  const layers = doc.layers
  const viewNames = new Map(attachable.map((view) => [view.id, view.name]))
  const hasViews = attachable.length > 0
  const shownRoots = layers.filter((layer) => {
    const owner = ownerViewId(layer, attachableIds)
    return owner === null || owner === viewId
  })
  const noneAttached = hasViews && attachedViewIds(layers, attachableIds).size === 0
  const activeCannotOwn = hasViews && viewId !== null && !attachableIds.has(viewId)

  const computeZone = (event: DragEvent, layer: GuiLayer): DropZone => {
    const rect = (event.currentTarget as HTMLElement).getBoundingClientRect()
    const ratio = (event.clientY - rect.top) / rect.height
    if (NESTABLE.has(layer.type)) {
      if (ratio < 0.3) return 'before'
      if (ratio > 0.7) return 'after'
      return 'inside'
    }
    return ratio < 0.5 ? 'before' : 'after'
  }

  const handleDrop = (event: DragEvent, target: GuiLayer, zone: DropZone) => {
    event.preventDefault()
    event.stopPropagation()
    setDropTarget(null)
    const draggedId = event.dataTransfer.getData('application/x-gui-layer')
    if (!draggedId || draggedId === target.id) return

    if (zone === 'inside') {
      moveLayerTo(draggedId, target.id, null)
      return
    }
    const parentId = findParentId(layers, target.id) ?? null
    const siblings = parentId === null ? layers : findSiblings(layers, parentId)
    const targetIndex = siblings.findIndex((sibling) => sibling.id === target.id)
    if (targetIndex === -1) return
    moveLayerTo(draggedId, parentId, zone === 'before' ? targetIndex : targetIndex + 1)
  }

  const renderNode = (layer: GuiLayer, depth: number) => {
    const isSelected = selectedLayerId === layer.id
    const zone = dropTarget?.id === layer.id ? dropTarget.zone : null

    return (
      <div key={layer.id}>
        <div
          className={[
            'tree-row',
            isSelected ? 'selected' : '',
            zone === 'inside' ? 'drop-inside' : '',
            zone === 'before' ? 'drop-before' : '',
            zone === 'after' ? 'drop-after' : '',
          ].join(' ')}
          style={{ paddingLeft: 8 + depth * 14 }}
          draggable
          onClick={() => selectLayer(layer.id)}
          onDragStart={(e) => {
            e.dataTransfer.setData('application/x-gui-layer', layer.id)
            e.dataTransfer.effectAllowed = 'move'
          }}
          onDragOver={(e) => {
            if (!e.dataTransfer.types.includes('application/x-gui-layer')) return
            e.preventDefault()
            setDropTarget({ id: layer.id, zone: computeZone(e, layer) })
          }}
          onDragLeave={() => setDropTarget((current) => (current?.id === layer.id ? null : current))}
          onDrop={(e) => handleDrop(e, layer, computeZone(e, layer))}
        >
          <span className="tree-icon">{TYPE_ICONS[layer.type]}</span>
          <RenamableLabel
            name={layer.name}
            onRename={(name) => patchLayer(layer.id, { name })}
          />
          {hasViews && depth === 0 && (
            <span className="tree-view-badge" title={ui('Vue dont ce calque fait le décor', 'View this layer is the backdrop of')}>
              {viewNames.get(ownerViewId(layer, attachableIds) ?? '') ?? ui('commun', 'shared')}
            </span>
          )}
          <span className="tree-actions">
            <button
              className="tree-action"
              title={layer.visible ? ui('Masquer', 'Hide') : ui('Afficher', 'Show')}
              onClick={(e) => {
                e.stopPropagation()
                patchLayer(layer.id, { visible: !layer.visible })
              }}
            >
              {layer.visible ? '👁' : '◌'}
            </button>
            <button
              className="tree-action"
              title={
                layer.locked
                  ? ui('Déverrouiller (éditeur seulement)', 'Unlock (editor only)')
                  : ui('Verrouiller (éditeur seulement)', 'Lock (editor only)')
              }
              onClick={(e) => {
                e.stopPropagation()
                patchLayer(layer.id, { locked: !layer.locked })
              }}
            >
              {layer.locked ? '🔒' : '🔓'}
            </button>
            <button
              className="tree-action danger"
              title={ui('Supprimer', 'Delete')}
              onClick={(e) => {
                e.stopPropagation()
                deleteLayer(layer.id)
              }}
            >
              ✕
            </button>
          </span>
        </div>
        {layer.children.map((child) => renderNode(child, depth + 1))}
      </div>
    )
  }

  return (
    <div className="layer-tree-panel">
      <div className="panel-header">
        <h2>
          Layers ({shownRoots.length === layers.length ? layers.length : `${shownRoots.length} / ${layers.length}`})
        </h2>
      </div>
      {layers.length === 0 && (
        <p className="panel-info">
          {ui('Aucun layer. Utilisez la barre d’outils ou glissez un asset sur le canvas.', 'No layer. Use the toolbar or drag an asset onto the canvas.')}
        </p>
      )}
      {noneAttached && (
        <p className="panel-info">
          {ui(
            'Aucun calque n’est rattaché à une vue : tous forment le décor commun. Un nouveau calque se rattache à la vue active ; le champ « Vue » des propriétés en déplace un existant.',
            'No layer is attached to a view: they all form the shared backdrop. A new layer attaches to the active view; the “View” field in the properties moves an existing one.',
          )}
        </p>
      )}
      {activeCannotOwn && (
        <p className="panel-info">
          {ui(
            'La vue active est héritée du modèle ou dérivée d’un gabarit : elle ne reçoit pas de calques, seul le décor commun est listé.',
            'The active view is inherited from the template or derived from a layout: it takes no layers, only the shared backdrop is listed.',
          )}
        </p>
      )}
      <div className="tree-nodes">{shownRoots.map((layer) => renderNode(layer, 0))}</div>
    </div>
  )
}

function findSiblings(layers: GuiLayer[], parentId: string): GuiLayer[] {
  const stack = [...layers]
  while (stack.length > 0) {
    const layer = stack.pop()!
    if (layer.id === parentId) return layer.children
    stack.push(...layer.children)
  }
  return []
}

function RenamableLabel({ name, onRename }: { name: string; onRename: (name: string) => void }) {
  const [editing, setEditing] = useState(false)
  const [value, setValue] = useState(name)

  if (!editing) {
    return (
      <span
        className="tree-label"
        onDoubleClick={(e) => {
          e.stopPropagation()
          setValue(name)
          setEditing(true)
        }}
      >
        {name}
      </span>
    )
  }

  const commit = () => {
    setEditing(false)
    const trimmed = value.trim()
    if (trimmed && trimmed !== name) onRename(trimmed)
  }

  return (
    <input
      className="tree-rename-input"
      value={value}
      autoFocus
      onClick={(e) => e.stopPropagation()}
      onChange={(e) => setValue(e.target.value)}
      onBlur={commit}
      onKeyDown={(e) => {
        if (e.key === 'Enter') commit()
        if (e.key === 'Escape') setEditing(false)
      }}
    />
  )
}
