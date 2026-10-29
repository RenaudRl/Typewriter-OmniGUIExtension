import { useMemo } from 'react'
import { formatButtonType, nextFreeSeriesIndex, parseButtonType, type ButtonTypeParts } from '../model/buttonType'
import {
  FREE_ID,
  UNREGISTERED_OPTION,
  applyOptionValue,
  optionValue,
  resolveButtonTypeSelection,
  selectionOptionValue,
} from '../model/buttonTypeChoice'
import type { PoolItem } from '../model/pool'
import { commandIssue, textIssues } from '../model/inputRules'
import { findItemByEditorId } from '../model/poolOps'
import { useActiveDoc, useEditorStore } from '../state/editorStore'
import { EntryRefPicker } from './EntryRefPicker'
import { SchemaGroup } from './SchemaGroup'
import { FieldIssues } from './FieldIssues'
import { BlueprintField, type Blueprint } from './EntryFieldsPanel'
import { PermissionInput } from './PermissionInput'

/**
 * Properties panel for a REAL pool slot (GuiItemData of the layoutPool).
 *
 * Covers position/repetition, appearance basics (displayName/lore as
 * MiniMessage strings — Typewriter's Var<String> accepts plain literals),
 * behavior (buttonType from the ButtonTypeRegistry, permissions, cooldown,
 * pickup/ghost) and per-interaction commands.
 */

interface InteractionRow {
  type?: string
  commands?: unknown[]
  closeMenu?: boolean
  executeReturn?: boolean
  [key: string]: unknown
}

const INTERACTION_TYPES = [
  'LEFT_CLICK',
  'RIGHT_CLICK',
  'SHIFT_LEFT_CLICK',
  'SHIFT_RIGHT_CLICK',
  'MIDDLE_CLICK',
  'DOUBLE_CLICK',
  'DROP',
  'DROP_ALL',
  'SWAP_OFFHAND',
  'NUMBER_KEY_1',
  'NUMBER_KEY_2',
  'NUMBER_KEY_3',
  'NUMBER_KEY_4',
  'NUMBER_KEY_5',
  'NUMBER_KEY_6',
  'NUMBER_KEY_7',
  'NUMBER_KEY_8',
  'NUMBER_KEY_9',
  'MOVE_UP',
  'MOVE_DOWN',
  'MOVE_LEFT',
  'MOVE_RIGHT',
  'JUMP',
  'SNEAK',
  'SPRINT',
  'SCROLL_UP',
  'SCROLL_DOWN',
] as const

export function PoolItemPanel() {
  const doc = useActiveDoc()
  const selectedPoolItemId = useEditorStore((s) => s.selectedPoolItemId)
  const patchPoolItem = useEditorStore((s) => s.patchPoolItem)
  const deletePoolItem = useEditorStore((s) => s.deletePoolItem)
  const buttonTypes = useEditorStore((s) => s.buttonTypes)
  const entrySchema = useEditorStore((s) => s.entrySchema)

  const located = useMemo(() => {
    if (!doc || !selectedPoolItemId) return null
    return findItemByEditorId(doc.pool).get(selectedPoolItemId) ?? null
  }, [doc, selectedPoolItemId])

  // Avant le retour anticipé : un hook placé après ne s'exécute pas quand le panneau est vide,
  // et le premier slot sélectionné faisait alors planter React (« rendered more hooks »), donc
  // l'éditeur entier.
  const itemBlueprint = useMemo(
    () => (located ? findItemBlueprint(entrySchema?.dataBlueprint, located.layout.case, located.field) : null),
    [entrySchema, located],
  )

  if (!doc || !selectedPoolItemId || !located) {
    return <p className="panel-info">Sélectionnez un slot réel sur le canvas.</p>
  }

  const item = located.item
  const patch = (partial: Partial<PoolItem>) => patchPoolItem(selectedPoolItemId, partial)

  // ── buttonType helpers ──────────────────────────────────────────────────
  // Stored form is `BASE[:param][#index]`: the parameter carries an argument
  // ("DIMENSION:skills") and the index identifies one slot of a repeated
  // series ("QUEST_SLOT#3"), which is how scrolling lists address their cells.
  const parsed = parseButtonType(item.buttonType)
  const buttonBase = parsed.base
  const buttonParam = parsed.param
  const buttonIndex = parsed.index

  const setButtonParts = (parts: Partial<ButtonTypeParts>) =>
    patch({ buttonType: formatButtonType({ ...parsed, ...parts }) })
  const selection = resolveButtonTypeSelection(buttonTypes, item.buttonType, item.buttonPrefix ?? undefined)
  const selectedTypeInfo = selection.mode === 'typed' ? selection : null

  const lore = Array.isArray(item.lore) ? (item.lore as unknown[]) : []
  const triggers = Array.isArray(item.triggers)
    ? (item.triggers as unknown[]).filter((ref): ref is string => typeof ref === 'string')
    : []
  const interactions: InteractionRow[] = Array.isArray(item.interactions)
    ? (item.interactions as InteractionRow[])
    : []

  const setInteractions = (rows: InteractionRow[]) =>
    patch({ interactions: rows } as Partial<PoolItem>)

  return (
    <div className="properties-panel">
      <div className="panel-header-row">
        <h3>Slot réel</h3>
        <button
          className="icon-button danger"
          title="Supprimer ce slot"
          onClick={() => deletePoolItem(selectedPoolItemId)}
        >
          🗑
        </button>
      </div>

      {itemBlueprint && (
        <SchemaGroup kind="object" className="pool-complete-fields" label="Champs Typewriter complets">
          <p className="panel-info">Tous les champs de GuiItemData et de l'extension sont conservés et éditables ici.</p>
          <BlueprintField
            name="item"
            blueprint={itemBlueprint}
            value={item}
            onChange={(next) => {
              if (next && typeof next === 'object' && !Array.isArray(next)) patch(next as Partial<PoolItem>)
            }}
            depth={0}
            hiddenFields={new Set(['editorId'])}
          />
        </SchemaGroup>
      )}

      {/* ── Position & répétition ─────────────────────────────────────── */}
      <div className="section-title">Position</div>
      <div className="prop-grid">
        <NumberField label="X" value={item.x ?? 0} min={0} max={8} onChange={(x) => patch({ x })} />
        <NumberField label="Y" value={item.y ?? 0} min={0} onChange={(y) => patch({ y })} />
      </div>
      <div className="section-title">Répétition</div>
      <div className="prop-grid">
        <label className="prop-field">
          Direction
          <select
            value={item.direction ?? ''}
            onChange={(e) =>
              patch({
                direction: (e.target.value || undefined) as PoolItem['direction'],
              })
            }
          >
            <option value="">Aucune</option>
            <option value="right">Droite</option>
            <option value="left">Gauche</option>
            <option value="down">Bas</option>
            <option value="up">Haut</option>
          </select>
        </label>
        {item.direction && (
          <>
            <NumberField label="Nombre" value={item.count ?? 1} min={1} onChange={(count) => patch({ count })} />
            <NumberField label="Écart" value={item.gap ?? 1} min={1} onChange={(gap) => patch({ gap })} />
            <NumberField label="Rangées" value={item.repeatY ?? 1} min={1} onChange={(repeatY) => patch({ repeatY })} />
          </>
        )}
      </div>

      {/* ── Apparence ─────────────────────────────────────────────────── */}
      <div className="section-title">Apparence</div>
      <label className="prop-field">
        Nom affiché (MiniMessage)
        <input
          type="text"
          value={typeof item.displayName === 'string' ? item.displayName : ''}
          placeholder={typeof item.displayName === 'object' && item.displayName ? '(valeur dynamique)' : ''}
          onChange={(e) => patch({ displayName: e.target.value || undefined } as Partial<PoolItem>)}
        />
        <FieldIssues issues={textIssues(typeof item.displayName === 'string' ? item.displayName : undefined)} />
      </label>
      <label className="prop-field">
        Lore (une ligne par entrée, MiniMessage)
        <textarea
          rows={3}
          value={lore.every((line) => typeof line === 'string') ? (lore as string[]).join('\n') : ''}
          placeholder={lore.some((line) => typeof line !== 'string') ? '(lignes dynamiques — édition via Typewriter)' : ''}
          onChange={(e) =>
            patch({
              lore: e.target.value ? e.target.value.split('\n') : [],
            } as Partial<PoolItem>)
          }
        />
        <FieldIssues issues={lore.flatMap((line) => (typeof line === 'string' ? textIssues(line) : []))} />
      </label>

      {/* ── Bouton d'extension ────────────────────────────────────────── */}
      <div className="section-title">Bouton d'extension</div>
      {buttonTypes.length === 0 ? (
        <p className="panel-info">
          Aucune extension à boutons ne s'applique à ce type de menu.
        </p>
      ) : (
        <>
          <label className="prop-field">
            Type de bouton
            <select
              value={selectionOptionValue(selection)}
              onChange={(e) => {
                const next = applyOptionValue(e.target.value, {
                  buttonType: item.buttonType,
                  buttonPrefix: item.buttonPrefix ?? undefined,
                })
                if (next) patch(next)
              }}
            >
              <option value="">Aucun (slot statique)</option>
              {buttonTypes.map((contribution) => (
                <optgroup
                  key={contribution.extensionId}
                  label={`${contribution.displayName} (${contribution.prefix})`}
                >
                  {contribution.types.map((type) => (
                    <option key={type.id} value={optionValue(contribution.prefix, type.id)}>
                      {type.label}
                      {type.repeatable ? ' ⟳' : ''}
                      {type.parameterized ? ' :…' : ''}
                      {type.indexed ? ' #' : ''}
                    </option>
                  ))}
                  {contribution.freeForm && (
                    <option value={optionValue(contribution.prefix, FREE_ID)}>Id libre…</option>
                  )}
                </optgroup>
              ))}
              {selection.mode === 'unregistered' && (
                <option value={UNREGISTERED_OPTION}>{item.buttonType} (hors registre)</option>
              )}
            </select>
          </label>
          {selectedTypeInfo?.type.description && (
            <p className="panel-info">{selectedTypeInfo.type.description}</p>
          )}
          {selectedTypeInfo?.type.parameterized && (
            <label className="prop-field">
              Paramètre ({buttonBase}:…)
              <input
                type="text"
                value={buttonParam}
                onChange={(e) => setButtonParts({ param: e.target.value })}
              />
            </label>
          )}
          {selectedTypeInfo?.type.indexed && (
            <label className="prop-field">
              Index ({buttonBase}#…)
              <input
                type="number"
                min={0}
                value={buttonIndex ?? ''}
                placeholder="aucun"
                onChange={(e) => {
                  const raw = e.target.value
                  if (raw === '') return setButtonParts({ index: null })
                  const next = Number(raw)
                  if (Number.isInteger(next) && next >= 0) setButtonParts({ index: next })
                }}
              />
              <button
                type="button"
                className="icon-button"
                title="Premier index que la série n'utilise pas encore dans ce menu"
                onClick={() =>
                  setButtonParts({
                    index: nextFreeSeriesIndex(doc.pool, item.buttonPrefix ?? undefined, parsed, item.editorId),
                  })
                }
              >
                # suivant libre
              </button>
              <span className="field-hint">
                Position de ce slot dans la série (0 = premier). Chaque slot de la liste
                doit porter un index différent.
              </span>
            </label>
          )}
          {selection.mode === 'free' && (
            <label className="prop-field">
              Id libre ({selection.contribution.prefix})
              <input
                type="text"
                value={item.buttonType ?? ''}
                onChange={(e) => patch({ buttonType: e.target.value || undefined })}
              />
              <span className="field-hint">
                {selection.contribution.displayName} accepte tout id défini par sa configuration.
              </span>
            </label>
          )}
        </>
      )}

      {/* ── Comportement ──────────────────────────────────────────────── */}
      <div className="section-title">Comportement</div>
      <div className="prop-grid">
        <label className="prop-check">
          <input
            type="checkbox"
            checked={Boolean(item.allowPickup)}
            onChange={(e) => patch({ allowPickup: e.target.checked } as Partial<PoolItem>)}
          />
          Ramassable
        </label>
        <label className="prop-check">
          <input
            type="checkbox"
            checked={Boolean(item.isGhost)}
            onChange={(e) => patch({ isGhost: e.target.checked } as Partial<PoolItem>)}
          />
          Ghost (copie curseur)
        </label>
      </div>
      <NumberField
        label="Cooldown (ticks)"
        value={typeof item.cooldownTicks === 'number' ? item.cooldownTicks : 0}
        min={0}
        onChange={(cooldownTicks) => patch({ cooldownTicks } as Partial<PoolItem>)}
      />
      <PermissionInput
        label="Permission pour voir"
        value={item.viewPermission ?? ''}
        onChange={(viewPermission) => patch({ viewPermission })}
      />
      <PermissionInput
        label="Permission pour cliquer"
        value={item.clickPermission ?? ''}
        onChange={(clickPermission) => patch({ clickPermission })}
      />

      {/* ── Triggers ──────────────────────────────────────────────────── */}
      <EntryRefPicker
        label="Triggers au clic"
        value={triggers}
        onChange={(ids) => patch({ triggers: ids } as Partial<PoolItem>)}
      />

      {/* ── Interactions ──────────────────────────────────────────────── */}
      <div className="section-title">
        Interactions
        <button
          className="icon-button small"
          title="Ajouter une interaction"
          onClick={() =>
            setInteractions([...interactions, { type: 'LEFT_CLICK', commands: [] }])
          }
        >
          +
        </button>
      </div>
      {interactions.length === 0 && (
        <p className="panel-info">
          Aucune interaction — les triggers/criteria de l'entry restent éditables dans le panel
          Typewriter.
        </p>
      )}
      {interactions.map((interaction, index) => {
        const commands = Array.isArray(interaction.commands) ? interaction.commands : []
        const commandsText = commands.every((command) => typeof command === 'string')
          ? (commands as string[]).join('\n')
          : ''
        const updateRow = (partial: Partial<InteractionRow>) => {
          const rows = [...interactions]
          rows[index] = { ...interaction, ...partial }
          setInteractions(rows)
        }
        return (
          <div key={index} className="interaction-row">
            <div className="interaction-row-head">
              <select
                value={typeof interaction.type === 'string' ? interaction.type : 'LEFT_CLICK'}
                onChange={(e) => updateRow({ type: e.target.value })}
              >
                {INTERACTION_TYPES.map((type) => (
                  <option key={type} value={type}>
                    {type}
                  </option>
                ))}
              </select>
              <button
                className="icon-button danger small"
                title="Supprimer l'interaction"
                onClick={() => setInteractions(interactions.filter((_, i) => i !== index))}
              >
                ✕
              </button>
            </div>
            <textarea
              rows={2}
              placeholder="Commandes (une par ligne — gui:close, gui:back, gui:state <id>…)"
              value={commandsText}
              onChange={(e) =>
                updateRow({ commands: e.target.value ? e.target.value.split('\n') : [] })
              }
              // Une ligne vide est une commande vide, que le serveur refuse : on la retire en quittant
              // le champ, pas pendant la frappe (la touche Entrée doit pouvoir ouvrir la ligne suivante).
              onBlur={() => {
                const kept = commands.filter((command) => typeof command !== 'string' || commandIssue(command) === null)
                if (kept.length !== commands.length) updateRow({ commands: kept })
              }}
            />
            <label className="prop-field">
              Transition d’état après clic
              <select
                value={stateTransition(commands)}
                onChange={(e) => {
                  const nextCommands = commands.filter((command): command is string =>
                    typeof command === 'string' && !/^gui:state(?:\s+.*)?$/.test(command.trim()),
                  )
                  if (e.target.value) nextCommands.push(`gui:state ${e.target.value}`)
                  updateRow({ commands: nextCommands })
                }}
              >
                <option value="">Aucune (état par conditions)</option>
                {Object.values(doc.states).map((state) => (
                  <option key={state.id} value={state.id}>{state.name}</option>
                ))}
              </select>
              <span className="field-hint">La commande runtime `gui:state` force l’état et déclenche immédiatement le repaint.</span>
            </label>
            <div className="prop-grid">
              <label className="prop-check">
                <input
                  type="checkbox"
                  checked={Boolean(interaction.closeMenu)}
                  onChange={(e) => updateRow({ closeMenu: e.target.checked })}
                />
                Fermer le menu
              </label>
              <label className="prop-check">
                <input
                  type="checkbox"
                  checked={Boolean(interaction.executeReturn)}
                  onChange={(e) => updateRow({ executeReturn: e.target.checked })}
                />
                Retour (gui:back)
              </label>
            </div>
          </div>
        )
      })}
    </div>
  )
}

function stateTransition(commands: unknown[]): string {
  const command = commands.find((value): value is string => typeof value === 'string' && /^gui:state(?:\s+.*)?$/.test(value.trim()))
  return command?.trim().slice('gui:state'.length).trim() ?? ''
}

interface NumberFieldProps {
  label: string
  value: number
  min?: number
  max?: number
  onChange: (value: number) => void
}

function NumberField({ label, value, min, max, onChange }: NumberFieldProps) {
  return (
    <label className="prop-field">
      {label}
      <input
        type="number"
        value={value}
        min={min}
        max={max}
        onChange={(e) => {
          const parsed = Number(e.target.value)
          if (!Number.isNaN(parsed)) onChange(parsed)
        }}
      />
    </label>
  )
}

function findItemBlueprint(raw: unknown, layoutCase: string, field: string): Blueprint | null {
  if (!isRecord(raw) || raw.kind !== 'object' || !isRecord(raw.fields)) return null
  const layoutPool = raw.fields.layoutPool
  if (!isRecord(layoutPool) || layoutPool.kind !== 'list' || !isRecord(layoutPool.type)) return null
  const union = layoutPool.type
  if (union.kind !== 'algebraic' || !isRecord(union.cases)) return null
  const layoutBlueprint = union.cases[layoutCase]
  if (!isRecord(layoutBlueprint) || layoutBlueprint.kind !== 'object' || !isRecord(layoutBlueprint.fields)) return null
  const childList = layoutBlueprint.fields[field]
  if (!isRecord(childList) || childList.kind !== 'list') return null
  return isRecord(childList.type) && typeof childList.type.kind === 'string' ? childList.type : null
}

function isRecord(value: unknown): value is Record<string, any> {
  return typeof value === 'object' && value !== null && !Array.isArray(value)
}
