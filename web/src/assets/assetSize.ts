import { assetPreviewUrl, type AssetInfo, type AssetRegistry } from './assetRegistry'

/**
 * Taille à laquelle une texture se rend réellement.
 *
 * Deux sources, dans cet ordre :
 *
 * 1. les métriques du provider de police, quand la texture est un glyphe — c'est **la** taille de
 *    rendu en jeu, et elle peut différer du PNG ;
 * 2. les dimensions naturelles du PNG, pour toute autre texture. Le serveur ne renvoie de
 *    métriques que pour les glyphes, et retomber sur 16×16 faisait arriver chaque texture
 *    importée à une taille qui n'était ni la sienne ni celle du rendu.
 */

const DEFAULT_SIZE = 16

export interface AssetSize {
  width: number
  height: number
  /** Vrai quand la taille vient du provider : le rendu en jeu l'impose, la redimensionner ne fait rien. */
  fromGlyphMetrics: boolean
  /** Vrai quand l'image n'a pas pu être lue : la taille est un repli, pas une mesure. */
  failed?: boolean
}

/** Taille connue sans charger l'image, ou null quand seul le PNG peut répondre. */
export function knownAssetSize(asset: AssetInfo | undefined): AssetSize | null {
  if (asset?.width && asset.height) {
    return { width: asset.width, height: asset.height, fromGlyphMetrics: true }
  }
  return null
}

/**
 * Avance du curseur après un glyphe, espacement d'un pixel compris.
 *
 * Le client dessine la case entière (`asset.width`) mais n'avance que de la partie opaque : les deux
 * ne se confondent pas. Le serveur envoie `advance` ; sans lui (fournisseur qui ne mesure pas), on
 * suppose une texture opaque sur toute sa largeur, ou la largeur mesurée par codepoint si elle existe.
 * Le rendu du titre et le compilateur passent tous deux par ici pour rester d'accord.
 */
export function glyphAdvance(
  asset: AssetInfo | undefined,
  registry: AssetRegistry,
  codepoint: number,
  fallbackWidth = DEFAULT_SIZE,
): number {
  if (asset?.advance !== undefined) return asset.advance
  return (registry.glyphWidths.get(codepoint) ?? asset?.width ?? fallbackWidth) + 1
}

const measured = new Map<string, AssetSize>()

/**
 * Taille de rendu d'une texture, en chargeant le PNG si nécessaire.
 *
 * Le résultat est mémorisé : l'aperçu du panneau d'assets a déjà mis l'image en cache navigateur,
 * la mesure est donc immédiate en pratique. Une image qui ne charge pas retombe sur 16×16 plutôt
 * que de bloquer la création du calque, mais le repli est signalé (`failed`, console) et JAMAIS
 * mémorisé : un jeton périmé ou un serveur qui redémarre ne doit pas figer 16×16 pour la session.
 */
export async function measureAsset(assetId: string, registry: AssetRegistry): Promise<AssetSize> {
  const asset = registry.byId.get(assetId)
  const known = knownAssetSize(asset)
  if (known) return known

  const cached = measured.get(assetId)
  if (cached) return cached

  const size = await loadNaturalSize(asset ? assetPreviewUrl(asset) : '')
  if (size.failed) {
    console.warn(`[gui-editor] Texture "${assetId}" illisible : taille de repli ${DEFAULT_SIZE}×${DEFAULT_SIZE}.`)
    return size
  }
  measured.set(assetId, size)
  return size
}

/** Dimensions du PNG lui-même, sans passer par les métriques de police (`failed` : repli 16×16). */
export function loadNaturalSize(src: string): Promise<AssetSize> {
  const fallback: AssetSize = { width: DEFAULT_SIZE, height: DEFAULT_SIZE, fromGlyphMetrics: false, failed: true }
  if (!src) return Promise.resolve(fallback)
  return new Promise((resolve) => {
    const image = new Image()
    image.onload = () =>
      resolve({
        width: image.naturalWidth || DEFAULT_SIZE,
        height: image.naturalHeight || DEFAULT_SIZE,
        fromGlyphMetrics: false,
      })
    image.onerror = () => resolve(fallback)
    image.src = src
  })
}
