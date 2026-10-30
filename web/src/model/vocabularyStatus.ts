/**
 * État du chargement des ensembles fermés servis par le serveur (`fetchVocabulary`).
 *
 * Le premier appel d'une session serveur prend une dizaine de secondes (registres Bukkit, items
 * CraftEngine). Sans statut, un champ attendait sous le message « Liste indisponible sur ce
 * serveur » : l'auteur lisait un défaut là où il n'y avait qu'une attente (R4.3).
 */
import { ui } from '../net/text'

export type VocabularyStatus = 'idle' | 'loading' | 'ready' | 'failed'

/**
 * Waits before each retry of `fetchVocabulary`, increasing. Right after a server restart the editor can connect
 * before the lists are prepared; the first request then times out and the material picker would stay empty.
 */
export const VOCABULARY_RETRY_DELAYS_MS: readonly number[] = [2_000, 5_000, 10_000]

/** Ce qu'un champ à liste fermée dit sous lui, ou null quand la liste est là et utilisable. */
export function vocabularyNotice(status: VocabularyStatus, values: readonly string[] | undefined): string | null {
  switch (status) {
    case 'idle':
    case 'loading':
      return ui(
        'Chargement des listes du serveur… (premier accès : une dizaine de secondes)',
        'Loading the server lists… (first access: about ten seconds)',
      )
    case 'failed':
      return ui(
        'Listes du serveur injoignables — champ conservé, non modifiable ici. Reconnectez l’éditeur pour réessayer.',
        'Server lists unreachable — field kept, not editable here. Reconnect the editor to try again.',
      )
    case 'ready':
      return values && values.length > 0
        ? null
        : ui('Liste indisponible sur ce serveur — champ conservé, non modifiable ici.', 'List unavailable on this server — field kept, not editable here.')
  }
}
