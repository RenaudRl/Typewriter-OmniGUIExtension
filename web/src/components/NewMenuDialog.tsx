import { useState } from 'react'
import { CONTAINERS } from '../model/container'
import { useEditorStore } from '../state/editorStore'
import { ui } from '../net/text'

/** Creation dialog for a new `open_gui` entry in a Typewriter page. */

interface NewMenuDialogProps {
  onClose: () => void
}

export function NewMenuDialog({ onClose }: NewMenuDialogProps) {
  const pages = useEditorStore((s) => s.pages)
  const createMenu = useEditorStore((s) => s.createMenu)
  const saving = useEditorStore((s) => s.saving)

  const [name, setName] = useState('')
  const [pageId, setPageId] = useState(pages[0]?.pageId ?? '')
  const [containerType, setContainerType] = useState('CHEST_6_ROW')
  const [error, setError] = useState<string | null>(null)
  const [creating, setCreating] = useState(false)

  const handleCreate = async () => {
    if (!name.trim()) {
      setError(ui('Le nom est requis.', 'A name is required.'))
      return
    }
    if (!pageId) {
      setError(ui('Sélectionnez une page Typewriter.', 'Select a Typewriter page.'))
      return
    }
    setCreating(true)
    setError(null)
    const created = await createMenu(name.trim(), pageId, containerType)
    setCreating(false)
    if (created) {
      onClose()
    } else {
      setError(ui('La création a échoué — voir la barre d’erreur.', 'Creation failed: see the error bar.'))
    }
  }

  return (
    <div className="dialog-backdrop" onClick={onClose}>
      <div className="dialog dialog-small" onClick={(e) => e.stopPropagation()}>
        <div className="dialog-header">
          <h2>{ui('Nouveau menu', 'New menu')}</h2>
          <button className="icon-button" onClick={onClose}>
            ✕
          </button>
        </div>

        <label className="prop-field">
          <span className="prop-label">{ui('Nom', 'Name')}</span>
          <input
            autoFocus
            value={name}
            placeholder="mon_menu"
            onChange={(e) => setName(e.target.value)}
            onKeyDown={(e) => e.key === 'Enter' && void handleCreate()}
          />
        </label>

        <label className="prop-field">
          <span className="prop-label">{ui('Page Typewriter', 'Typewriter page')}</span>
          <select value={pageId} onChange={(e) => setPageId(e.target.value)}>
            {pages.length === 0 && <option value="">{ui('— aucune page chargée —', '— no page loaded —')}</option>}
            {pages.map((page) => (
              <option key={page.pageId} value={page.pageId}>
                {page.pageId}
              </option>
            ))}
          </select>
        </label>

        <label className="prop-field">
          <span className="prop-label">{ui('Type de conteneur', 'Container type')}</span>
          <select value={containerType} onChange={(e) => setContainerType(e.target.value)}>
            {Object.values(CONTAINERS).map((meta) => (
              <option key={meta.serverKey} value={meta.serverKey}>
                {meta.displayName}
              </option>
            ))}
          </select>
        </label>

        {error && <div className="save-error">⚠ {error}</div>}

        <div className="dialog-actions">
          <button className="publish-button" onClick={onClose}>
            {ui('Annuler', 'Cancel')}
          </button>
          <button className="save-button" disabled={creating || saving} onClick={() => void handleCreate()}>
            {creating ? '…' : ui('Créer', 'Create')}
          </button>
        </div>
      </div>
    </div>
  )
}
