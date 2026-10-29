/**
 * Actions des **calques décoratifs** et de l'historique annuler/refaire.
 *
 * L'historique vit ici parce qu'il est écrit par les mutations de calques *et* de pool : un
 * instantané porte les deux, et les séparer donnerait deux piles qui se désynchronisent.
 *
 * Découpé du store pour le garder sous le seuil de 800 lignes du domaine ; comportement inchangé.
 */

import { insertLayer, moveLayer, removeLayer, updateLayer } from '../model/layerOps'
import type { GuiLayer } from '../model/layers'
import { withLayerView } from '../model/viewLayers'
import type { EditorState, HistorySnapshot, MenuDoc } from './editorStore'
import { HISTORY_LIMIT } from './poolSlice'

export interface LayerSliceDeps {
  set: (partial: Partial<EditorState>) => void
  get: () => EditorState
  activeDoc: () => MenuDoc | null
  setActiveDoc: (doc: MenuDoc) => void
}

export type LayerSlice = Pick<
  EditorState,
  | 'mutateLayers'
  | 'commitHistory'
  | 'undo'
  | 'redo'
  | 'patchLayer'
  | 'addLayer'
  | 'deleteLayer'
  | 'moveLayerTo'
>

export function createLayerSlice({ set, get, activeDoc, setActiveDoc }: LayerSliceDeps): LayerSlice {
  return {
    mutateLayers: (fn: (layers: GuiLayer[]) => GuiLayer[], options: { history?: boolean } = {}) => {
      const doc = activeDoc()
      if (!doc) return
      const next = fn(doc.layers)
      if (next === doc.layers) return
      const withHistory = options.history !== false
      setActiveDoc({
        ...doc,
        layers: next,
        dirty: true,
        past: withHistory
          ? [...doc.past.slice(-HISTORY_LIMIT), { layers: doc.layers, pool: doc.pool }]
          : doc.past,
        future: withHistory ? [] : doc.future,
      })
    },

    commitHistory: (previous: Partial<HistorySnapshot>) => {
      const doc = activeDoc()
      if (!doc) return
      const snapshot: HistorySnapshot = {
        layers: previous.layers ?? doc.layers,
        pool: previous.pool ?? doc.pool,
      }
      if (snapshot.layers === doc.layers && snapshot.pool === doc.pool) return
      setActiveDoc({
        ...doc,
        past: [...doc.past.slice(-HISTORY_LIMIT), snapshot],
        future: [],
      })
    },

    undo: () => {
      const doc = activeDoc()
      if (!doc || doc.past.length === 0) return
      const previous = doc.past[doc.past.length - 1]
      setActiveDoc({
        ...doc,
        layers: previous.layers,
        pool: previous.pool,
        dirty: true,
        past: doc.past.slice(0, -1),
        future: [{ layers: doc.layers, pool: doc.pool }, ...doc.future],
      })
    },

    redo: () => {
      const doc = activeDoc()
      if (!doc || doc.future.length === 0) return
      const [next, ...rest] = doc.future
      setActiveDoc({
        ...doc,
        layers: next.layers,
        pool: next.pool,
        dirty: true,
        past: [...doc.past, { layers: doc.layers, pool: doc.pool }],
        future: rest,
      })
    },

    patchLayer: (layerId: string, patch: Partial<GuiLayer>, options?: { history?: boolean }) => {
      get().mutateLayers((layers) => updateLayer(layers, layerId, (l) => ({ ...l, ...patch })), options)
    },

    addLayer: (layer: GuiLayer, parentId: string | null = null) => {
      get().mutateLayers((layers) => insertLayer(layers, parentId, null, layer))
      set({ selectedLayerId: layer.id })
    },

    deleteLayer: (layerId: string) => {
      get().mutateLayers((layers) => removeLayer(layers, layerId))
      if (get().selectedLayerId === layerId) set({ selectedLayerId: null })
    },

    moveLayerTo: (layerId: string, parentId: string | null, index: number | null) => {
      get().mutateLayers((layers) => {
        const moved = moveLayer(layers, layerId, parentId, index)
        // Un calque imbriqué suit la vue de sa racine : son propre rattachement ne servirait plus à rien.
        return parentId === null || moved === layers ? moved : updateLayer(moved, layerId, (layer) => withLayerView(layer, null))
      })
    },
  }
}
