/**
 * Comment ranger les assets du navigateur : par origine, puis par dossier du pack.
 *
 * Un identifiant d'asset est un `namespace:chemin` — l'origine est le fournisseur qui l'a
 * enregistré, le chemin est celui du fichier dans le pack. Une grille à plat de plusieurs centaines
 * de vignettes triées par ordre d'arrivée n'est parcourable qu'à la recherche ; les regrouper rend
 * la parcourir possible.
 */

import { ui } from '../net/text'

/** L'origine et le dossier d'un identifiant d'asset, tels que son namespace et son chemin les disent. */
export interface AssetGroupKey {
  origin: string
  folder: string
  /** Libellé affiché : l'origine seule quand l'asset est à la racine du pack. */
  label: string
}

/** Origine d'un identifiant sans namespace : un asset importé par l'atelier n'en porte pas. */
// A function, not a constant: the profile is only known after the first health call.
const noOrigin = () => ui('sans origine', 'no origin')

export function assetGroupKey(id: string): AssetGroupKey {
  const colon = id.indexOf(':')
  const origin = colon > 0 ? id.slice(0, colon) : noOrigin()
  const path = colon > 0 ? id.slice(colon + 1) : id
  const lastSlash = path.lastIndexOf('/')
  const folder = lastSlash > 0 ? path.slice(0, lastSlash) : ''
  return { origin, folder, label: folder ? `${origin} / ${folder}` : origin }
}

/**
 * Les assets rangés par groupe, groupes et contenus triés par ordre alphabétique.
 *
 * L'ordre est stable et ne dépend pas de celui du serveur : deux chargements donnent la même
 * grille, ce qu'un tri par ordre d'arrivée ne garantit pas.
 */
export function groupAssets<T extends { id: string; name: string }>(
  assets: readonly T[],
): Array<{ label: string; assets: T[] }> {
  const groups = new Map<string, T[]>()
  for (const asset of assets) {
    const { label } = assetGroupKey(asset.id)
    const bucket = groups.get(label)
    if (bucket) bucket.push(asset)
    else groups.set(label, [asset])
  }
  return [...groups.entries()]
    .sort(([a], [b]) => a.localeCompare(b))
    .map(([label, list]) => ({
      label,
      assets: [...list].sort((a, b) => a.name.localeCompare(b.name)),
    }))
}
