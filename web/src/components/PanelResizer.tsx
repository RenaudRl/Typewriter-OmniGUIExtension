import { useCallback, useEffect, useState } from 'react'
import { ui } from '../net/text'

/**
 * Poignée de redimensionnement d'un panneau latéral, largeur retenue d'une session à l'autre.
 *
 * Les panneaux portent des contenus de largeur très inégale — un arbre de calques tient dans
 * 280 px, un formulaire d'entrée Typewriter non — et une largeur figée oblige à faire défiler
 * horizontalement chaque champ.
 */

interface PanelResizerProps {
  /** Clé de persistance ; une par panneau. */
  storageKey: string
  /** Variable CSS mise à jour sur `<html>`, lue par la feuille de style du panneau. */
  cssVariable: string
  side: 'left' | 'right'
  defaultWidth: number
  minWidth?: number
  maxWidth?: number
}

export function PanelResizer({
  storageKey,
  cssVariable,
  side,
  defaultWidth,
  minWidth = 220,
  maxWidth = 720,
}: PanelResizerProps) {
  const [width, setWidth] = useState(() => readStoredWidth(storageKey) ?? defaultWidth)

  useEffect(() => {
    document.documentElement.style.setProperty(cssVariable, `${width}px`)
    // Un navigateur en navigation privée refuse l'écriture : la largeur reste valable pour la session.
    try {
      localStorage.setItem(storageKey, String(width))
    } catch {
      /* pas de persistance disponible */
    }
  }, [width, cssVariable, storageKey])

  const startDrag = useCallback(
    (event: React.PointerEvent<HTMLDivElement>) => {
      event.preventDefault()
      const startX = event.clientX
      const startWidth = width
      const onMove = (move: PointerEvent) => {
        const delta = side === 'left' ? move.clientX - startX : startX - move.clientX
        setWidth(Math.min(maxWidth, Math.max(minWidth, startWidth + delta)))
      }
      const onUp = () => {
        window.removeEventListener('pointermove', onMove)
        window.removeEventListener('pointerup', onUp)
      }
      window.addEventListener('pointermove', onMove)
      window.addEventListener('pointerup', onUp)
    },
    [width, side, minWidth, maxWidth],
  )

  return (
    <div
      className={`panel-resizer ${side}`}
      onPointerDown={startDrag}
      onDoubleClick={() => setWidth(defaultWidth)}
      title={ui('Glisser pour redimensionner · double-clic pour la largeur par défaut', 'Drag to resize · double-click for the default width')}
    />
  )
}

function readStoredWidth(key: string): number | null {
  try {
    const stored = Number(localStorage.getItem(key))
    return Number.isFinite(stored) && stored > 0 ? stored : null
  } catch {
    return null
  }
}
