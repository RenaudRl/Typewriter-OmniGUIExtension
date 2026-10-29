import { textIssues, titlePlaceholderIssue } from '../model/inputRules'
import { FieldIssues } from './FieldIssues'
import { vocabularyNotice } from '../model/vocabularyStatus'
import { useMemo } from 'react'
import { SchemaGroup } from './SchemaGroup'
import { EntryRefPicker } from './EntryRefPicker'
import { PermissionInput } from './PermissionInput'
import { ItemPickerField } from './ItemPickerField'
import { isHiddenCase, isItemVarShape } from '../model/itemChoice'
import { useActiveDoc, useEditorStore } from '../state/editorStore'
import { useActiveView } from '../render/useActiveView'
import { frameIds, type PoolElement } from '../model/pool'

export type Blueprint = Record<string, unknown>

const HIDDEN_FIELDS = new Set([
  'id', 'name', 'type', 'containerType', '_visual_layers', 'layoutPool',
  'mainLayoutId', 'guiType', 'size', 'autoRefreshTicks', 'baseMenuId',
  'extendToPlayerInventory',
])

/** Schema-driven editor for Typewriter fields outside the canvas inspectors. */
export function EntryFieldsPanel() {
  const doc = useActiveDoc()
  const schema = useEditorStore((state) => state.entrySchema)
  const patchRawEntryField = useEditorStore((state) => state.patchRawEntryField)

  const fields = useMemo(() => {
    const blueprint = schema?.dataBlueprint
    if (!isBlueprint(blueprint) || blueprint.kind !== 'object') return []
    const rawFields = blueprint.fields
    if (!isRecord(rawFields)) return []
    return Object.entries(rawFields).filter(([name]) => !HIDDEN_FIELDS.has(name))
  }, [schema])

  if (!doc) return null
  if (!schema) {
    return (
      <div className="properties-panel">
        <div className="panel-header"><h2>Champs Typewriter</h2></div>
        <p className="panel-info">Le schéma de cette entrée n’est pas disponible.</p>
        <p className="panel-info">Les données restent conservées ; la publication est bloquée si un schéma requis manque.</p>
      </div>
    )
  }

  return (
    <div className="properties-panel">
      <div className="panel-header"><h2>Champs — {schema.extension || schema.name || schema.id}</h2></div>
      <p className="panel-info">Contrat généré par Typewriter · {schema.id}</p>
      {fields.length === 0 && <p className="panel-info">Aucun champ complémentaire pour cette entrée.</p>}
      {fields.map(([name, blueprint]) => (
        <BlueprintField
          key={name}
          name={name}
          blueprint={asBlueprint(blueprint)}
          value={doc.rawEntry[name]}
          onChange={(value) => patchRawEntryField(name, value)}
          depth={0}
        />
      ))}
    </div>
  )
}

export function BlueprintField({
  name, blueprint, value, onChange, depth, hiddenFields, labelOverride, plainItem = false,
}: {
  name: string
  blueprint: Blueprint
  value: unknown
  onChange: (value: unknown | undefined) => void
  depth: number
  hiddenFields?: Set<string>
  /**
   * Intitulé à afficher quand il diffère du nom de champ — les éléments d'une liste sont numérotés
   * alors que leur nom logique doit rester celui de la liste, qui seul dit ce qu'ils désignent.
   */
  labelOverride?: string
  /** Éditeur générique d'un `Var<Item>`, sans le sélecteur : c'est le mode avancé de celui-ci. */
  plainItem?: boolean
}) {
  const kind = typeof blueprint.kind === 'string' ? blueprint.kind : 'custom'
  const label = labelOverride ?? humanize(name)
  const help = findHelp(blueprint)

  // Typewriter's Ref<T> is serialized as the referenced entry id. Reuse the
  // same searchable picker as the dedicated criteria/trigger panels so an
  // extension field never requires typing opaque ids or opening JSON.
  if (kind === 'custom' && editorOf(blueprint) === 'ref') {
    const selected = typeof value === 'string' && value.length > 0 ? [value] : []
    return (
      <div className="schema-ref">
        {help && <p className="panel-info">{help}</p>}
        <EntryRefPicker
          label={label}
          value={selected}
          filterContains={entryFilter(blueprint)}
          onChange={(next) => onChange(next[0])}
        />
      </div>
    )
  }

  // Plusieurs champs du contrat des menus portent un type que le blueprint n'exprime pas : le
  // schéma les décrit comme des chaînes alors qu'ils désignent une permission, une vue, un layout
  // du pool, un monde, un matériau ou une courbe d'animation — tous des ensembles connus.
  if (kind === 'primitive' && blueprint.type === 'string') {
    if (name === 'material') {
      return (
        <VocabularyField
          label={label}
          help={help}
          list="materials"
          value={typeof value === 'string' ? value : ''}
          onChange={onChange}
        />
      )
    }
    if (name.endsWith('Permission')) {
      return (
        <PermissionField
          label={label}
          help={help}
          depth={depth}
          value={typeof value === 'string' ? value : ''}
          onChange={onChange}
        />
      )
    }
    // Les shapes `position` et `coordinate` déclarent leur monde en simple chaîne.
    if (name === 'world') {
      return (
        <VocabularyField
          label={label}
          help={help}
          list="worlds"
          value={typeof value === 'string' ? value : ''}
          onChange={onChange}
        />
      )
    }
    if (VIEW_ID_FIELDS.has(name)) {
      return (
        <ViewIdField
          label={label}
          help={help}
          value={typeof value === 'string' ? value : ''}
          onChange={onChange}
        />
      )
    }
    if (POOL_ID_FIELDS.has(name)) {
      return (
        <PoolIdField
          label={label}
          help={help}
          value={typeof value === 'string' ? value : ''}
          onChange={onChange}
        />
      )
    }
  }

  if (kind === 'custom') {
    const editor = editorOf(blueprint)
    if (editor !== null && editor in VOCABULARY_LIST_OF) {
      return (
        <VocabularyField
          label={label}
          help={help}
          list={VOCABULARY_LIST_OF[editor]}
          value={typeof value === 'string' ? value : ''}
          onChange={onChange}
        />
      )
    }
    const backed = isRecord(value) && value._kind === 'backed'
    if (editor === 'var' && !plainItem && !backed && isItemVarShape(blueprint.shape)) {
      return (
        <ItemPickerField
          label={label}
          help={help}
          value={value}
          onChange={onChange}
          advanced={(
            <BlueprintField
              name={name}
              blueprint={blueprint}
              value={value}
              onChange={onChange}
              depth={0}
              hiddenFields={hiddenFields}
              plainItem
            />
          )}
        />
      )
    }
    if (editor === 'var') {
      return (
        <VarField
          label={label}
          help={help}
          blueprint={blueprint}
          value={value}
          onChange={onChange}
          hiddenFields={hiddenFields}
          name={name}
        />
      )
    }
    if (editor === 'duration') {
      return <DurationField label={label} help={help} value={value} onChange={onChange} />
    }
    if (editor === 'color') {
      return <ColorField label={label} help={help} value={value} onChange={onChange} />
    }
    if (editor === 'soundId') {
      return <SoundIdField label={label} help={help} value={value} onChange={onChange} />
    }
    if (editor === 'soundSource') {
      return (
        <SoundSourceField
          label={label}
          help={help}
          depth={depth}
          value={value}
          onChange={onChange}
          hiddenFields={hiddenFields}
        />
      )
    }
  }

  if (kind === 'object') {
    const fields = isRecord(blueprint.fields) ? blueprint.fields : {}
    const objectValue = isRecord(value) ? value : {}
    return (
      <SchemaGroup kind="object" label={label}>
        {help && <p className="panel-info">{help}</p>}
        {Object.entries(fields).filter(([childName]) => depth !== 0 || !hiddenFields?.has(childName)).map(([childName, childBlueprint]) => (
          <BlueprintField
            key={childName}
            name={childName}
            blueprint={asBlueprint(childBlueprint)}
            value={objectValue[childName]}
            onChange={(childValue) => {
              const next = { ...objectValue }
              if (childValue === undefined) delete next[childName]
              else next[childName] = childValue
              onChange(next)
            }}
            depth={depth + 1}
            hiddenFields={hiddenFields}
          />
        ))}
      </SchemaGroup>
    )
  }

  if (kind === 'list') {
    const items = Array.isArray(value) ? value : []
    const itemBlueprint = asBlueprint(blueprint.type)
    return (
      <SchemaGroup kind="list" label={label}>
        {help && <p className="panel-info">{help}</p>}
        {items.map((item, index) => (
          <div className="schema-list-row" key={index}>
            <BlueprintField
              name={ELEMENT_FIELD_OF[name] ?? `${label} ${index + 1}`}
              labelOverride={`${label} ${index + 1}`}
              blueprint={itemBlueprint}
              value={item}
              onChange={(next) => {
                const updated = [...items]
                if (next === undefined) updated.splice(index, 1)
                else updated[index] = next
                onChange(updated)
              }}
              depth={depth + 1}
              hiddenFields={hiddenFields}
            />
            <button className="icon-button small danger" type="button" onClick={() => {
              const updated = [...items]
              updated.splice(index, 1)
              onChange(updated)
            }}>Supprimer</button>
          </div>
        ))}
        <button className="icon-button small" type="button" onClick={() => onChange([...items, defaultValue(itemBlueprint)])}>
          + Ajouter
        </button>
      </SchemaGroup>
    )
  }

  if (kind === 'map') {
    const entries = isRecord(value) ? Object.entries(value) : []
    const valueBlueprint = asBlueprint(blueprint.value)
    // Les deux moitiés d'une entrée de `frames` désignent des ensembles connus : un cadre du pool
    // résolu, et le layout qu'il reçoit. Les laisser en saisie libre revient à laisser écrire une
    // association que le moteur ignorera en silence.
    if (name === 'frames') return <ViewFramesField label={label} help={help} value={value} onChange={onChange} />
    return (
      <SchemaGroup kind="list" label={label}>
        {help && <p className="panel-info">{help}</p>}
        {entries.map(([key, entryValue]) => (
          <div className="schema-map-row" key={key}>
            <input
              value={key}
              aria-label={`Clé ${key}`}
              onChange={(event) => {
                const nextKey = event.target.value.trim()
                if (!nextKey || nextKey === key || nextKey in (isRecord(value) ? value : {})) return
                const updated = { ...(isRecord(value) ? value : {}) }
                delete updated[key]
                updated[nextKey] = entryValue
                onChange(updated)
              }}
            />
            <BlueprintField
              name={key}
              blueprint={valueBlueprint}
              value={entryValue}
              onChange={(next) => {
                const updated = { ...(isRecord(value) ? value : {}) }
                if (next === undefined) delete updated[key]
                else updated[key] = next
                onChange(updated)
              }}
              depth={depth + 1}
              hiddenFields={hiddenFields}
            />
            <button className="icon-button small danger" type="button" onClick={() => {
              const updated = { ...(isRecord(value) ? value : {}) }
              delete updated[key]
              onChange(updated)
            }}>Supprimer</button>
          </div>
        ))}
        <button className="icon-button small" type="button" onClick={() => {
          const updated = { ...(isRecord(value) ? value : {}) }
          const base = 'new_key'
          let key = base
          let index = 2
          while (key in updated) key = `${base}_${index++}`
          updated[key] = defaultValue(valueBlueprint)
          onChange(updated)
        }}>+ Ajouter</button>
      </SchemaGroup>
    )
  }

  if (kind === 'algebraic') {
    const cases = isRecord(blueprint.cases) ? blueprint.cases : {}
    const objectValue = isRecord(value) ? value : {}
    const selectedCase = typeof objectValue.case === 'string' ? objectValue.case : Object.keys(cases)[0] ?? ''
    const wrapped = 'value' in objectValue
    const caseValue = wrapped && isRecord(objectValue.value) ? objectValue.value : objectValue
    return (
      <SchemaGroup kind="object" label={label}>
        <label className="prop-field">
          <span className="prop-label">Type</span>
          <select
            value={selectedCase}
            onChange={(event) => {
              const nextCase = event.target.value
              onChange({ case: nextCase, value: defaultValue(asBlueprint(cases[nextCase])) })
            }}
          >
            {Object.keys(cases)
              .filter((caseName) => caseName === selectedCase || !isHiddenCase(caseName))
              .map((caseName) => <option key={caseName} value={caseName}>{humanize(caseName)}</option>)}
          </select>
        </label>
        <BlueprintField
          name={selectedCase}
          blueprint={asBlueprint(cases[selectedCase])}
          value={caseValue}
          onChange={(next) => onChange(wrapped
            ? { case: selectedCase, value: next }
            : { ...(isRecord(next) ? next : {}), case: selectedCase })}
          depth={depth + 1}
          hiddenFields={hiddenFields}
        />
      </SchemaGroup>
    )
  }

  if (kind === 'enum') {
    // Une valeur hors de l'enum reste visible, marquée : le moteur la signale au chargement (R5.3),
    // l'auteur doit la voir pour la remplacer.
    const values = Array.isArray(blueprint.values) ? blueprint.values.filter((item): item is string => typeof item === 'string') : []
    return (
      <ClosedChoiceField
        label={label}
        help={help}
        value={typeof value === 'string' ? value : ''}
        options={values}
        placeholder="— défaut —"
        onChange={onChange}
      />
    )
  }

  if (kind === 'primitive') return <PrimitiveField name={label} blueprint={blueprint} value={value} onChange={onChange} help={help} />

  const shape = isBlueprint(blueprint.shape) ? blueprint.shape : null
  if (shape) {
    const shapeFields = isRecord(shape.fields) ? shape.fields : null
    const valueMatchesShape = Boolean(
      isRecord(value) && (
        (shape.kind === 'algebraic' && typeof value.case === 'string') ||
        (shape.kind === 'object' && shapeFields && Object.keys(shapeFields).some((field) => field in value))
      ),
    )
    const wrapped = isRecord(value) && 'value' in value && !valueMatchesShape
    return (
      <BlueprintField
        name={label}
        blueprint={shape}
        value={wrapped ? value.value : value}
        onChange={(next) => onChange(wrapped ? { ...(value as Record<string, unknown>), value: next } : next)}
        depth={depth}
        hiddenFields={hiddenFields}
      />
    )
  }

  return (
    <label className="prop-field">
      <span className="prop-label">{label}</span>
      <input value={value == null ? '' : String(value)} onChange={(event) => onChange(event.target.value)} />
      <FieldIssues issues={[...textIssues(typeof value === 'string' ? value : undefined), name === 'title' ? titlePlaceholderIssue(typeof value === 'string' ? value : undefined) : null]} />
      {help && <small>{help}</small>}
    </label>
  )
}

function PrimitiveField({ name, blueprint, value, onChange, help }: {
  name: string
  blueprint: Blueprint
  value: unknown
  onChange: (value: unknown | undefined) => void
  help: string | null
}) {
  const type = blueprint.type
  if (type === 'boolean') {
    return <label className="prop-field">
      <span className="prop-label">{name}</span>
      <input type="checkbox" checked={value === true} onChange={(event) => onChange(event.target.checked)} />
      {help && <small>{help}</small>}
      {value !== undefined && <button className="icon-button small" type="button" onClick={() => onChange(undefined)}>Défaut</button>}
    </label>
  }
  if (type === 'integer' || type === 'double' || type === 'float' || type === 'number') {
    const min = modifierNumber(blueprint, 'min')
    const max = modifierNumber(blueprint, 'max')
    return <label className="prop-field">
      <span className="prop-label">{name}</span>
      <input
        type="number"
        step={type === 'integer' ? 1 : 'any'}
        min={min}
        max={max}
        value={typeof value === 'number' && Number.isFinite(value) ? value : ''}
        onChange={(event) => {
          const raw = event.target.value
          if (raw === '') {
            onChange(undefined)
            return
          }
          const parsed = Number(raw)
          if (!Number.isFinite(parsed)) return
          onChange(Math.min(max ?? parsed, Math.max(min ?? parsed, parsed)))
        }}
      />
      {help && <small>{help}</small>}
      {value !== undefined && <button className="icon-button small" type="button" onClick={() => onChange(undefined)}>Défaut</button>}
    </label>
  }
  return <label className="prop-field">
    <span className="prop-label">{name}</span>
    <textarea rows={2} value={typeof value === 'string' ? value : ''} onChange={(event) => onChange(event.target.value)} />
    <FieldIssues issues={[...textIssues(typeof value === 'string' ? value : undefined), name === 'title' ? titlePlaceholderIssue(typeof value === 'string' ? value : undefined) : null]} />
    {help && <small>{help}</small>}
    {value !== undefined && <button className="icon-button small" type="button" onClick={() => onChange(undefined)}>Défaut</button>}
  </label>
}

/**
 * Un `Var<T>` se sérialise de deux façons : la valeur brute pour une constante, ou
 * `{_kind:"backed", ref, data}` pour une valeur fournie par une entrée variable. L'éditeur n'exposait
 * que la première, donc un menu piloté par une variable n'était pas éditable sans passer par le JSON.
 *
 * Le champ garde le rendu direct de sa valeur — un titre reste un champ de texte — et n'ajoute qu'une
 * bascule. Le `data` d'une valeur adossée dépend de l'entrée variable choisie : il est conservé tel
 * quel pour ne pas rompre le round-trip, et n'est pas édité ici.
 */
function VarField({ label, help, blueprint, value, onChange, hiddenFields, name }: {
  label: string
  help: string | null
  blueprint: Blueprint
  value: unknown
  onChange: (value: unknown | undefined) => void
  hiddenFields?: Set<string>
  name: string
}) {
  const backed = isRecord(value) && value._kind === 'backed' ? value : null
  const shape = isBlueprint(blueprint.shape) ? blueprint.shape : { kind: 'custom' as const }

  if (backed) {
    return (
      <SchemaGroup kind="object" label={label}>
        {help && <p className="panel-info">{help}</p>}
        <EntryRefPicker
          label="Variable"
          value={typeof backed.ref === 'string' && backed.ref ? [backed.ref] : []}
          filterContains={['variable']}
          onChange={(next) => onChange({ ...backed, ref: next[0] ?? '' })}
        />
        <button
          className="icon-button small"
          type="button"
          onClick={() => onChange(defaultValue(shape))}
        >
          Revenir à une valeur fixe
        </button>
      </SchemaGroup>
    )
  }

  return (
    <div className="schema-var">
      <BlueprintField
        name={name}
        blueprint={shape}
        value={value}
        onChange={onChange}
        depth={0}
        hiddenFields={hiddenFields}
      />
      <button
        className="icon-button small"
        type="button"
        title="Faire fournir cette valeur par une entrée variable"
        onClick={() => onChange({ _kind: 'backed', ref: '', data: {} })}
      >
        ƒ Variable
      </button>
    </div>
  )
}

/** Partagé avec `PoolItemPanel`, où `viewPermission` et `clickPermission` étaient des `<input>` nus. */
const PermissionField = PermissionInput

/** Champs qui désignent une vue : elle se choisit, elle ne se tape pas. */
const VIEW_ID_FIELDS = new Set(['defaultViewId', 'parentId', 'view', 'viewId'])

/**
 * Nom logique à donner aux éléments d'une liste, quand la liste dit ce qu'ils désignent.
 *
 * Sans cette table, un élément hérite d'un nom numéroté (« Member List View Ids 1 ») et perd toute
 * chance d'être reconnu : les quatre listes de vues restaient en saisie libre.
 */
const ELEMENT_FIELD_OF: Record<string, string> = {
  memberListViewIds: 'viewId',
  joinListViewIds: 'viewId',
  friendListViewIds: 'viewId',
  requestListViewIds: 'viewId',
  children: 'layoutId',
}

/** Champs qui désignent un layout du pool — les mêmes que servent déjà les selects bespoke. */
const POOL_ID_FIELDS = new Set(['innerId', 'layoutId', 'subMenuLayoutId', 'mainLayoutId'])

/**
 * Un choix dans un ensemble fermé, la valeur inconnue restant lisible.
 *
 * Effacer une valeur hors liste la ferait disparaître sans que l'auteur la voie : elle est offerte
 * en option marquée, pour qu'il décide lui-même de la remplacer.
 */
function ClosedChoiceField({ label, help, value, options, placeholder, emptyHint, onChange }: {
  label: string
  help: string | null
  value: string
  options: string[]
  placeholder: string
  emptyHint?: string
  onChange: (value: unknown | undefined) => void
}) {
  const missing = value !== '' && !options.includes(value)
  return (
    <label className="prop-field">
      <span className="prop-label">{label}</span>
      <select
        value={value}
        disabled={options.length === 0}
        onChange={(event) => onChange(event.target.value || undefined)}
      >
        <option value="">{placeholder}</option>
        {missing && <option value={value}>{value} (inconnu du moteur)</option>}
        {options.map((option) => <option key={option} value={option}>{option}</option>)}
      </select>
      {options.length === 0 && emptyHint && <small>{emptyHint}</small>}
      {help && <small>{help}</small>}
    </label>
  )
}

/**
 * Les vues offertes sont les vues **fusionnées**, châssis hérité compris.
 *
 * Lire les seules `views` de l'entrée laissait le sélecteur vide sur les 24 menus qui héritent du
 * châssis global — et marquait « vue supprimée » une vue parfaitement vivante.
 */
function ViewIdField({ label, help, value, onChange }: {
  label: string
  help: string | null
  value: string
  onChange: (value: unknown | undefined) => void
}) {
  const doc = useActiveDoc()
  const { views } = useActiveView(doc)
  const ids = views.map((view) => view.id).filter((id) => id.length > 0)
  return (
    <ClosedChoiceField
      label={label}
      help={help}
      value={value}
      options={ids}
      placeholder="— première vue —"
      emptyHint="Ce menu n'a aucune vue déclarée, ni en propre ni par héritage."
      onChange={onChange}
    />
  )
}

/** Le pool résolu du menu ouvert : ses layouts propres et ceux du châssis dont il hérite. */
function useResolvedPool(): PoolElement[] {
  const doc = useActiveDoc()
  return [...(doc?.inheritedPool ?? []), ...(doc?.pool ?? [])]
}

/**
 * Les cadres qu'une vue remplit : à gauche un cadre du pool, à droite le layout qu'il reçoit.
 *
 * Une clé hors liste et une valeur hors liste restent offertes, marquées : les effacer ferait
 * disparaître une association que l'auteur n'a jamais vue.
 */
function ViewFramesField({ label, help, value, onChange }: {
  label: string
  help: string | null
  value: unknown
  onChange: (value: unknown | undefined) => void
}) {
  const pool = useResolvedPool()
  const frames = frameIds(pool)
  const layouts = [...new Set(
    pool.map((element) => element.value.id).filter((id): id is string => typeof id === 'string' && id.length > 0),
  )]
  const entries = isRecord(value) ? Object.entries(value) : []

  const rename = (from: string, to: string) => {
    if (!to || to === from) return
    const updated: Record<string, unknown> = {}
    for (const [key, entry] of entries) updated[key === from ? to : key] = entry
    onChange(updated)
  }

  return (
    <SchemaGroup kind="list" label={label}>
      {help && <p className="panel-info">{help}</p>}
      {frames.length === 0 && <p className="panel-info">Ce menu n'a aucun cadre dans son pool résolu.</p>}
      {entries.map(([frameId, layoutId]) => (
        <div className="schema-map-row" key={frameId}>
          <ClosedChoiceField
            label="Cadre"
            help={null}
            value={frameId}
            options={frames}
            placeholder="— choisir un cadre —"
            onChange={(next) => rename(frameId, typeof next === 'string' ? next : '')}
          />
          <ClosedChoiceField
            label="Layout"
            help={null}
            value={typeof layoutId === 'string' ? layoutId : ''}
            options={layouts}
            placeholder="— aucun —"
            onChange={(next) => {
              const updated = { ...(isRecord(value) ? value : {}) }
              if (next === undefined) delete updated[frameId]
              else updated[frameId] = next
              onChange(updated)
            }}
          />
          <button className="icon-button small danger" type="button" onClick={() => {
            const updated = { ...(isRecord(value) ? value : {}) }
            delete updated[frameId]
            onChange(updated)
          }}>Supprimer</button>
        </div>
      ))}
      <button
        className="icon-button small"
        type="button"
        disabled={frames.every((frame) => entries.some(([key]) => key === frame))}
        onClick={() => {
          const free = frames.find((frame) => !entries.some(([key]) => key === frame))
          if (!free) return
          onChange({ ...(isRecord(value) ? value : {}), [free]: '' })
        }}
      >
        + Ajouter
      </button>
    </SchemaGroup>
  )
}

/** Les layouts offerts sont ceux du pool résolu — le menu et son châssis. */
function PoolIdField({ label, help, value, onChange }: {
  label: string
  help: string | null
  value: string
  onChange: (value: unknown | undefined) => void
}) {
  const ids = useResolvedPool()
    .map((element) => element.value.id)
    .filter((id): id is string => typeof id === 'string' && id.length > 0)
  return (
    <ClosedChoiceField
      label={label}
      help={help}
      value={value}
      options={[...new Set(ids)]}
      placeholder="— aucun —"
      emptyHint="Ce menu n'a aucun layout dans son pool."
      onChange={onChange}
    />
  )
}

type VocabularyList =
  | 'materials'
  | 'potionEffects'
  | 'worlds'
  | 'sounds'
  | 'contextKeys'

// Pas de `page` : `@Page` produit un *modificateur* sur un champ texte, jamais un éditeur custom, et
// aucune entrée GUI ne le porte (seules les cinématiques de BasicExtension). R4.14, 27/09.
const VOCABULARY_LIST_OF: Record<string, VocabularyList> = {
  material: 'materials',
  potionEffectType: 'potionEffects',
  world: 'worlds',
  globalContextKey: 'contextKeys',
}

/**
 * Liste fermée servie par le serveur. Tant qu'elle n'est pas disponible, le champ est désactivé et
 * le dit : proposer une saisie libre laisserait écrire une valeur que le runtime refusera.
 */
function VocabularyField({ label, help, list, value, onChange, allowEmpty = true }: {
  label: string
  help: string | null
  list: VocabularyList
  value: string
  onChange: (value: unknown | undefined) => void
  allowEmpty?: boolean
}) {
  const values = useEditorStore((state) => state.vocabulary?.[list])
  const status = useEditorStore((state) => state.vocabularyStatus)
  const notice = vocabularyNotice(status, values)
  const unavailable = notice !== null
  const missing = value !== '' && !unavailable && !values?.includes(value)

  return (
    <label className="prop-field">
      <span className="prop-label">{label}</span>
      <select
        value={value}
        disabled={unavailable}
        onChange={(event) => onChange(event.target.value || undefined)}
      >
        {allowEmpty && <option value="">— défaut —</option>}
        {missing && <option value={value}>{value} (inconnu du serveur)</option>}
        {(values ?? []).map((item) => <option key={item} value={item}>{item}</option>)}
      </select>
      {notice && <small>{notice}</small>}
      {help && <small>{help}</small>}
    </label>
  )
}

/**
 * `SoundId` se sérialise en `{type, value}` avec `type` limité à `default` ou `entry` — toute autre
 * valeur fait lever la désérialisation côté serveur. Le choix est donc imposé, et `value` change de
 * nature avec lui : un son du serveur, ou une entrée Typewriter.
 */
function SoundIdField({ label, help, value, onChange }: {
  label: string
  help: string | null
  value: unknown
  onChange: (value: unknown | undefined) => void
}) {
  const current = isRecord(value) ? value : {}
  const type = current.type === 'entry' ? 'entry' : 'default'
  const soundValue = typeof current.value === 'string' ? current.value : ''

  return (
    <SchemaGroup kind="object" label={label}>
      {help && <p className="panel-info">{help}</p>}
      <label className="prop-field">
        <span className="prop-label">Origine</span>
        <select value={type} onChange={(event) => onChange({ type: event.target.value, value: '' })}>
          <option value="default">Son du serveur</option>
          <option value="entry">Entrée Typewriter</option>
        </select>
      </label>
      {type === 'default' ? (
        <VocabularyField
          label="Son"
          help={null}
          list="sounds"
          value={soundValue}
          onChange={(next) => onChange({ type: 'default', value: next ?? '' })}
        />
      ) : (
        <EntryRefPicker
          label="Entrée son"
          value={soundValue ? [soundValue] : []}
          filterContains={['sound']}
          onChange={(next) => onChange({ type: 'entry', value: next[0] ?? '' })}
        />
      )}
    </SchemaGroup>
  )
}

/**
 * `SoundSource` se sérialise en `{type}` seul, `{type, entryId}` ou `{type, location}` — les champs
 * utiles dépendent du type, et un type hors des trois connus fait lever la désérialisation.
 */
function SoundSourceField({ label, help, depth, value, onChange, hiddenFields }: {
  label: string
  help: string | null
  depth: number
  value: unknown
  onChange: (value: unknown | undefined) => void
  hiddenFields?: Set<string>
}) {
  const current = isRecord(value) ? value : {}
  const type = current.type === 'emitter' || current.type === 'location' ? current.type : 'self'

  return (
    <SchemaGroup kind="object" label={label}>
      {help && <p className="panel-info">{help}</p>}
      <label className="prop-field">
        <span className="prop-label">Provenance</span>
        <select
          value={type}
          onChange={(event) => {
            const next = event.target.value
            if (next === 'emitter') onChange({ type: next, entryId: '' })
            else if (next === 'location') onChange({ type: next, location: DEFAULT_LOCATION })
            else onChange({ type: 'self' })
          }}
        >
          <option value="self">Le joueur lui-même</option>
          <option value="emitter">Une entrée émettrice</option>
          <option value="location">Une position fixe</option>
        </select>
      </label>
      {type === 'emitter' && (
        <EntryRefPicker
          label="Émetteur"
          value={typeof current.entryId === 'string' && current.entryId ? [current.entryId] : []}
          onChange={(next) => onChange({ type: 'emitter', entryId: next[0] ?? '' })}
        />
      )}
      {type === 'location' && (
        <BlueprintField
          name="Position"
          blueprint={LOCATION_BLUEPRINT}
          value={isRecord(current.location) ? current.location : DEFAULT_LOCATION}
          onChange={(next) => onChange({ type: 'location', location: next })}
          depth={depth + 1}
          hiddenFields={hiddenFields}
        />
      )}
    </SchemaGroup>
  )
}

/**
 * Une durée Typewriter est un entier de millisecondes. Le nombre brut se lit mal dès qu'il dépasse
 * la seconde : l'unité est choisie et la conversion faite ici, la valeur écrite restant des ms.
 */
function DurationField({ label, help, value, onChange }: {
  label: string
  help: string | null
  value: unknown
  onChange: (value: unknown | undefined) => void
}) {
  const millis = typeof value === 'number' && Number.isFinite(value) ? value : 0
  const unit = millis !== 0 && millis % 60000 === 0 ? 60000 : millis !== 0 && millis % 1000 === 0 ? 1000 : 1

  return (
    <label className="prop-field">
      <span className="prop-label">{label}</span>
      <input
        type="number"
        min={0}
        value={millis / unit}
        onChange={(event) => {
          const next = Number(event.target.value)
          if (!Number.isFinite(next)) return
          onChange(Math.max(0, Math.round(next * unit)))
        }}
      />
      <select
        value={unit}
        aria-label={`Unité de ${label}`}
        onChange={(event) => {
          const nextUnit = Number(event.target.value)
          onChange(Math.max(0, Math.round((millis / unit) * nextUnit)))
        }}
      >
        <option value={1}>ms</option>
        <option value={1000}>s</option>
        <option value={60000}>min</option>
      </select>
      {help && <small>{help}</small>}
    </label>
  )
}

/**
 * Une couleur Typewriter est un entier ARGB. L'exposer en champ numérique revenait à demander
 * 4294967295 à la main ; l'alpha reste éditable à part car aucun sélecteur natif ne le porte.
 */
function ColorField({ label, help, value, onChange }: {
  label: string
  help: string | null
  value: unknown
  onChange: (value: unknown | undefined) => void
}) {
  const argb = typeof value === 'number' && Number.isFinite(value) ? value >>> 0 : 0xff000000
  const alpha = (argb >>> 24) & 0xff
  const rgb = argb & 0xffffff

  return (
    <label className="prop-field">
      <span className="prop-label">{label}</span>
      <input
        type="color"
        value={`#${rgb.toString(16).padStart(6, '0')}`}
        onChange={(event) => {
          const parsed = Number.parseInt(event.target.value.slice(1), 16)
          if (Number.isNaN(parsed)) return
          onChange(((alpha << 24) >>> 0) + parsed)
        }}
      />
      <input
        type="number"
        min={0}
        max={255}
        value={alpha}
        aria-label={`Opacité de ${label}`}
        onChange={(event) => {
          const next = Number(event.target.value)
          if (!Number.isFinite(next)) return
          const clamped = Math.min(255, Math.max(0, Math.trunc(next)))
          onChange(((clamped << 24) >>> 0) + rgb)
        }}
      />
      {help && <small>{help}</small>}
    </label>
  )
}

const DEFAULT_LOCATION = { world: '', x: 0, y: 0, z: 0, yaw: 0, pitch: 0 }

const LOCATION_BLUEPRINT: Blueprint = {
  kind: 'object',
  fields: {
    world: { kind: 'custom', editor: 'world' },
    x: { kind: 'primitive', type: 'double' },
    y: { kind: 'primitive', type: 'double' },
    z: { kind: 'primitive', type: 'double' },
    yaw: { kind: 'primitive', type: 'double' },
    pitch: { kind: 'primitive', type: 'double' },
  },
}

function defaultValue(blueprint: Blueprint): unknown {
  if ('default' in blueprint) return cloneJson(blueprint.default)
  if (blueprint.kind === 'custom' && isBlueprint(blueprint.shape)) return defaultValue(blueprint.shape)
  switch (blueprint.kind) {
    case 'object': {
      const fields = isRecord(blueprint.fields) ? blueprint.fields : {}
      return Object.fromEntries(Object.entries(fields).map(([key, child]) => [key, defaultValue(asBlueprint(child))]))
    }
    case 'list': return []
    case 'map': return {}
    case 'algebraic': {
      const cases = isRecord(blueprint.cases) ? blueprint.cases : {}
      const firstCase = Object.keys(cases)[0]
      return firstCase ? { case: firstCase, value: defaultValue(asBlueprint(cases[firstCase])) } : {}
    }
    case 'enum': return Array.isArray(blueprint.values) ? blueprint.values[0] ?? '' : ''
    case 'primitive':
      if (blueprint.type === 'boolean') return false
      if (['integer', 'double', 'float', 'number'].includes(String(blueprint.type))) return 0
      return ''
    default: return ''
  }
}

function editorOf(blueprint: Blueprint): string | null {
  return typeof blueprint.editor === 'string' ? blueprint.editor : null
}

function entryFilter(blueprint: Blueprint): string[] | undefined {
  const modifiers = Array.isArray(blueprint.modifiers) ? blueprint.modifiers : []
  const entry = modifiers.find((modifier) => isRecord(modifier) && modifier.name === 'entry')
  const data = isRecord(entry) && typeof entry.data === 'string' ? entry.data : null
  if (!data) return undefined
  if (data.includes('fact')) return ['fact']
  if (data.includes('trigger')) return ['trigger']
  return [data]
}

function modifierNumber(blueprint: Blueprint, name: string): number | undefined {
  const modifiers = Array.isArray(blueprint.modifiers) ? blueprint.modifiers : []
  const modifier = modifiers.find((item) => isRecord(item) && item.name === name)
  return isRecord(modifier) && typeof modifier.data === 'number' ? modifier.data : undefined
}

function findHelp(blueprint: Blueprint): string | null {
  const modifiers = Array.isArray(blueprint.modifiers) ? blueprint.modifiers : []
  const help = modifiers.find((modifier) => isRecord(modifier) && modifier.name === 'help')
  return isRecord(help) && typeof help.data === 'string' ? help.data : null
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value)
}

function isBlueprint(value: unknown): value is Blueprint {
  return isRecord(value) && typeof value.kind === 'string'
}

function asBlueprint(value: unknown): Blueprint {
  return isBlueprint(value) ? value : { kind: 'custom' }
}

function humanize(value: string): string {
  return value.replace(/([a-z])([A-Z])/g, '$1 $2').replace(/[_-]+/g, ' ').replace(/^./, (char) => char.toUpperCase())
}

function cloneJson(value: unknown): unknown {
  if (value === undefined) return undefined
  return JSON.parse(JSON.stringify(value))
}
