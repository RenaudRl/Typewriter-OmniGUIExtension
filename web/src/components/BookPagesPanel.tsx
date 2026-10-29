import { useMemo } from 'react'
import { movePage, readBookPages } from '../model/book'
import { ui } from '../net/text'
import { plainText } from '../render/minimessage'
import { useActiveDoc, useEditorStore } from '../state/editorStore'

/**
 * Édition des pages d'un menu `book`.
 *
 * Un livre n'a pas de case : le panneau de slot ne le concerne pas, et sans cet éditeur ses pages
 * n'étaient modifiables que par le panneau générique de champs, où une liste de `Var<String>`
 * s'édite sans jamais montrer ce que le joueur lira.
 *
 * Une page dont la valeur est dynamique est affichée en lecture seule : la remplacer par du texte
 * effacerait le placeholder qui la calcule en jeu.
 */
export function BookPagesPanel() {
  const doc = useActiveDoc()
  const patchPoolLayout = useEditorStore((s) => s.patchPoolLayout)

  const book = useMemo(() => doc?.pool.find((element) => element.case === 'book') ?? null, [doc])
  const pages = useMemo(() => (doc ? readBookPages(doc.pool) : []), [doc])

  if (!book) return <p className="panel-info">{ui('Ce menu n\'est pas un livre.', 'This menu is not a book.')}</p>

  const editorId = book.value.editorId
  const commit = (next: unknown[]) => {
    if (typeof editorId !== 'string') return
    patchPoolLayout(editorId, { pages: next })
  }

  const raw = Array.isArray(book.value.pages) ? book.value.pages : []

  return (
    <div className="book-pages-panel">
      <div className="section-title">
        {ui('Pages du livre', 'Book pages')} ({pages.length})
        <button className="icon-button small" title={ui('Ajouter une page', 'Add a page')} onClick={() => commit([...raw, ''])}>
          +
        </button>
      </div>

      {pages.length === 0 && <p className="panel-info">{ui('Aucune page : le livre s\'ouvrira vide.', 'No page: the book will open empty.')}</p>}

      {pages.map((page, index) => (
        <div key={index} className="book-page-row">
          <div className="book-page-head">
            <span>Page {index + 1}</span>
            <button
              className="icon-button small"
              disabled={index === 0}
              title={ui('Monter', 'Move up')}
              onClick={() => commit(movePage(raw, index, index - 1))}
            >
              ↑
            </button>
            <button
              className="icon-button small"
              disabled={index >= pages.length - 1}
              title={ui('Descendre', 'Move down')}
              onClick={() => commit(movePage(raw, index, index + 1))}
            >
              ↓
            </button>
            <button
              className="icon-button danger small"
              title={ui('Supprimer la page', 'Delete the page')}
              onClick={() => commit(raw.filter((_, i) => i !== index))}
            >
              ✕
            </button>
          </div>

          {page.dynamic ? (
            <p className="panel-info">
              {ui(
                'Page calculée en jeu : son contenu n\'existe qu\'à l\'ouverture. Modifiable dans les champs Typewriter.',
                'Page computed in game: its content only exists when the book opens. Editable in the Typewriter fields.',
              )}
            </p>
          ) : (
            <>
              <textarea
                rows={5}
                value={page.text}
                placeholder={ui('Texte MiniMessage…', 'MiniMessage text…')}
                onChange={(event) => commit(raw.map((value, i) => (i === index ? event.target.value : value)))}
              />
              <p className="book-page-preview">{plainText(page.text) || ui('(page vide)', '(empty page)')}</p>
            </>
          )}
        </div>
      ))}
    </div>
  )
}
