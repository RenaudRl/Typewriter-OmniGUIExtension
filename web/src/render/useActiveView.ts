import { useMemo } from 'react'

import { activeView, authoringViewId, declaredDefaultViewId, readViews } from '../model/menuViews'
import type { MenuView } from '../model/menuViews'
import { attachableViews, type AttachableView } from '../model/viewLayers'
import { useEditorStore } from '../state/editorStore'

interface ViewSource {
  rawEntry?: Record<string, unknown>
  templates?: Record<string, unknown>[]
}

const EMPTY_TEMPLATES: Record<string, unknown>[] = []

/**
 * Vues fusionnées et vue affichée, partagées par le canevas et la projection du pool.
 *
 * Les deux doivent répondre la même chose : le titre est celui de l'écran dessiné. Calculés
 * séparément, ils divergeaient dès qu'un châssis hérité entrait en jeu.
 */
export function useActiveView(doc: ViewSource | null | undefined): {
  views: MenuView[]
  viewId: string | null
  /** Vue d'ouverture du runtime : celle dont le titre est le titre du menu. */
  defaultViewId: string | null
  /** Vues qui peuvent recevoir des calques (attachableViews). */
  attachable: AttachableView[]
  attachableIds: ReadonlySet<string>
} {
  const requestedViewId = useEditorStore((s) => s.activeViewId)
  const rawEntry = doc?.rawEntry
  const templates = doc?.templates ?? EMPTY_TEMPLATES

  const views = useMemo(() => readViews(...[...templates].reverse(), rawEntry), [templates, rawEntry])
  const viewId = useMemo(
    () =>
      activeView(
        views,
        requestedViewId,
        authoringViewId(views, rawEntry, declaredDefaultViewId(rawEntry, ...templates)),
      )?.id ?? null,
    [views, requestedViewId, rawEntry, templates],
  )
  const defaultViewId = useMemo(
    () => activeView(views, declaredDefaultViewId(rawEntry, ...templates), null)?.id ?? null,
    [views, rawEntry, templates],
  )
  const attachable = useMemo(() => attachableViews(rawEntry), [rawEntry])
  const attachableIds = useMemo(() => new Set(attachable.map((view) => view.id)), [attachable])

  return { views, viewId, defaultViewId, attachable, attachableIds }
}
