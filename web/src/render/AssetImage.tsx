import { useState } from 'react'
import type { ImgHTMLAttributes } from 'react'
import { ui } from '../net/text'

/**
 * `<img>` d'un asset qui se signale quand il ne charge pas.
 *
 * Un 401 (jeton périmé après un redémarrage du serveur), un 404 ou un id hors registre laissaient
 * le calque vide, sans rien dire : l'auteur voyait « une image transparente ». Ici l'échec pose la
 * classe [IMAGE_FAILED_CLASS] (cadre rouge, voir `styles.css`) et une infobulle qui nomme l'asset.
 */

export const IMAGE_FAILED_CLASS = 'asset-image-failed'

/** Infobulle d'une image en échec : l'identifiant, et les causes que le navigateur ne distingue pas. */
export function imageFailureTitle(assetId: string): string {
  return ui(
    `Image « ${assetId} » introuvable : jeton expiré (rechargez la page), fichier absent du pack ou serveur arrêté.`,
    `Image "${assetId}" not found: expired token (reload the page), file missing from the pack or server stopped.`,
  )
}

interface AssetImageProps extends Omit<ImgHTMLAttributes<HTMLImageElement>, 'src' | 'onError'> {
  src: string
  /** Identifiant affiché dans l'infobulle d'échec. */
  assetId: string
}

export function AssetImage({ src, assetId, className, title, ...rest }: AssetImageProps) {
  // L'échec est lié à une adresse : une image dont l'`src` change (jeton renouvelé, autre asset)
  // repart sans marque.
  const [failedSrc, setFailedSrc] = useState<string | null>(null)
  const failed = failedSrc === src
  const classes = [className, failed ? IMAGE_FAILED_CLASS : undefined].filter(Boolean).join(' ')

  return (
    <img
      {...rest}
      src={src}
      className={classes || undefined}
      title={failed ? imageFailureTitle(assetId) : title}
      onError={() => setFailedSrc(src)}
    />
  )
}
