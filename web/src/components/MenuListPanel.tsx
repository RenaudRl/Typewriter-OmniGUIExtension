import { useState } from 'react'
import { useEditorStore } from '../state/editorStore'
import { menuLabel } from '../model/menuLabel'
import { NewMenuDialog } from './NewMenuDialog'

export function MenuListPanel() {
  const pages = useEditorStore((s) => s.pages)
  const loading = useEditorStore((s) => s.menusLoading)
  const error = useEditorStore((s) => s.menusError)
  const selected = useEditorStore((s) => s.selectedMenu)
  const selectMenu = useEditorStore((s) => s.selectMenu)
  const loadMenus = useEditorStore((s) => s.loadMenus)
  const [showNewDialog, setShowNewDialog] = useState(false)

  const totalMenus = pages.reduce((sum, page) => sum + page.entries.length, 0)

  return (
    <aside className="menu-list-panel">
      <div className="panel-header">
        <h2>Menus ({totalMenus})</h2>
        <div className="toolbar-group">
          <button className="icon-button" onClick={() => setShowNewDialog(true)} title="Créer un menu">
            +
          </button>
          <button className="icon-button" onClick={() => void loadMenus()} title="Rafraîchir">
            ⟳
          </button>
        </div>
      </div>

      {showNewDialog && <NewMenuDialog onClose={() => setShowNewDialog(false)} />}

      {loading && <p className="panel-info">Chargement…</p>}
      {error && <p className="panel-error">{error}</p>}
      {!loading && !error && totalMenus === 0 && (
        <p className="panel-info">
          Aucun menu détecté. Créez-en un avec le bouton <strong>+</strong> ci-dessus, ou vérifiez
          que vos pages Typewriter contiennent des entrées <code>open_gui</code>.
        </p>
      )}

      {pages
        .filter((page) => page.entries.length > 0)
        .map((page) => (
          <section key={page.pageId} className="page-group">
            <h3 className="page-name">{page.pageId}</h3>
            <ul>
              {page.entries.map((entry) => {
                const isSelected =
                  selected?.pageId === page.pageId && selected?.entryId === entry.entryId
                const label = menuLabel(entry)
                return (
                  <li key={entry.entryId}>
                    <button
                      className={`menu-item ${isSelected ? 'selected' : ''}`}
                      onClick={() => selectMenu(page.pageId, entry.entryId)}
                      data-entry-id={entry.entryId}
                      title={label.identifier ?? label.title}
                    >
                      <span className="menu-name">{label.title}</span>
                      <span className="menu-meta">
                        {label.identifier && <span className="menu-id">{label.identifier}</span>}
                        {entry.containerType} · {entry.layers.length} layer
                        {entry.layers.length === 1 ? '' : 's'}
                      </span>
                    </button>
                  </li>
                )
              })}
            </ul>
          </section>
        ))}
    </aside>
  )
}
