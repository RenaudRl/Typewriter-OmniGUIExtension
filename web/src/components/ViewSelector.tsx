import { useMemo } from 'react'
import { activeView, authoringViewId, declaredDefaultViewId, readViews } from '../model/menuViews'
import { useActiveDoc, useEditorStore } from '../state/editorStore'
import { ui } from '../net/text'

/**
 * Picks which view the canvas previews.
 *
 * A view-based menu shows one screen at a time: its `@view` frames resolve against the active
 * view, so without this control the author can only ever see the default screen of a menu that
 * may hold a dozen.
 */
export function ViewSelector() {
  const doc = useActiveDoc()
  const activeViewId = useEditorStore((s) => s.activeViewId)
  const setActiveView = useEditorStore((s) => s.setActiveView)

  const templates = doc?.templates
  const rawEntry = doc?.rawEntry
  const views = useMemo(
    () => readViews(...[...(templates ?? [])].reverse(), rawEntry),
    [templates, rawEntry],
  )

  if (views.length === 0) return null

  const fallback = authoringViewId(views, rawEntry, declaredDefaultViewId(rawEntry, ...(templates ?? [])))
  const current = activeView(views, activeViewId, fallback)?.id ?? ''

  return (
    <label className="toolbar-label view-selector" title={ui('Écran prévisualisé sur le canvas', 'Screen previewed on the canvas')}>
      {ui('Vue', 'View')}
      <select value={current} onChange={(event) => setActiveView(event.target.value || null)}>
        {views.map((view) => (
          <option key={view.id} value={view.id}>
            {view.template ? `${view.name} (${ui('gabarit', 'template')})` : view.name}
          </option>
        ))}
      </select>
    </label>
  )
}
