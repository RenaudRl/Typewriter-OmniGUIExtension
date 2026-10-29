/**
 * Ce qui distingue un menu d'un autre dans la liste.
 *
 * Le serveur renvoie le **type** de l'entrée comme nom quand elle n'en déclare pas. Deux menus sans
 * nom s'affichaient donc tous deux sous `open_gui`, sans rien pour les distinguer — ni à l'œil ni à
 * la mesure. L'identifiant est la seule information qui les sépare toujours.
 */

export interface MenuLabelSource {
  entryId: string
  name: string
  type: string
}

export interface MenuLabel {
  /** Ligne principale : le nom quand il désigne ce menu, son identifiant sinon. */
  title: string
  /** Identifiant à afficher en second, ou null quand le titre le porte déjà. */
  identifier: string | null
}

export function menuLabel({ entryId, name, type }: MenuLabelSource): MenuLabel {
  const declared = name.trim()
  const distinguishes = declared !== '' && declared !== type
  return {
    title: distinguishes ? declared : entryId,
    identifier: distinguishes ? entryId : null,
  }
}
