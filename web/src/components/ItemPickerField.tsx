import { SchemaGroup } from './SchemaGroup'
import { useMemo, useState, type ReactNode } from 'react'
import { MaterialIcon } from '../render/MaterialIcon'
import { useEditorStore } from '../state/editorStore'
import { vocabularyNotice } from '../model/vocabularyStatus'
import { isPublicProfile } from '../net/health'
import { ui } from '../net/text'
import { currentChoice, isCatalogId, searchChoices, withChoice, type ItemChoice, type ItemSource } from '../model/itemChoice'

/** Assez pour parcourir d'un coup d'œil, assez peu pour rester fluide sur 1 400 matériaux. */
const RESULT_LIMIT = 60

const SOURCE_LABEL: Record<ItemSource, string> = {
  vanilla: 'Vanilla',
  craftengine: 'CraftEngine',
  catalog: 'Catalogue BTC',
}

/**
 * Sélecteur unique d'un item de slot : vanilla et CraftEngine dans la même recherche, avec leurs
 * textures, et le catalogue BTC par identifiant (R4.4).
 *
 * Le catalogue BTC n'est pas listable depuis l'éditeur : son identifiant se saisit, et le serveur
 * le résout à l'ouverture du menu. L'éditeur générique reste accessible en mode avancé pour les
 * composants (nom, lore, modèle…) et les valeurs fournies par une variable.
 */
export function ItemPickerField({ label, help, value, onChange, advanced }: {
  label: string
  help: string | null
  value: unknown
  onChange: (value: unknown) => void
  advanced: ReactNode
}) {
  const materials = useEditorStore((state) => state.vocabulary?.materials)
  // The public editor offers vanilla items only: CraftEngine and the BTC catalogue both write `btc_item`.
  const publicProfile = isPublicProfile()
  const craftEngineItems = useEditorStore((state) => (publicProfile ? undefined : state.vocabulary?.craftEngineItems))
  const status = useEditorStore((state) => state.vocabularyStatus)
  const [query, setQuery] = useState('')
  const [catalogId, setCatalogId] = useState('')
  const [showAdvanced, setShowAdvanced] = useState(false)

  const current = currentChoice(value)
  const notice = vocabularyNotice(status, materials)
  const results = useMemo(
    () => (notice ? [] : searchChoices({ materials: materials ?? [], craftEngineItems: craftEngineItems ?? [] }, query, RESULT_LIMIT)),
    [notice, materials, craftEngineItems, query],
  )
  const choose = (choice: ItemChoice) => onChange(withChoice(value, choice))

  return (
    <SchemaGroup kind="object" className="item-picker" label={label}>
      {help && <p className="panel-info">{help}</p>}
      <div className="item-picker-current">
        {current ? <ChoiceIcon choice={current} /> : null}
        <span>{current ? `${current.id} · ${SOURCE_LABEL[current.source]}` : ui('Aucun item fixe (valeur dynamique ou vide)', 'No fixed item (dynamic or empty value)')}</span>
      </div>

      <input
        type="search"
        placeholder={publicProfile ? 'Search for an item…' : 'Chercher un item vanilla ou CraftEngine…'}
        value={query}
        disabled={notice !== null}
        onChange={(event) => setQuery(event.target.value)}
      />
      {notice && <small>{notice}</small>}
      <div className="item-picker-grid" role="listbox" aria-label="Items">
        {results.map((choice) => (
          <button
            key={`${choice.source}:${choice.id}`}
            type="button"
            role="option"
            aria-selected={current?.source === choice.source && current.id === choice.id}
            className="item-picker-option"
            title={`${choice.id} · ${SOURCE_LABEL[choice.source]}`}
            onClick={() => choose(choice)}
          >
            <ChoiceIcon choice={choice} />
          </button>
        ))}
      </div>
      {!notice && results.length === 0 && <small>{ui('Aucun item ne correspond.', 'No item matches.')}</small>}

      {!publicProfile && (
        <label className="prop-field">
          <span className="prop-label">Catalogue BTC</span>
          <span className="item-picker-catalog">
            <input
              placeholder="identifiant, ex. mat_stick"
              value={catalogId}
              onChange={(event) => setCatalogId(event.target.value)}
            />
            <button
              type="button"
              className="icon-button small"
              disabled={!isCatalogId(catalogId)}
              onClick={() => choose({ source: 'catalog', id: catalogId })}
            >
              Utiliser
            </button>
          </span>
          <small>Le catalogue n’est pas listable ici : l’identifiant est vérifié par le serveur à l’ouverture du menu.</small>
        </label>
      )}

      <button type="button" className="icon-button small" onClick={() => setShowAdvanced(!showAdvanced)}>
        {showAdvanced
          ? ui('Masquer le mode avancé', 'Hide advanced mode')
          : ui('Mode avancé (composants, variable)', 'Advanced mode (components, variable)')}
      </button>
      {showAdvanced && advanced}
    </SchemaGroup>
  )
}

function ChoiceIcon({ choice }: { choice: ItemChoice }) {
  return choice.source === 'vanilla'
    ? <MaterialIcon material={choice.id} />
    : <MaterialIcon material="" modelKey={choice.id} />
}
