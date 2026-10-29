/**
 * Lecture des pages d'un layout `book`.
 *
 * `BookLayoutData.pages` est une liste de `Var<String>` : une page écrite en dur est une chaîne
 * MiniMessage, une page dynamique un objet dont la valeur n'existe qu'en jeu. L'éditeur doit
 * afficher les premières et signaler les secondes, plutôt que de rendre un écran vide.
 */

import type { PoolElement } from './pool'

/** Géométrie de `BookViewScreen`, en pixels de l'interface vanilla. */
export const BOOK_GEOMETRY = {
  textX: 36,
  textY: 30,
  textWidth: 114,
  lineHeight: 9,
  maxLines: 14,
} as const

export interface BookPage {
  /** Texte MiniMessage de la page ; vide pour une page dont la valeur est calculée en jeu. */
  text: string
  /** Vrai quand la page est un `Var` dynamique : son contenu ne peut pas être connu ici. */
  dynamic: boolean
}

/** Les pages du premier layout `book` du pool, ou une liste vide si le pool n'en porte aucun. */
export function readBookPages(pool: PoolElement[]): BookPage[] {
  const book = pool.find((element) => element.case === 'book')
  if (!book) return []
  const pages = book.value.pages
  if (!Array.isArray(pages)) return []
  return pages.map((page) =>
    typeof page === 'string' ? { text: page, dynamic: false } : { text: '', dynamic: true },
  )
}

/**
 * Déplace une page d'une position, sans muter la liste d'origine.
 *
 * L'ordre des pages est ce que le joueur feuillette : une permutation hors bornes rend la liste
 * inchangée plutôt que de la tronquer.
 */
export function movePage(pages: readonly unknown[], from: number, to: number): unknown[] {
  if (from < 0 || from >= pages.length || to < 0 || to >= pages.length) return [...pages]
  const next = [...pages]
  const moved = next[from]
  next[from] = next[to]
  next[to] = moved
  return next
}

/** Vrai quand le menu s'ouvre comme un livre : aucune case à dessiner, une page à la place. */
export function isBookMenu(containerType: string | null | undefined): boolean {
  return containerType === 'BOOK'
}
