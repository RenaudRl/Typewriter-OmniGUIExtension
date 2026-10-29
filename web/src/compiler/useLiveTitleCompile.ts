import { useEffect } from 'react'
import type { AssetRegistry } from '../assets/assetRegistry'
import type { ContainerMeta } from '../model/container'
import type { GuiLayer } from '../model/layers'
import type { TitleScopes } from '../model/viewLayers'
import { useEditorStore } from '../state/editorStore'
import { compileScopes } from './viewTitles'

const DEBOUNCE_MS = 150

/**
 * Continuous title compilation: after every mutation of the decorative layers
 * (debounced), reads the browser-resolved layer positions from the live canvas
 * DOM and recompiles the MiniMessage `<shift:N>` title. The result feeds the
 * canvas preview, the warnings panel, and the ordinary save (title + font
 * providers persisted together — no separate Compile action).
 *
 * Un menu dont des calques sont rattachés à des vues compile aussi le titre de chaque vue (scopes,
 * voir viewTitles.ts) ; sans rattachement, le seul périmètre est celui du menu, comme toujours.
 *
 * The canvas always draws the BASE layers (state overrides only reach slots, `MenuCanvas`), so
 * compiling during a state preview is safe — and skipping it saved a stale title (lot review 17/10).
 */
export function useLiveTitleCompile(
  layers: GuiLayer[] | undefined,
  registry: AssetRegistry,
  meta: ContainerMeta | null,
  zoom: number,
  entryId: string | null,
  scopes?: TitleScopes,
): void {
  const setLiveCompile = useEditorStore((s) => s.setLiveCompile)

  useEffect(() => {
    if (!layers || !meta || !entryId) {
      setLiveCompile(null)
      return
    }
    let frame = 0
    const handle = window.setTimeout(() => {
      // Let React paint the latest layer positions before reading the DOM.
      frame = requestAnimationFrame(() => {
        const canvasRoot = document.getElementById('menu-canvas-root')
        if (!canvasRoot) return
        const { merged, views } = compileScopes(canvasRoot, scopes ?? { menu: layers, views: [] }, registry, meta, zoom)
        setLiveCompile(merged, views)
      })
    }, DEBOUNCE_MS)
    return () => {
      window.clearTimeout(handle)
      cancelAnimationFrame(frame)
    }
  }, [layers, scopes, registry, meta, zoom, entryId, setLiveCompile])
}
