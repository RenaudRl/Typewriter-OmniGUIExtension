import { useEffect, useState } from 'react'
import { effectiveTitle } from '../model/menuTitle'
import { useActiveDoc, useEditorStore } from '../state/editorStore'

const COPIED_FEEDBACK_MS = 1500

/**
 * Shows the MiniMessage title the menu will actually open with, and hands it over on click.
 *
 * Decorative layers are authored visually, so the `<shift:N>` sequence they compile to was only
 * ever visible after a save. Showing the live compilation alone would be misleading though: a menu
 * whose layers resolve to nothing keeps the title already stored, because `saveDoc` refuses to
 * overwrite it with an empty compilation. This badge therefore states the *effective* title and
 * says which of the two it is.
 */
export function CompiledTitleBadge() {
  const liveCompile = useEditorStore((s) => s.liveCompile)
  const doc = useActiveDoc()
  const [copied, setCopied] = useState(false)

  useEffect(() => {
    if (!copied) return
    const handle = window.setTimeout(() => setCopied(false), COPIED_FEEDBACK_MS)
    return () => window.clearTimeout(handle)
  }, [copied])

  if (!doc) return null

  const title = effectiveTitle(doc.rawEntry, liveCompile)
  const effective = title.display
  const origin = title.fromLayers ? 'compilé depuis les calques' : 'enregistré, aucun calque compilable'

  const copy = async () => {
    try {
      await navigator.clipboard.writeText(effective)
      setCopied(true)
    } catch {
      setCopied(false)
    }
  }

  return (
    <button
      type="button"
      className="compiled-title-badge"
      onClick={() => void copy()}
      title={`Titre ${origin} — cliquer pour copier le MiniMessage brut\n\n${effective || '(vide)'}`}
    >
      <span className="compiled-title-label">Titre</span>
      <code className="compiled-title-value">{effective || '(vide)'}</code>
      <span className="compiled-title-action">{copied ? '✔ copié' : '⧉'}</span>
    </button>
  )
}
