import { useEffect, useMemo, useState } from 'react'
import { ui } from '../net/text'
import { wsClient } from '../net/wsClient'
import { FetchAllEntriesResponseSchema, type EntryRef } from '../protocol/messages'

/**
 * Searchable picker over staged entries, for editing lists of entry-reference
 * ids (triggers, criteria/modifier facts). References are stored as their entry
 * id strings — the format Typewriter's Ref<> serializes to.
 *
 * `filterContains` narrows the fetched entries by a substring of their type
 * (e.g. "fact" for fact entries); omit for all triggerable entries.
 */

interface EntryRefPickerProps {
  label: string
  value: string[]
  onChange: (ids: string[]) => void
  filterContains?: string[]
}

// One shared fetch per filter key, cached for the session.
const cache = new Map<string, EntryRef[]>()

export function EntryRefPicker({ label, value, onChange, filterContains }: EntryRefPickerProps) {
  // Les appelants construisent `filterContains` en ligne : la clé sérialisée est la seule
  // identité stable, sinon chaque rendu relance un fetch avant que le cache soit rempli.
  const filterKey = (filterContains ?? []).join('|')
  const cacheKey = filterKey || '*'
  const [entries, setEntries] = useState<EntryRef[]>(cache.get(cacheKey) ?? [])
  const [query, setQuery] = useState('')
  const [open, setOpen] = useState(false)

  useEffect(() => {
    if (cache.has(cacheKey)) {
      setEntries(cache.get(cacheKey)!)
      return
    }
    let cancelled = false
    void (async () => {
      try {
        const filters = filterKey ? filterKey.split('|') : []
        const raw = await wsClient.request('fetchAllEntries', { filterContains: filters })
        const parsed = FetchAllEntriesResponseSchema.parse(raw)
        if (cancelled) return
        cache.set(cacheKey, parsed.data)
        setEntries(parsed.data)
      } catch (error) {
        console.warn('[refs] Failed to fetch entries:', error)
      }
    })()
    return () => {
      cancelled = true
    }
  }, [cacheKey, filterKey])

  const byId = useMemo(() => new Map(entries.map((entry) => [entry.id, entry])), [entries])
  // La liste défile : la tronquer à trente cachait 867 des 897 entrées déclenchables sans le dire,
  // et rien ne distinguait « il n'y en a pas d'autre » de « le reste n'est pas affiché ».
  const matches = useMemo(() => {
    const q = query.trim().toLowerCase()
    if (!q) return entries
    return entries.filter(
      (entry) =>
        entry.name.toLowerCase().includes(q) ||
        entry.id.toLowerCase().includes(q) ||
        entry.type.toLowerCase().includes(q),
    )
  }, [entries, query])

  return (
    <div className="ref-picker">
      <div className="section-title">
        {label}
        <button className="icon-button small" onClick={() => setOpen((prev) => !prev)}>
          {open ? '×' : '+'}
        </button>
      </div>

      {value.length === 0 && !open && <p className="panel-info">{ui('Aucune référence.', 'No reference.')}</p>}

      {value.map((id) => (
        <div key={id} className="ref-row">
          <span title={id}>{byId.get(id)?.name ?? id}</span>
          <button
            className="icon-button danger small"
            onClick={() => onChange(value.filter((existing) => existing !== id))}
          >
            ✕
          </button>
        </div>
      ))}

      {open && (
        <div className="ref-search">
          <input
            type="text"
            autoFocus
            placeholder={ui('Rechercher une entry…', 'Search for an entry…')}
            value={query}
            onChange={(e) => setQuery(e.target.value)}
          />
          <p className="panel-info" data-ref-count={matches.length}>
            {query.trim()
              ? ui(
                  `${matches.length} résultat${matches.length > 1 ? 's' : ''} sur ${entries.length}`,
                  `${matches.length} of ${entries.length} match${matches.length > 1 ? 'es' : ''}`,
                )
              : ui(
                  `${entries.length} entrée${entries.length > 1 ? 's' : ''}`,
                  `${entries.length} entr${entries.length > 1 ? 'ies' : 'y'}`,
                )}
          </p>
          <ul className="ref-results">
            {matches
              .filter((entry) => !value.includes(entry.id))
              .map((entry) => (
                <li
                  key={entry.id}
                  onClick={() => {
                    onChange([...value, entry.id])
                    setQuery('')
                  }}
                >
                  <span className="ref-name">{entry.name}</span>
                  <span className="ref-type">{entry.type}</span>
                </li>
              ))}
            {matches.length === 0 && <li className="panel-info">{ui('Aucun résultat.', 'No match.')}</li>}
          </ul>
        </div>
      )}
    </div>
  )
}
