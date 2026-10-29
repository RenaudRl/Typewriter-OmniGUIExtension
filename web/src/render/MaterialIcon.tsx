import { useEffect, useState } from 'react'
import { textureUrl } from '../assets/assetRegistry'
import { useClientJar } from '../clientjar/clientAssets'
import { CAPABILITY_TYPEWRITER_ICONS, getProfile, hasCapability } from '../net/health'

/**
 * Icône d'un slot, à la taille vanilla de 16×16.
 *
 * Quatre sources, dans l'ordre de fidélité : la texture de l'item custom telle que le pack du
 * serveur la déclare, puis l'icône vanilla du matériau (celle que le serveur sert, "C"), puis
 * l'icône du jar client importé par l'utilisateur ("B", repli pour les items plats), puis une
 * pastille colorée. Sans la première, un slot portant une épée custom affichait le matériau qui la
 * porte — souvent une pomme ou un bâton.
 *
 * @param modelKey id de l'item custom (`namespace:id`), quand le slot en nomme un.
 */
export function MaterialIcon({ material, modelKey }: { material: string; modelKey?: string }) {
  const [failed, setFailed] = useState(false)
  const [customFailed, setCustomFailed] = useState(false)
  const [ownFailed, setOwnFailed] = useState(false)
  const clientJar = useClientJar()

  // Un changement d'item doit reprendre la résolution à zéro : sans cela, un slot ayant échoué une
  // fois garderait sa pastille après correction de l'id.
  useEffect(() => {
    setFailed(false)
    setCustomFailed(false)
    setOwnFailed(false)
  }, [material, modelKey])

  const custom = modelKey && modelKey.includes(':') ? modelKey : null
  if (custom && !customFailed) {
    return (
      <img
        src={textureUrl(`/item-textures?id=${encodeURIComponent(custom)}`)}
        alt={custom}
        draggable={false}
        onError={() => setCustomFailed(true)}
        style={{ width: 16, height: 16, imageRendering: 'pixelated' }}
      />
    )
  }

  // The public host serves /materials/<id>.png only with `icons.typewriter`: without it, no request.
  if (!failed && hasCapability(CAPABILITY_TYPEWRITER_ICONS)) {
    return (
      <img
        src={materialIconUrl(material)}
        alt={material}
        draggable={false}
        onError={() => setFailed(true)}
        style={{ width: 16, height: 16, imageRendering: 'pixelated' }}
      />
    )
  }

  // Without it, a flat item takes the icon from the jar the user imported; a block has none there.
  const imported = ownFailed ? null : clientJar?.itemUrl(material)
  if (imported) {
    return (
      <img
        src={imported}
        alt={material}
        draggable={false}
        onError={() => setOwnFailed(true)}
        style={{ width: 16, height: 16, imageRendering: 'pixelated' }}
      />
    )
  }

  return (
    <span className="slot-material" style={{ background: materialColor(material) }}>
      {materialInitials(material)}
    </span>
  )
}

/**
 * The inherited BTC host guards /materials with its token, which an <img> can only pass in the query: `textureUrl`
 * adds it to an absolute path. A public host authenticates by cookie and may sit under a sub-path, so it keeps `./`.
 */
function materialIconUrl(material: string): string {
  const file = `materials/${material.toLowerCase()}.png`
  return getProfile().kind === 'legacy' ? textureUrl(`/${file}`) : `./${file}`
}

/** Deterministic placeholder color for a material (fallback for unknown ids). */
function materialColor(material: string): string {
  let hash = 0
  for (let i = 0; i < material.length; i++) {
    hash = (hash * 31 + material.charCodeAt(i)) | 0
  }
  const hue = Math.abs(hash) % 360
  return `hsl(${hue}, 45%, 45%)`
}

function materialInitials(material: string): string {
  return material
    .split('_')
    .slice(0, 2)
    .map((word) => word[0] ?? '')
    .join('')
}
