/**
 * Actions des **états de menu** — les variantes qu'un menu prend selon les faits du joueur.
 *
 * Découpé du store pour le garder sous le seuil de 800 lignes du domaine. Comportement inchangé :
 * la tranche reçoit `set`/`get` et les mêmes accès au document actif.
 */

import { ui } from '../net/text'
import { wsClient } from '../net/wsClient'
import {
  FetchMenuStatesResponseSchema,
  parseStates,
  type LayerOverride,
  type MenuState,
} from '../model/states'
import type { EditorState, MenuDoc } from './editorStore'

export interface StatesSliceDeps {
  set: (partial: Partial<EditorState> | ((state: EditorState) => Partial<EditorState>)) => void
  get: () => EditorState
  activeDoc: () => MenuDoc | null
  setActiveDoc: (doc: MenuDoc) => void
}

export type StatesSlice = Pick<
  EditorState,
  'loadStates' | 'upsertState' | 'deleteState' | 'setLayerOverride' | 'setActiveState'
>

export function createStatesSlice({ set, get, activeDoc, setActiveDoc }: StatesSliceDeps): StatesSlice {
  return {
    loadStates: async (entryId: string) => {
      const doc = get().docs[entryId]
      if (!doc) return
      try {
        const raw = await wsClient.request('fetchMenuStates', { entryId })
        const parsed = FetchMenuStatesResponseSchema.parse(raw)
        if (!parsed.success) throw new Error(parsed.message ?? ui('fetchMenuStates a échoué', 'fetchMenuStates failed'))
        const states = parseStates(parsed.states)
        const current = get().docs[entryId]
        if (!current) return
        set((state) => ({
          docs: {
            ...state.docs,
            [entryId]: {
              ...current,
              states,
              baselineStates: states,
              statesStatus: 'loaded',
              hadServerStates: Object.keys(parsed.states).length > 0,
            },
          },
        }))
      } catch (error) {
        console.warn('[states] Failed to load menu states:', error)
        // `failed` et non `loaded` : l'éditeur reste utilisable, mais ne sait pas ce que le serveur
        // porte, donc aucune sauvegarde n'écrit `_gui_states` (les états du serveur seraient effacés).
        const current = get().docs[entryId]
        if (current && current.statesStatus !== 'loaded') {
          set((state) => ({
            docs: { ...state.docs, [entryId]: { ...current, statesStatus: 'failed' } },
          }))
        }
      }
    },

    upsertState: (menuState: MenuState) => {
      const doc = activeDoc()
      if (!doc) return
      setActiveDoc({
        ...doc,
        states: { ...doc.states, [menuState.id]: menuState },
        dirty: true,
      })
    },

    deleteState: (stateId: string) => {
      const doc = activeDoc()
      if (!doc) return
      const states = { ...doc.states }
      delete states[stateId]
      setActiveDoc({ ...doc, states, dirty: true })
      if (get().activeStateId === stateId) set({ activeStateId: null })
    },

    setLayerOverride: (stateId: string, layerId: string, override: LayerOverride | null) => {
      const doc = activeDoc()
      if (!doc) return
      const menuState = doc.states[stateId]
      if (!menuState) return
      const layerOverrides = { ...menuState.layerOverrides }
      if (override === null) delete layerOverrides[layerId]
      else layerOverrides[layerId] = override
      setActiveDoc({
        ...doc,
        states: { ...doc.states, [stateId]: { ...menuState, layerOverrides } },
        dirty: true,
      })
    },

    setActiveState: (stateId: string | null) => set({ activeStateId: stateId }),
  }
}
