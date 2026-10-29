import { useState } from 'react'
import { POOL_CASES, type PoolCase, type PoolElement } from '../model/pool'
import { firstFreeCell, layoutIdTaken } from '../model/poolOps'
import { ui } from '../net/text'
import { useActiveDoc, useEditorStore } from '../state/editorStore'
import { BlueprintField, type Blueprint } from './EntryFieldsPanel'
import { SchemaGroup } from './SchemaGroup'

/**
 * The "Layouts" branch of the unified model: lists the REAL runtime layouts
 * of the layoutPool, lets you create/rename/delete them, pick the main
 * layout, edit per-case properties and drive the pagination/scroll previews.
 */

const CASE_LABELS_FR: Record<PoolCase, string> = {
  simple: 'Simple',
  flex: 'Flex',
  paginated: 'Paginé',
  scrollable: 'Défilant',
  frame: 'Cadres',
  composite: 'Composite',
  book: 'Livre',
  merchant: 'Marchand',
  storage: 'Stockage',
  leaderboard: 'Classement',
}

const CASE_LABELS_EN: Record<PoolCase, string> = {
  simple: 'Simple',
  flex: 'Flex',
  paginated: 'Paginated',
  scrollable: 'Scrollable',
  frame: 'Frames',
  composite: 'Composite',
  book: 'Book',
  merchant: 'Merchant',
  storage: 'Storage',
  leaderboard: 'Leaderboard',
}

/** Title of the group that lists every Typewriter field of a layout. */
const fullFieldsTitle = () => ui('Champs Typewriter complets', 'All Typewriter fields')

const caseLabel = (poolCase: PoolCase): string => ui(CASE_LABELS_FR[poolCase], CASE_LABELS_EN[poolCase])

const CASE_ICONS: Record<PoolCase, string> = {
  simple: '▦',
  flex: '⬌',
  paginated: '📄',
  scrollable: '↕',
  frame: '🗔',
  composite: '≣',
  book: '📖',
  merchant: '🛒',
  storage: '📦',
  leaderboard: '🏆',
}

export function LayoutsPanel() {
  const doc = useActiveDoc()
  const selectedLayoutId = useEditorStore((s) => s.selectedLayoutId)
  const selectLayout = useEditorStore((s) => s.selectLayout)
  const addPoolLayout = useEditorStore((s) => s.addPoolLayout)
  const deletePoolLayout = useEditorStore((s) => s.deletePoolLayout)
  const renamePoolLayout = useEditorStore((s) => s.renamePoolLayout)
  const setMainLayout = useEditorStore((s) => s.setMainLayout)
  const patchPoolLayout = useEditorStore((s) => s.patchPoolLayout)
  const addPoolItem = useEditorStore((s) => s.addPoolItem)
  const createScrollableList = useEditorStore((s) => s.createScrollableList)
  const createPaginatedList = useEditorStore((s) => s.createPaginatedList)
  const [wizardNotice, setWizardNotice] = useState<string | null>(null)
  const pagePreview = useEditorStore((s) => s.poolPagePreview)
  const setPoolPagePreview = useEditorStore((s) => s.setPoolPagePreview)
  const scrollPreview = useEditorStore((s) => s.poolScrollPreview)
  const setPoolScrollPreview = useEditorStore((s) => s.setPoolScrollPreview)
  const entrySchema = useEditorStore((s) => s.entrySchema)

  const [newCase, setNewCase] = useState<PoolCase>('simple')
  const [newId, setNewId] = useState('')

  if (!doc) return <p className="panel-info">{ui('Sélectionnez un menu.', 'Select a menu.')}</p>

  const selected = selectedLayoutId
    ? (doc.pool.find((element) => element.value.editorId === selectedLayoutId) ?? null)
    : null

  const trimmedNewId = newId.trim()
  // Two layouts sharing a functional id make every reference to it ambiguous,
  // so creation is refused rather than corrected afterwards.
  const idTaken = layoutIdTaken(doc.pool, trimmedNewId)

  return (
    <div className="properties-panel">
      <div className="section-title">{ui('Layouts du menu', 'Menu layouts')}</div>
      <ul className="layout-list">
        {doc.pool.map((element) => {
          const id = element.value.id ?? ''
          const isMain = id !== '' && id === doc.mainLayoutId
          return (
            <li
              key={element.value.editorId ?? id}
              className={`layout-row${element.value.editorId === selectedLayoutId ? ' selected' : ''}`}
              onClick={() => selectLayout(element.value.editorId ?? null)}
            >
              <span className="layout-icon" title={caseLabel(element.case)}>
                {CASE_ICONS[element.case]}
              </span>
              <span className="layout-name">{id || ui('(sans id)', '(no id)')}</span>
              {isMain && <span className="layout-main-badge" title={ui('Layout principal', 'Main layout')}>★</span>}
            </li>
          )
        })}
        {doc.pool.length === 0 && (
          <li className="panel-info">{ui('Aucun layout — créez-en un ci-dessous.', 'No layout — create one below.')}</li>
        )}
      </ul>

      <div className="layout-add-row">
        <select value={newCase} onChange={(e) => setNewCase(e.target.value as PoolCase)}>
          {POOL_CASES.map((caseName) => (
            <option key={caseName} value={caseName}>
              {caseLabel(caseName)}
            </option>
          ))}
        </select>
        <input
          type="text"
          placeholder={ui('id du layout', 'layout id')}
          value={newId}
          onChange={(e) => setNewId(e.target.value)}
        />
        <button
          className="icon-button"
          disabled={!trimmedNewId || idTaken}
          title={idTaken
            ? ui(`L'id « ${trimmedNewId} » est déjà pris`, `The id “${trimmedNewId}” is already taken`)
            : ui('Créer le layout', 'Create the layout')}
          onClick={() => {
            addPoolLayout(newCase, trimmedNewId)
            setNewId('')
          }}
        >
          +
        </button>
      </div>
      {idTaken && (
        <p className="panel-error">
          {ui(
            `Un layout porte déjà l'id « ${trimmedNewId} » — les références du pool s'y perdraient.`,
            `A layout already has the id “${trimmedNewId}” — pool references would get lost.`,
          )}
        </p>
      )}

      <div className="layout-add-row">
        <button
          className="save-button"
          title={ui(
            'Cellules + conteneur défilant reliés, flèche de défilement posée (colonne 9), liste placée à l\'écran',
            'Linked cells + scrolling container, scroll arrow in place (column 9), list placed on screen',
          )}
          onClick={() => {
            setWizardNotice(createScrollableList(trimmedNewId || ui('liste', 'list'), 12))
            setNewId('')
          }}
        >
          {ui('↕ Créer une liste défilante', '↕ Create a scrolling list')}
        </button>
        <button
          className="save-button"
          title={ui(
            'Liste paginée sur 5 rangées, boutons précédent / suivant sur la 6e, placée à l\'écran',
            'Paginated list on 5 rows, previous / next buttons on the 6th, placed on screen',
          )}
          onClick={() => {
            setWizardNotice(createPaginatedList(trimmedNewId || 'pages', 5))
            setNewId('')
          }}
        >
          {ui('⇆ Créer une liste paginée', '⇆ Create a paginated list')}
        </button>
      </div>
      {wizardNotice && <p className="panel-info">{wizardNotice}</p>}

      {selected && (
          <LayoutProperties
            layout={selected}
            pool={doc.pool}
            layoutBlueprint={findLayoutBlueprint(entrySchema?.dataBlueprint, selected.case)}
          isMain={selected.value.id === doc.mainLayoutId && Boolean(selected.value.id)}
          onRename={(next) => renamePoolLayout(selected.value.id ?? '', next)}
          onDelete={() => deletePoolLayout(selected.value.editorId ?? '')}
          onSetMain={() => setMainLayout(selected.value.id ?? null)}
          onPatch={(patch) => patchPoolLayout(selected.value.editorId ?? '', patch)}
          onAddItem={() => {
            const cell = firstFreeCell(selected)
            addPoolItem(selected.value.editorId ?? '', cell.x, cell.y)
          }}
          pagePreview={pagePreview[selected.value.id ?? ''] ?? 0}
          onPagePreview={(page) => setPoolPagePreview(selected.value.id ?? '', page)}
          scrollPreview={scrollPreview[selected.value.id ?? ''] ?? { x: 0, y: 0 }}
          onScrollPreview={(x, y) => setPoolScrollPreview(selected.value.id ?? '', x, y)}
        />
      )}
    </div>
  )
}

interface LayoutPropertiesProps {
  layout: PoolElement
  pool: PoolElement[]
  layoutBlueprint: Blueprint | null
  isMain: boolean
  onRename: (newId: string) => void
  onDelete: () => void
  onSetMain: () => void
  onPatch: (patch: Record<string, unknown>) => void
  onAddItem: () => void
  pagePreview: number
  onPagePreview: (page: number) => void
  scrollPreview: { x: number; y: number }
  onScrollPreview: (x: number, y: number) => void
}

function LayoutProperties({
  layout,
  pool,
  layoutBlueprint,
  isMain,
  onRename,
  onDelete,
  onSetMain,
  onPatch,
  onAddItem,
  pagePreview,
  onPagePreview,
  scrollPreview,
  onScrollPreview,
}: LayoutPropertiesProps) {
  const value = layout.value
  const otherLayoutIds = pool
    .map((element) => element.value.id)
    .filter((id): id is string => typeof id === 'string' && id !== '' && id !== value.id)

  return (
    <>
      <div className="section-title">
        {caseLabel(layout.case)} — {ui('propriétés', 'properties')}
        <button className="icon-button danger small" title={ui('Supprimer le layout', 'Delete the layout')} onClick={onDelete}>
          🗑
        </button>
      </div>

      <label className="prop-field">
        {ui('Id fonctionnel', 'Functional id')}
        <input
          type="text"
          defaultValue={value.id ?? ''}
          key={value.editorId}
          onBlur={(e) => {
            const next = e.target.value.trim()
            if (next && next !== value.id) onRename(next)
          }}
        />
      </label>

      {!isMain && (
        <button className="save-button" onClick={onSetMain} disabled={!value.id}>
          {ui('★ Définir comme layout principal', '★ Set as main layout')}
        </button>
      )}

      {layoutBlueprint && (
        <SchemaGroup kind="object" className="pool-complete-fields" label={fullFieldsTitle()}>
          <p className="panel-info">
            {ui(
              'Toutes les propriétés de cette variante sont éditables ici. Les slots sont inspectés dans leur panneau dédié lorsqu’ils sont sélectionnés.',
              'Every property of this variant can be edited here. Slots are inspected in their own panel once selected.',
            )}
          </p>
          <BlueprintField
            name="layout"
            blueprint={layoutBlueprint}
            value={value}
            onChange={(next) => {
              if (next && typeof next === 'object' && !Array.isArray(next)) onPatch(next as Record<string, unknown>)
            }}
            depth={0}
            hiddenFields={layout.case === 'simple' || layout.case === 'flex' || layout.case === 'paginated'
              ? new Set(['id', 'editorId', 'items'])
              : new Set(['id', 'editorId'])}
          />
        </SchemaGroup>
      )}

      {/* Paginated layouts read `items` too (LayoutParser slices them into pages),
          so leaving them out made a paginated list impossible to fill here. */}
      {(layout.case === 'simple' || layout.case === 'flex' || layout.case === 'paginated') && (
        <button className="save-button" onClick={onAddItem}>
          {ui('+ Ajouter un slot', '+ Add a slot')}
        </button>
      )}

      {layout.case === 'flex' && (
        <>
          <label className="prop-field">
            {ui('Justification', 'Justification')}
            <select
              value={typeof value.justifyContent === 'string' ? value.justifyContent : 'START'}
              onChange={(e) => onPatch({ justifyContent: e.target.value })}
            >
              {['START', 'CENTER', 'END', 'SPACE_BETWEEN', 'SPACE_AROUND'].map((option) => (
                <option key={option} value={option}>
                  {option}
                </option>
              ))}
            </select>
          </label>
          <label className="prop-field">
            {ui('Alignement', 'Alignment')}
            <select
              value={typeof value.alignItems === 'string' ? value.alignItems : 'START'}
              onChange={(e) => onPatch({ alignItems: e.target.value })}
            >
              {['START', 'CENTER', 'END'].map((option) => (
                <option key={option} value={option}>
                  {option}
                </option>
              ))}
            </select>
          </label>
          <label className="prop-check">
            <input
              type="checkbox"
              checked={value.wrap !== false}
              onChange={(e) => onPatch({ wrap: e.target.checked })}
            />
            {ui('Retour à la ligne (wrap)', 'Line wrap')}
          </label>
          <NumberProp
            label={ui('Hauteur virtuelle', 'Virtual height')}
            value={typeof value.virtualHeight === 'number' ? value.virtualHeight : 6}
            min={1}
            onChange={(virtualHeight) => onPatch({ virtualHeight })}
          />
        </>
      )}

      {layout.case === 'paginated' && (
        <>
          <NumberProp
            label={ui('Items par page', 'Items per page')}
            value={typeof value.itemsPerPage === 'number' ? value.itemsPerPage : 45}
            min={1}
            onChange={(itemsPerPage) => onPatch({ itemsPerPage })}
          />
          <label className="prop-field">
            {ui(
              'Slots physiques (indices, séparés par des virgules — vide = tout l\'inventaire)',
              'Physical slots (indices, comma-separated — empty = the whole inventory)',
            )}
            <input
              type="text"
              value={Array.isArray(value.slots) ? (value.slots as number[]).join(',') : ''}
              onChange={(e) =>
                onPatch({
                  slots: e.target.value
                    ? e.target.value
                        .split(',')
                        .map((part) => Number(part.trim()))
                        .filter((part) => Number.isInteger(part) && part >= 0)
                    : [],
                })
              }
            />
          </label>
          <div className="preview-nav">
            {ui('Aperçu page :', 'Page preview:')}
            <button className="icon-button small" onClick={() => onPagePreview(pagePreview - 1)}>
              ◀
            </button>
            <span>{pagePreview + 1}</span>
            <button className="icon-button small" onClick={() => onPagePreview(pagePreview + 1)}>
              ▶
            </button>
          </div>
        </>
      )}

      {layout.case === 'scrollable' && (
        <>
          <label className="prop-field">
            {ui('Layout interne', 'Inner layout')}
            <select
              value={typeof value.innerId === 'string' ? value.innerId : ''}
              onChange={(e) => onPatch({ innerId: e.target.value || null })}
            >
              <option value="">{ui('(aucun)', '(none)')}</option>
              {otherLayoutIds.map((id) => (
                <option key={id} value={id}>
                  {id}
                </option>
              ))}
            </select>
          </label>
          {!value.innerId && (
            <p className="panel-error">
              {ui(
                'Sans layout interne, ce conteneur défilant n\'affiche rien : choisissez le layout qui contient les cellules de la liste.',
                'Without an inner layout, this scrolling container shows nothing: choose the layout that holds the cells of the list.',
              )}
            </p>
          )}
          <div className="prop-grid">
            <NumberProp
              label={ui('Largeur virtuelle', 'Virtual width')}
              value={typeof value.virtualWidth === 'number' ? value.virtualWidth : 9}
              min={1}
              onChange={(virtualWidth) => onPatch({ virtualWidth })}
            />
            <NumberProp
              label={ui('Hauteur virtuelle', 'Virtual height')}
              value={typeof value.virtualHeight === 'number' ? value.virtualHeight : 6}
              min={1}
              onChange={(virtualHeight) => onPatch({ virtualHeight })}
            />
          </div>
          <div className="preview-nav">
            {ui('Aperçu scroll :', 'Scroll preview:')}
            <button
              className="icon-button small"
              onClick={() => onScrollPreview(scrollPreview.x, scrollPreview.y - 1)}
            >
              ▲
            </button>
            <button
              className="icon-button small"
              onClick={() => onScrollPreview(scrollPreview.x, scrollPreview.y + 1)}
            >
              ▼
            </button>
            <button
              className="icon-button small"
              onClick={() => onScrollPreview(scrollPreview.x - 1, scrollPreview.y)}
            >
              ◀
            </button>
            <button
              className="icon-button small"
              onClick={() => onScrollPreview(scrollPreview.x + 1, scrollPreview.y)}
            >
              ▶
            </button>
            <span>
              ({scrollPreview.x},{scrollPreview.y})
            </span>
          </div>
        </>
      )}

      {layout.case === 'composite' && (
        <CompositeChildren value={value} otherLayoutIds={otherLayoutIds} onPatch={onPatch} />
      )}

      {layout.case === 'frame' && (
        <FrameList value={value} otherLayoutIds={otherLayoutIds} onPatch={onPatch} />
      )}

      {(layout.case === 'storage' || layout.case === 'book' || layout.case === 'merchant') && (
        <p className="panel-info">
          {ui(
            `Les propriétés détaillées de ce type (${caseLabel(layout.case)}) sont éditables dans « Champs Typewriter complets » ci-dessus ; le canvas reflète les slots configurés.`,
            `The detailed properties of this type (${caseLabel(layout.case)}) can be edited in “${fullFieldsTitle()}” above; the canvas shows the configured slots.`,
          )}
        </p>
      )}
    </>
  )
}

function findLayoutBlueprint(raw: unknown, layoutCase: PoolCase): Blueprint | null {
  if (!isRecord(raw) || raw.kind !== 'object' || !isRecord(raw.fields)) return null
  const layoutPool = raw.fields.layoutPool
  if (!isRecord(layoutPool) || layoutPool.kind !== 'list' || !isRecord(layoutPool.type)) return null
  const union = layoutPool.type
  if (union.kind !== 'algebraic' || !isRecord(union.cases)) return null
  const candidate = union.cases[layoutCase]
  return isRecord(candidate) && candidate.kind === 'object' ? candidate : null
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value)
}

interface CompositeChildrenProps {
  value: PoolElement['value']
  otherLayoutIds: string[]
  onPatch: (patch: Record<string, unknown>) => void
}

function CompositeChildren({ value, otherLayoutIds, onPatch }: CompositeChildrenProps) {
  const children = Array.isArray(value.children)
    ? (value.children as unknown[]).filter((child): child is string => typeof child === 'string')
    : []
  const move = (index: number, delta: number) => {
    const target = index + delta
    if (target < 0 || target >= children.length) return
    const next = [...children]
    ;[next[index], next[target]] = [next[target], next[index]]
    onPatch({ children: next })
  }
  return (
    <>
      <div className="section-title">{ui('Enfants (ordre d\'empilement)', 'Children (stacking order)')}</div>
      {children.map((childId, index) => (
        <div key={`${childId}-${index}`} className="composite-child-row">
          <span>{childId}</span>
          <span>
            <button className="icon-button small" onClick={() => move(index, -1)}>↑</button>
            <button className="icon-button small" onClick={() => move(index, 1)}>↓</button>
            <button
              className="icon-button danger small"
              onClick={() => onPatch({ children: children.filter((_, i) => i !== index) })}
            >
              ✕
            </button>
          </span>
        </div>
      ))}
      <select
        value=""
        onChange={(e) => {
          if (e.target.value) onPatch({ children: [...children, e.target.value] })
        }}
      >
        <option value="">{ui('+ Ajouter un enfant…', '+ Add a child…')}</option>
        {otherLayoutIds
          .filter((id) => !children.includes(id))
          .map((id) => (
            <option key={id} value={id}>
              {id}
            </option>
          ))}
      </select>
    </>
  )
}

interface FrameListProps {
  value: PoolElement['value']
  otherLayoutIds: string[]
  onPatch: (patch: Record<string, unknown>) => void
}

function FrameList({ value, otherLayoutIds, onPatch }: FrameListProps) {
  const frames = Array.isArray(value.frames)
    ? (value.frames as Array<Record<string, unknown>>)
    : []
  const updateFrame = (index: number, patch: Record<string, unknown>) => {
    const next = [...frames]
    next[index] = { ...frames[index], ...patch }
    onPatch({ frames: next })
  }
  return (
    <>
      <div className="section-title">
        {ui('Cadres', 'Frames')}
        <button
          className="icon-button small"
          onClick={() =>
            onPatch({
              frames: [
                ...frames,
                { id: `frame_${frames.length + 1}`, x: 0, y: 0, width: 9, height: 1, editorId: crypto.randomUUID() },
              ],
            })
          }
        >
          +
        </button>
      </div>
      {frames.map((frame, index) => (
        <div key={(frame.editorId as string) ?? index} className="frame-row">
          <div className="prop-grid">
            <NumberProp label="X" value={num(frame.x, 0)} min={0} max={8} onChange={(x) => updateFrame(index, { x })} />
            <NumberProp label="Y" value={num(frame.y, 0)} min={0} onChange={(y) => updateFrame(index, { y })} />
            <NumberProp label="L" value={num(frame.width, 9)} min={1} max={9} onChange={(width) => updateFrame(index, { width })} />
            <NumberProp label="H" value={num(frame.height, 1)} min={1} onChange={(height) => updateFrame(index, { height })} />
          </div>
          <select
            value={typeof frame.layoutId === 'string' ? frame.layoutId : ''}
            onChange={(e) => updateFrame(index, { layoutId: e.target.value || null })}
          >
            <option value="">{ui('(layout du cadre…)', '(layout of the frame…)')}</option>
            {otherLayoutIds.map((id) => (
              <option key={id} value={id}>
                {id}
              </option>
            ))}
          </select>
          <button
            className="icon-button danger small"
            onClick={() => onPatch({ frames: frames.filter((_, i) => i !== index) })}
          >
            ✕
          </button>
        </div>
      ))}
    </>
  )
}

function num(value: unknown, fallback: number): number {
  return typeof value === 'number' ? value : fallback
}

interface NumberPropProps {
  label: string
  value: number
  min?: number
  max?: number
  onChange: (value: number) => void
}

function NumberProp({ label, value, min, max, onChange }: NumberPropProps) {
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
