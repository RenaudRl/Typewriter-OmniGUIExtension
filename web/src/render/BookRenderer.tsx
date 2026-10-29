import { BOOK_GEOMETRY, type BookPage } from '../model/book'
import { ui } from '../net/text'
import { plainText } from './minimessage'

/**
 * Rend la page courante d'un menu `book`, à la géométrie de `BookViewScreen`.
 *
 * Le livre n'a pas de case : sans ce rendu, l'aperçu montrait un coffre vide et l'auteur n'avait
 * aucun moyen de voir ce que le joueur lira.
 */

interface BookRendererProps {
  pages: BookPage[]
  pageIndex: number
  onPageChange: (index: number) => void
}

export function BookRenderer({ pages, pageIndex, onPageChange }: BookRendererProps) {
  const index = Math.min(Math.max(0, pageIndex), Math.max(0, pages.length - 1))
  const page = pages[index]

  return (
    <div className="book-page" style={{ left: BOOK_GEOMETRY.textX, top: BOOK_GEOMETRY.textY }}>
      <div
        className="book-text"
        style={{ width: BOOK_GEOMETRY.textWidth, lineHeight: `${BOOK_GEOMETRY.lineHeight}px` }}
      >
        {pages.length === 0 && <span className="book-empty">{ui('Ce livre ne déclare aucune page.', 'This book declares no page.')}</span>}
        {page?.dynamic && <span className="book-empty">{ui('Page calculée en jeu — contenu inconnu ici.', 'Page computed in game — content unknown here.')}</span>}
        {page && !page.dynamic && plainText(page.text).split('\n').map((line, position) => (
          <span key={position} className="book-line">{line}</span>
        ))}
      </div>

      {pages.length > 1 && (
        <div className="book-nav">
          <button disabled={index === 0} onClick={() => onPageChange(index - 1)} title={ui('Page précédente', 'Previous page')}>
            ◀
          </button>
          <span>{index + 1}/{pages.length}</span>
          <button
            disabled={index >= pages.length - 1}
            onClick={() => onPageChange(index + 1)}
            title={ui('Page suivante', 'Next page')}
          >
            ▶
          </button>
        </div>
      )}
    </div>
  )
}
