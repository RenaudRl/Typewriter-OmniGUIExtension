/**
 * Actions d'édition du `layoutPool` — les layouts et les slots réels du menu.
 *
 * Découpé du store pour que celui-ci reste sous le seuil de 800 lignes du domaine. Le comportement
 * est inchangé : la tranche reçoit `set`/`get` du store et les mêmes accès au document actif, donc
 * l'API vue par les composants ne bouge pas.
 */

import {
  addItemToLayout,
  layoutIdTaken,
  newLayout,
  newPoolItem,
  removeItem,
  removeLayout,
  renameLayoutId,
  updateItem,
  updateLayout,
} from '../model/poolOps'
import { mountLayout, paginatedList, scrollableList } from '../model/listWizards'
import { ui } from '../net/text'
import { normalizeRepeatedButtonType, type PoolCase, type PoolElement, type PoolItem, type PoolValue } from '../model/pool'
import type { EditorState, MenuDoc } from './editorStore'

/** Profondeur d'historique conservée par document — au-delà, les états les plus anciens tombent. */
export const HISTORY_LIMIT = 100

export interface PoolSliceDeps {
  set: (partial: Partial<EditorState>) => void
  get: () => EditorState
  activeDoc: () => MenuDoc | null
  setActiveDoc: (doc: MenuDoc) => void
}

/** Champs et actions que cette tranche apporte au store. */
export type PoolSlice = Pick<
  EditorState,
  | 'selectedPoolItemId'
  | 'selectedLayoutId'
  | 'selectPoolItem'
  | 'selectLayout'
  | 'mutatePool'
  | 'patchPoolItem'
  | 'patchPoolLayout'
  | 'addPoolLayout'
  | 'createScrollableList'
  | 'createPaginatedList'
  | 'deletePoolLayout'
  | 'addPoolItem'
  | 'deletePoolItem'
  | 'renamePoolLayout'
  | 'setMainLayout'
>

const takenIds = (doc: MenuDoc): Set<string> =>
  new Set(doc.pool.map((element) => element.value.id).filter((id): id is string => !!id))

export function createPoolSlice({ set, get, activeDoc, setActiveDoc }: PoolSliceDeps): PoolSlice {
  /** Ajoute [elements] en une étape d'historique, rattache [id] à l'écran, et dit où il est. */
  const addAndMount = (doc: MenuDoc, elements: PoolElement[], id: string): string => {
    const mounted = mountLayout([...doc.pool, ...elements], doc.mainLayoutId, id)
    setActiveDoc({
      ...doc,
      pool: mounted.pool,
      mainLayoutId: mounted.mainLayoutId,
      dirty: true,
      past: [...doc.past.slice(-HISTORY_LIMIT), { layers: doc.layers, pool: doc.pool }],
      future: [],
    })
    if (mounted.mounted === 'main') return ui(`« ${id} » créé et devenu le layout principal.`, `"${id}" created and made the main layout.`)
    if (mounted.mounted === 'composite') {
      return ui(
        `« ${id} » créé et ajouté au layout principal « ${doc.mainLayoutId} ».`,
        `"${id}" created and added to the main layout "${doc.mainLayoutId}".`,
      )
    }
    return ui(
      `« ${id} » créé mais pas encore à l'écran : le layout principal « ${doc.mainLayoutId} » n'est pas un composite — l'y placer (cadre ou composite).`,
      `"${id}" created but not on screen yet: the main layout "${doc.mainLayoutId}" is not a composite — place it there (frame or composite).`,
    )
  }

  return {
    selectedPoolItemId: null,
    selectedLayoutId: null,

    selectPoolItem: (itemEditorId: string | null) =>
      set({ selectedPoolItemId: itemEditorId, selectedLayerId: null }),

    selectLayout: (layoutEditorId: string | null) =>
      set({ selectedLayoutId: layoutEditorId, selectedPoolItemId: null, selectedLayerId: null }),

    mutatePool: (fn: (pool: PoolElement[]) => PoolElement[], options: { history?: boolean } = {}) => {
      const doc = activeDoc()
      if (!doc) return
      const next = fn(doc.pool)
      if (next === doc.pool) return
      const withHistory = options.history !== false
      setActiveDoc({
        ...doc,
        pool: next,
        dirty: true,
        past: withHistory
          ? [...doc.past.slice(-HISTORY_LIMIT), { layers: doc.layers, pool: doc.pool }]
          : doc.past,
        future: withHistory ? [] : doc.future,
      })
    },

    patchPoolItem: (itemEditorId: string, patch: Partial<PoolItem>, options?: { history?: boolean }) => {
      get().mutatePool(
        (pool) => updateItem(pool, itemEditorId, (item) => normalizeRepeatedButtonType({ ...item, ...patch })),
        options,
      )
    },

    patchPoolLayout: (layoutEditorId: string, patch: Partial<PoolValue>, options?: { history?: boolean }) => {
      get().mutatePool(
        (pool) => updateLayout(pool, layoutEditorId, (value) => ({ ...value, ...patch })),
        options,
      )
    },

    addPoolLayout: (caseName: PoolCase, id: string) => {
      const doc = activeDoc()
      if (!doc || !id.trim()) return
      // Le panneau désactive déjà le bouton ; l'action ne s'en remet pas à lui.
      if (layoutIdTaken(doc.pool, id)) {
        set({
          saveError: ui(`Impossible de créer le layout : l'identifiant « ${id} » existe déjà.`, `Cannot create the layout: the id "${id}" already exists.`),
        })
        return
      }
      const layout = newLayout(caseName, id.trim())
      get().mutatePool((pool) => [...pool, layout])
      set({ selectedLayoutId: layout.value.editorId ?? null, selectedPoolItemId: null })
    },

    /**
     * Creates a working scrolling list in one step (R4.7): cells and wrapper wired, navigation
     * arrow placed, list mounted on screen when unambiguous. By hand this is five operations, and
     * the wizard used to stop after three — a list with no arrow and nowhere on screen.
     */
    createScrollableList: (baseId: string, rows: number) => {
      const doc = activeDoc()
      if (!doc) return null
      const { inner, wrapper } = scrollableList(takenIds(doc), baseId, rows)
      const notice = addAndMount(doc, [inner, wrapper], wrapper.value.id ?? '')
      set({ selectedLayoutId: inner.value.editorId ?? null, selectedPoolItemId: null })
      return notice
    },

    /** Same for a paginated list: cells, previous / next buttons, mounted when unambiguous. */
    createPaginatedList: (baseId: string, rows: number) => {
      const doc = activeDoc()
      if (!doc) return null
      const list = paginatedList(takenIds(doc), baseId, rows)
      const notice = addAndMount(doc, [list], list.value.id ?? '')
      set({ selectedLayoutId: list.value.editorId ?? null, selectedPoolItemId: null })
      return notice
    },

    deletePoolLayout: (layoutEditorId: string) => {
      get().mutatePool((pool) => removeLayout(pool, layoutEditorId))
      if (get().selectedLayoutId === layoutEditorId) set({ selectedLayoutId: null })
    },

    addPoolItem: (layoutEditorId: string, x: number, y: number) => {
      const item = newPoolItem(x, y)
      get().mutatePool((pool) => addItemToLayout(pool, layoutEditorId, item))
      set({ selectedPoolItemId: item.editorId ?? null, selectedLayerId: null })
    },

    deletePoolItem: (itemEditorId: string) => {
      get().mutatePool((pool) => removeItem(pool, itemEditorId))
      if (get().selectedPoolItemId === itemEditorId) set({ selectedPoolItemId: null })
    },

    /** Renames a layout's functional id and follows every reference, mainLayoutId included. */
    renamePoolLayout: (oldId: string, newId: string) => {
      const doc = activeDoc()
      if (!doc || !newId || oldId === newId) return
      if (layoutIdTaken(doc.pool, newId, oldId)) {
        set({
          saveError: ui(
            `Impossible de renommer le layout : l'identifiant « ${newId} » existe déjà.`,
            `Cannot rename the layout: the id "${newId}" already exists.`,
          ),
        })
        return
      }
      get().mutatePool((pool) => renameLayoutId(pool, oldId, newId))
      const updated = activeDoc()
      if (updated && updated.mainLayoutId === oldId) {
        setActiveDoc({ ...updated, mainLayoutId: newId, dirty: true })
      }
    },

    setMainLayout: (layoutId: string | null) => {
      const doc = activeDoc()
      if (!doc) return
      setActiveDoc({ ...doc, mainLayoutId: layoutId, dirty: true })
    },
  }
}
