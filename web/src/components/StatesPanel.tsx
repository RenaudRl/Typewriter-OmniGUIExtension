import { useMemo, useState } from 'react'
import { newMenuState, OPERATORS, overrideTakesEffect, type FactCondition, type LayerOverride, type MenuState } from '../model/states'
import { findLayer } from '../model/layerOps'
import { findItemByEditorId } from '../model/poolOps'
import { useActiveDoc, useEditorStore } from '../state/editorStore'

/**
 * Menu states editor (LayerOverride system).
 *
 * - States list with priority/inheritance, add/delete
 * - Conditions editor (fact/always types; composite and/or/not preserved as-is)
 * - Per-layer overrides: pick the selected canvas layer, override any subset
 *   of its visual fields (empty = inherit)
 * - "Aperçu" activates a state on the canvas (inheritance chain applied)
 */

export function StatesPanel() {
  const doc = useActiveDoc()
  const activeStateId = useEditorStore((s) => s.activeStateId)
  const setActiveState = useEditorStore((s) => s.setActiveState)
  const upsertState = useEditorStore((s) => s.upsertState)
  const deleteState = useEditorStore((s) => s.deleteState)
  const setLayerOverride = useEditorStore((s) => s.setLayerOverride)
  const selectedLayerId = useEditorStore((s) => s.selectedLayerId)
  const selectedPoolItemId = useEditorStore((s) => s.selectedPoolItemId)

  const [editingId, setEditingId] = useState<string | null>(null)

  // Avant les retours anticipés : un hook placé après cesse de s'exécuter dès que le panneau rend
  // son état vide, et React casse tout l'éditeur (« rendered more hooks than during the previous
  // render »).
  const selectedSlot = useMemo(
    () => (doc && selectedPoolItemId ? findItemByEditorId(doc.pool).get(selectedPoolItemId)?.item ?? null : null),
    [doc, selectedPoolItemId],
  )

  if (!doc) return null
  if (doc.statesStatus === 'pending') {
    return <p className="panel-info">Chargement des états…</p>
  }
  if (doc.statesStatus === 'failed') {
    return (
      <p className="panel-info" role="alert">
        Le chargement des états a échoué : ils ne sont ni affichés ni enregistrés, pour ne pas
        effacer ceux du serveur. « Recharger » réessaie (abandonne les modifications locales).
      </p>
    )
  }

  const states = Object.values(doc.states).sort((a, b) => b.priority - a.priority)
  const editing = editingId ? doc.states[editingId] : null
  const selectedSlotKey = selectedSlot && typeof selectedSlot.x === 'number' && typeof selectedSlot.y === 'number'
    ? `${selectedSlot.x}:${selectedSlot.y}`
    : null

  const handleAdd = () => {
    const name = window.prompt('Nom du nouvel état (ex: hovered, locked, premium) :')
    if (!name) return
    const id = name.trim().toLowerCase().replace(/[^a-z0-9_-]/g, '_')
    if (!id || doc.states[id]) return
    upsertState(newMenuState(id, name.trim()))
    setEditingId(id)
  }

  return (
    <div className="states-panel">
      <div className="panel-header">
        <h2>États ({states.length})</h2>
        <button className="icon-button" onClick={handleAdd} title="Ajouter un état">
          +
        </button>
      </div>

      <label className="prop-field">
        <span className="prop-label">Aperçu sur le canvas</span>
        <select
          value={activeStateId ?? ''}
          disabled={states.length === 0}
          onChange={(e) => setActiveState(e.target.value || null)}
        >
          <option value="">Défaut (aucun état)</option>
          {states.map((s) => (
            <option key={s.id} value={s.id}>
              {s.name}
            </option>
          ))}
        </select>
      </label>

      {states.length === 0 && (
        <p className="panel-info">
          Aucun état. Les états permettent de modifier l’apparence du menu selon des conditions
          (facts Typewriter, permissions…).
        </p>
      )}

      <div className="states-list">
        {states.map((s) => (
          <div
            key={s.id}
            className={`state-row ${editingId === s.id ? 'selected' : ''}`}
            onClick={() => setEditingId(editingId === s.id ? null : s.id)}
          >
            <span className="state-name">{s.name}</span>
            <span className="state-meta">
              p{s.priority}
              {s.parentId ? ` ← ${s.parentId}` : ''} · {Object.keys(s.layerOverrides).length} override
              {Object.keys(s.layerOverrides).length === 1 ? '' : 's'}
            </span>
            <button
              className="tree-action danger"
              title="Supprimer l’état"
              onClick={(e) => {
                e.stopPropagation()
                deleteState(s.id)
                if (editingId === s.id) setEditingId(null)
              }}
            >
              ✕
            </button>
          </div>
        ))}
      </div>

      {editing && (
        <StateEditor
          key={editing.id}
          menuState={editing}
          allStates={states}
          selectedLayerId={selectedLayerId}
          selectedSlotKey={selectedSlotKey}
          layerName={(id) => findLayer(doc.layers, id)?.name ?? id}
          onChange={upsertState}
          onSetOverride={(layerId, override) => setLayerOverride(editing.id, layerId, override)}
        />
      )}
    </div>
  )
}

// ─── Single state editor ────────────────────────────────────────────────────

interface StateEditorProps {
  menuState: MenuState
  allStates: MenuState[]
  selectedLayerId: string | null
  selectedSlotKey: string | null
  layerName: (layerId: string) => string
  onChange: (state: MenuState) => void
  onSetOverride: (layerId: string, override: LayerOverride | null) => void
}

function StateEditor({ menuState, allStates, selectedLayerId, selectedSlotKey, layerName, onChange, onSetOverride }: StateEditorProps) {
  const patch = (partial: Partial<MenuState>) => onChange({ ...menuState, ...partial })

  const isFact = (c: unknown): c is FactCondition =>
    typeof c === 'object' && c !== null && (c as Record<string, unknown>).type === 'fact'

  const patchCondition = (index: number, partial: Partial<FactCondition>) => {
    const conditions = [...menuState.conditions]
    const current = conditions[index]
    if (!isFact(current)) return
    conditions[index] = { ...current, ...partial }
    patch({ conditions })
  }

  return (
    <div className="state-editor">
      <div className="section-title">État « {menuState.name} »</div>

      <div className="field-row">
        <label className="prop-field">
          <span className="prop-label">Nom</span>
          <input value={menuState.name} onChange={(e) => patch({ name: e.target.value })} />
        </label>
        <label className="prop-field">
          <span className="prop-label">Priorité</span>
          <input
            type="number"
            value={menuState.priority}
            onChange={(e) => patch({ priority: Number(e.target.value) || 0 })}
          />
        </label>
      </div>

      <label className="prop-field">
        <span className="prop-label">Hérite de</span>
        <select
          value={menuState.parentId ?? ''}
          onChange={(e) => patch({ parentId: e.target.value || null })}
        >
          <option value="">— aucun —</option>
          {allStates
            .filter((s) => s.id !== menuState.id && !isDescendant(allStates, menuState.id, s.id))
            .map((s) => (
              <option key={s.id} value={s.id}>
                {s.name}
              </option>
            ))}
        </select>
      </label>

      {/* Conditions */}
      <div className="section-title">
        Conditions
        <button
          className="icon-button small"
          title="Ajouter une condition de fact"
          onClick={() =>
            patch({
              conditions: [
                ...menuState.conditions,
                { type: 'fact', factKey: '', operator: 'EQ', value: 0 } satisfies FactCondition,
              ],
            })
          }
        >
          +
        </button>
      </div>
      {menuState.conditions.length === 0 && (
        <p className="panel-info">Aucune condition — l’état ne s’activera jamais seul (utilisable comme parent).</p>
      )}
      {menuState.conditions.map((condition, index) => (
        <div key={index} className="condition-row">
          {isFact(condition) ? (
            <>
              <input
                className="condition-fact"
                placeholder="fact (ex: player.level)"
                value={condition.factKey}
                onChange={(e) => patchCondition(index, { factKey: e.target.value })}
              />
              <select
                value={condition.operator}
                onChange={(e) => patchCondition(index, { operator: e.target.value })}
              >
                {OPERATORS.map((op) => (
                  <option key={op} value={op}>
                    {op}
                  </option>
                ))}
              </select>
              <input
                className="condition-value"
                type="number"
                value={condition.value}
                onChange={(e) => patchCondition(index, { value: Number(e.target.value) || 0 })}
              />
            </>
          ) : (
            <code className="condition-opaque" title="Condition composite (and/or/not) — préservée telle quelle">
              {JSON.stringify(condition).slice(0, 40)}…
            </code>
          )}
          <button
            className="tree-action danger"
            onClick={() => patch({ conditions: menuState.conditions.filter((_, i) => i !== index) })}
          >
            ✕
          </button>
        </div>
      ))}

      <div className="section-title">Disposition dynamique</div>
      <div className="prop-grid">
        <label className="prop-field">
          Slots visibles (indices)
          <input
            value={(menuState.layoutOverrides.visibleSlots ?? []).join(',')}
            placeholder="tous"
            onChange={(e) => patch({ layoutOverrides: { ...menuState.layoutOverrides, visibleSlots: parseSlotIndices(e.target.value) } })}
          />
        </label>
        <label className="prop-field">
          Slots masqués (indices)
          <input
            value={(menuState.layoutOverrides.hiddenSlots ?? []).join(',')}
            placeholder="aucun"
            onChange={(e) => patch({ layoutOverrides: { ...menuState.layoutOverrides, hiddenSlots: parseSlotIndices(e.target.value) } })}
          />
        </label>
      </div>
      <label className="prop-field">
        Page imposée (0 = première)
        <input
          type="number"
          min={0}
          value={menuState.layoutOverrides.activePage ?? ''}
          onChange={(e) => patch({ layoutOverrides: { ...menuState.layoutOverrides, activePage: e.target.value === '' ? undefined : Math.max(0, Number(e.target.value) || 0) } })}
        />
      </label>

      {/* Layer overrides */}
      <div className="section-title">
        Overrides visuels et slots
        {(selectedSlotKey ?? selectedLayerId) && !menuState.layerOverrides[selectedSlotKey ?? selectedLayerId!] && (
          <button
            className="icon-button small"
            title="Surcharger le slot ou layer sélectionné"
            onClick={() => onSetOverride(selectedSlotKey ?? selectedLayerId!, {})}
          >
            + sélection
          </button>
        )}
      </div>
      {Object.keys(menuState.layerOverrides).length === 0 && (
        <p className="panel-info">
          Sélectionnez un slot réel ou un layer sur le canvas puis cliquez « + sélection ».
        </p>
      )}
      {Object.entries(menuState.layerOverrides).map(([layerId, override]) => (
        <OverrideEditor
          key={layerId}
          layerId={layerId}
          layerLabel={!overrideTakesEffect(layerId) ? layerName(layerId) : layerId.includes(':') ? `Slot virtuel ${layerId}` : `Slot ${layerId}`}
          noEffectInGame={!overrideTakesEffect(layerId)}
          override={override}
          onChange={(next) => onSetOverride(layerId, next)}
          onRemove={() => onSetOverride(layerId, null)}
        />
      ))}
    </div>
  )
}

// ─── Layer override editor ──────────────────────────────────────────────────

interface OverrideEditorProps {
  layerId: string
  layerLabel: string
  /** Clé qui n'est ni `x:y` ni un index de slot : le moteur ne l'applique jamais (S-11). */
  noEffectInGame: boolean
  override: LayerOverride
  onChange: (override: LayerOverride) => void
  onRemove: () => void
}

function OverrideEditor({ layerLabel, noEffectInGame, override, onChange, onRemove }: OverrideEditorProps) {
  const setNum = (key: keyof LayerOverride, raw: string) => {
    if (raw === '') {
      const next = { ...override }
      delete next[key]
      onChange(next)
    } else {
      const value = Number(raw)
      if (Number.isFinite(value)) onChange({ ...override, [key]: value })
    }
  }

  const setStr = (key: keyof LayerOverride, raw: string) => {
    if (raw === '') {
      const next = { ...override }
      delete next[key]
      onChange(next)
    } else {
      onChange({ ...override, [key]: raw })
    }
  }

  return (
    <div className="override-editor">
      <div className="override-header">
        <span className="tree-label" title={layerLabel}>
          {layerLabel}
        </span>
        {noEffectInGame && (
          <span
            className="panel-info"
            title="Le moteur ne recompose pas les calques décoratifs par état : seuls les slots (x:y ou index) sont surchargés en jeu."
          >
            sans effet en jeu
          </span>
        )}
        <button className="tree-action danger" onClick={onRemove} title="Retirer l’override">
          ✕
        </button>
      </div>

      <div className="field-row">
        <label className="prop-field">
          <span className="prop-label">Visible</span>
          <select
            value={override.visible === undefined ? '' : override.visible ? '1' : '0'}
            onChange={(e) => {
              if (e.target.value === '') {
                const next = { ...override }
                delete next.visible
                onChange(next)
              } else {
                onChange({ ...override, visible: e.target.value === '1' })
              }
            }}
          >
            <option value="">hériter</option>
            <option value="1">visible</option>
            <option value="0">masqué</option>
          </select>
        </label>
        <label className="prop-field">
          <span className="prop-label">Opacité</span>
          <input
            type="number"
            step={0.05}
            min={0}
            max={1}
            placeholder="hériter"
            value={override.opacity ?? ''}
            onChange={(e) => setNum('opacity', e.target.value)}
          />
        </label>
      </div>
      <div className="field-row">
        <label className="prop-field">
          <span className="prop-label">X</span>
          <input type="number" placeholder="—" value={override.x ?? ''} onChange={(e) => setNum('x', e.target.value)} />
        </label>
        <label className="prop-field">
          <span className="prop-label">Y</span>
          <input type="number" placeholder="—" value={override.y ?? ''} onChange={(e) => setNum('y', e.target.value)} />
        </label>
        <label className="prop-field">
          <span className="prop-label">L</span>
          <input type="number" placeholder="—" value={override.width ?? ''} onChange={(e) => setNum('width', e.target.value)} />
        </label>
        <label className="prop-field">
          <span className="prop-label">H</span>
          <input type="number" placeholder="—" value={override.height ?? ''} onChange={(e) => setNum('height', e.target.value)} />
        </label>
      </div>
      <div className="field-row">
        <label className="prop-field">
          <span className="prop-label">Texte</span>
          <input placeholder="hériter" value={override.text ?? ''} onChange={(e) => setStr('text', e.target.value)} />
        </label>
        <label className="prop-field">
          <span className="prop-label">Couleur</span>
          <input placeholder="#…" value={override.color ?? ''} onChange={(e) => setStr('color', e.target.value)} />
        </label>
      </div>
      <label className="prop-field">
        <span className="prop-label">Asset (src)</span>
        <input placeholder="hériter" value={override.src ?? ''} onChange={(e) => setStr('src', e.target.value)} />
      </label>
      <div className="field-row">
        <label className="prop-field">
          <span className="prop-label">Material</span>
          <input placeholder="hériter" value={override.material ?? ''} onChange={(e) => setStr('material', e.target.value)} />
        </label>
        <label className="prop-field">
          <span className="prop-label">Custom model data</span>
          <input type="number" min={0} value={override.customModelData ?? ''} onChange={(e) => setNum('customModelData', e.target.value)} />
        </label>
        <label className="prop-field">
          <span className="prop-label">Quantité</span>
          <input type="number" min={1} value={override.amount ?? ''} onChange={(e) => setNum('amount', e.target.value)} />
        </label>
      </div>
      <label className="prop-field">
        <span className="prop-label">Lore (une ligne par entrée)</span>
        <textarea
          rows={2}
          placeholder="hériter"
          value={override.lore?.join('\n') ?? ''}
          onChange={(e) => {
            const next = { ...override }
            if (!e.target.value) delete next.lore
            else next.lore = e.target.value.split('\n')
            onChange(next)
          }}
        />
      </label>
    </div>
  )
}

function parseSlotIndices(raw: string): number[] | undefined {
  const values = raw.split(',')
    .map((part) => Number(part.trim()))
    .filter((value) => Number.isInteger(value) && value >= 0)
  return values.length > 0 ? [...new Set(values)] : undefined
}

function isDescendant(states: MenuState[], rootId: string, candidateId: string): boolean {
  const byId = new Map(states.map((state) => [state.id, state]))
  let current = byId.get(candidateId)?.parentId
  const seen = new Set<string>()
  while (current && seen.add(current)) {
    if (current === rootId) return true
    current = byId.get(current)?.parentId ?? null
  }
  return false
}
