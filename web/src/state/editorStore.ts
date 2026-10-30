import { create } from 'zustand'
import {
  buildRegistry,
  fetchAssetRegistry,
  AssetPayloadSchema,
  EMPTY_REGISTRY,
  type AssetRegistry,
} from '../assets/assetRegistry'
import { parseLayers, type GuiLayer } from '../model/layers'
import { attachableViews, releasedViewIds } from '../model/viewLayers'
import { VOCABULARY_RETRY_DELAYS_MS, type VocabularyStatus } from '../model/vocabularyStatus'
import {
  buildMenuData,
  cloneJsonRecord,
  cloneJsonValue,
  ownersOf,
  type StatesLoadStatus,
} from './entrySerialization'
import { buildSavePatch, compiledEntryOverride, editedSince, referencedViewports, viewTitleEdits, withViewTitles } from './savePatch'
import { storedTitle } from '../model/menuTitle'
import { fullRewriteBaselines, rebaseOnServer, withConcurrencyGuards } from './concurrentEdit'
import { applyPatch, topLevelField } from '../model/jsonPatch'
import { createPoolSlice } from './poolSlice'
import { createStatesSlice } from './statesSlice'
import { createLayerSlice } from './layerSlice'
import type { CompileResult } from '../compiler/titleCompiler'
import type { LayerOverride, MenuState, StatesMap } from '../model/states'
import {
  ensureEditorIds,
  parsePool,
  type PoolCase,
  type PoolElement,
  type PoolItem,
  type PoolValue,
} from '../model/pool'
import {
  BridgeResultSchema,
  EMPTY_VALIDATION,
  FetchEntrySchemasResponseSchema,
  FetchButtonTypesResponseSchema,
  FetchVanillaOverridesResponseSchema,
  FetchVocabularyResponseSchema,
  type Vocabulary,
  FetchMenuListResponseSchema,
  FetchMenuResponseSchema,
  MigrateResultSchema,
  type ButtonTypeContribution,
  type EntrySchema,
  type GuiMenuInfo,
  type MenuPage,
  type MigrateResult,
  type ValidationResult,
} from '../protocol/messages'
import { wsClient, type ConnectionStatus } from '../net/wsClient'
import { isPublicProfile } from '../net/health'
import { closeSession } from '../net/session'
import { newMenuId } from '../model/menuId'
import { describeError, failureOf, ui } from '../net/text'

export type EditorMode = 'edit' | 'nav'

export type MigrationReason = 'ghostSlots' | 'missingIds'

/**
 * An editable working copy of a menu — unified model: decorative layers
 * (`_visual_layers`) + the REAL runtime layout pool (`layoutPool`) + states.
 */
export interface MenuDoc {
  entryId: string
  pageId: string
  /** Complete source entry. Unknown extension fields survive every round-trip. */
  rawEntry: Record<string, unknown>
  baselineRawEntry: Record<string, unknown>
  layers: GuiLayer[]
  /** Server-side snapshot used by the JSON Patch diff. */
  baselineLayers: GuiLayer[]
  /** The real runtime layouts (source of truth for slots/behavior). */
  pool: PoolElement[]
  baselinePool: PoolElement[]
  /**
   * Slots hérités de la chaîne `baseMenuId`, résolus par le serveur. Ils ne sont pas éditables ici —
   * ils appartiennent au template — mais l'aperçu doit les montrer, sans quoi l'auteur croit son
   * menu vide alors que le runtime dessinera le châssis du template par-dessous.
   */
  inheritedPool: PoolElement[]
  /**
   * Entrée qui **porte** chaque layout hérité : id fonctionnel du layout → `entryId` du template.
   *
   * Sans cette provenance, un slot du châssis est visible mais inéditable et rien ne dit où aller le
   * modifier. Avec elle, l'éditeur peut ouvrir l'entrée qui le déclare.
   */
  inheritedOwners: Record<string, string>
  /**
   * Entrées de la chaîne `baseMenuId`, du plus proche au plus lointain. Elles portent les vues
   * qui résolvent les cadres `@view` du châssis hérité — un menu qui hérite de tout son chrome
   * n'a aucune vue à lui et resterait vide sans elles.
   */
  templates: Record<string, unknown>[]
  mainLayoutId: string | null
  baselineMainLayoutId: string | null
  /** Menu-level settings (persisted as top-level entry fields). */
  settings: MenuSettings
  baselineSettings: MenuSettings
  /** True while the entry is not yet on the unified model — see [migrationReason]. */
  needsMigration: boolean
  /** `ghostSlots` = ancien format ; `missingIds` = menu correct jamais ouvert dans l'éditeur. */
  migrationReason: MigrationReason | null
  /** Latest server-side validation result for this entry. */
  validation: ValidationResult
  states: StatesMap
  baselineStates: StatesMap
  statesStatus: StatesLoadStatus
  /** True when the server entry already had a _gui_states field. */
  hadServerStates: boolean
  dirty: boolean
  past: HistorySnapshot[]
  future: HistorySnapshot[]
}

/** Undo/redo snapshot — decorative layers AND the runtime pool move together. */
export interface HistorySnapshot {
  layers: GuiLayer[]
  pool: PoolElement[]
}

/** Editable top-level fields of the open_gui entry. */
export interface MenuSettings {
  guiType: string | null
  containerType: string | null
  /** InventorySize serialized value ("9".."54"). */
  size: string | null
  autoRefreshTicks: number | null
  baseMenuId: string | null
}


export interface EditorState {
  connection: ConnectionStatus
  /** Last resource-pack status reported by a connected Minecraft client. */
  resourcePackStatus: { player: string; status: string } | null
  pages: MenuPage[]
  /** Entrées qui ouvrent un menu sans en être un — indirection que le moteur suit. */
  menuAliases: Record<string, string>
  menusLoading: boolean
  menusError: string | null
  selectedMenu: { pageId: string; entryId: string } | null
  entrySchema: EntrySchema | null

  // Assets
  assets: AssetRegistry
  assetsLoaded: boolean

  // Editing
  mode: EditorMode
  docs: Record<string, MenuDoc>
  selectedLayerId: string | null
  brushAssetId: string | null
  saving: boolean
  saveError: string | null
  lastSavedAt: number | null
  /** Set only by a successful publish, so the UI never claims a save was published. */
  lastPublishedAt: number | null
  /** Bytes-ish metric of the last save: number of patch ops, or -1 for full update. */

  // States preview
  activeStateId: string | null

  /** Vue prévisualisée sur le canvas ; null = la vue par défaut du menu. */
  activeViewId: string | null

  // Canvas view options
  zoom: number
  showGrid: boolean

  // Migration (legacy ghost-slot format → unified model)
  migrationReport: MigrateResult | null

  /**
   * Live title compilation (continuous recompile of the decorative layers).
   * Recomputed debounced after each layer mutation by the canvas hook; the
   * canvas renders it and saveDoc persists it (title + font providers).
   */
  liveCompile: CompileResult | null
  /**
   * Compilation de chaque vue qui a ses propres calques (liveCompile ne porte que le titre du
   * menu). Le canevas affiche celle de la vue active, la sauvegarde en tire le titre des vues.
   */
  liveViewCompiles: Record<string, CompileResult>
  setLiveCompile: (result: CompileResult | null, views?: Record<string, CompileResult>) => void

  // Actions — data
  bootstrap: () => void
  /**
   * « Sign out » de cette page : ferme la session sur le serveur, passe à l'écran de connexion et oublie ce que la
   * session avait chargé (menus, documents, images). Une session expirée, elle, garde le travail à l'écran.
   */
  signOut: () => Promise<void>
  loadMenus: () => Promise<void>
  loadAssets: () => Promise<void>
  selectMenu: (pageId: string, entryId: string) => void
  loadDoc: (pageId: string, entryId: string) => Promise<void>
  loadEntrySchema: (type: string) => Promise<void>
  reloadDoc: () => Promise<void>
  migrateDoc: () => Promise<void>
  dismissMigrationReport: () => void
  clearSelection: () => void
  createMenu: (name: string, pageId: string, containerType: string) => Promise<string | null>

  // Actions — editing
  setMode: (mode: EditorMode) => void
  mutateLayers: (fn: (layers: GuiLayer[]) => GuiLayer[], options?: { history?: boolean }) => void
  commitHistory: (previous: Partial<HistorySnapshot>) => void
  undo: () => void
  redo: () => void

  // Actions — pool editing (unified model: real runtime slots/layouts)
  selectedPoolItemId: string | null
  selectedLayoutId: string | null
  selectPoolItem: (itemEditorId: string | null) => void
  selectLayout: (layoutEditorId: string | null) => void
  mutatePool: (fn: (pool: PoolElement[]) => PoolElement[], options?: { history?: boolean }) => void
  patchPoolItem: (itemEditorId: string, patch: Partial<PoolItem>, options?: { history?: boolean }) => void
  patchPoolLayout: (layoutEditorId: string, patch: Partial<PoolValue>, options?: { history?: boolean }) => void
  addPoolLayout: (caseName: PoolCase, id: string) => void
  /** Creates a `simple` inner layout + a `scrollable` wrapper already wired to it. */
  /** Assistants (R4.7) : rendent où la liste a été placée, ou null sans document. */
  createScrollableList: (baseId: string, rows: number) => string | null
  createPaginatedList: (baseId: string, rows: number) => string | null
  deletePoolLayout: (layoutEditorId: string) => void
  addPoolItem: (layoutEditorId: string, x: number, y: number) => void
  deletePoolItem: (itemEditorId: string) => void
  renamePoolLayout: (oldId: string, newId: string) => void
  setMainLayout: (layoutId: string | null) => void
  patchSettings: (partial: Partial<MenuSettings>) => void
  patchRawEntryField: (field: string, value: unknown | undefined) => void

  /** Preview state for paginated/scrollable layouts (keyed by FUNCTIONAL layout id). */
  poolPagePreview: Record<string, number>
  poolScrollPreview: Record<string, { x: number; y: number }>
  setPoolPagePreview: (layoutId: string, page: number) => void
  setPoolScrollPreview: (layoutId: string, x: number, y: number) => void

  /**
   * Ce que le dernier clic du mode navigation a fait, ou pourquoi il n'a rien fait.
   *
   * Un clic sans effet est indistinguable d'une panne de l'éditeur tant qu'il reste muet : cette
   * ligne est ce qui fait la différence entre « ce bouton est décoratif » et « l'aperçu est cassé ».
   */
  navigationNotice: string | null
  setNavigationNotice: (notice: string | null) => void

  /**
   * Écrans traversés en mode navigation, du plus ancien au plus récent, celui affiché exclu.
   *
   * Le moteur tient la même pile par session (`MenuSessionService.history`) : sans elle,
   * `gui:back` et `gui:home` n'ont pas de sens et un enchaînement d'ouvertures se perd.
   */
  navigationStack: { pageId: string; entryId: string }[]
  /**
   * Ouvre [entryId] dans l'aperçu en empilant l'écran courant. Ne fait rien si l'id est inconnu.
   *
   * [selectItemEditorId] sélectionne un slot une fois le document chargé — c'est ce qui permet
   * d'atterrir directement sur le slot du châssis qu'on venait éditer.
   */
  pushNavigationMenu: (entryId: string, selectItemEditorId?: string) => void
  /** Remonte de [depth] écrans ; au-delà de la pile, revient à l'écran d'entrée. */
  popNavigationMenu: (depth: number) => void

  /** Button-type contributions applicable to the selected menu (ButtonTypeRegistry). */
  buttonTypes: ButtonTypeContribution[]
  loadButtonTypes: (pageId: string, entryId: string) => Promise<void>
  /** Ensembles fermés du serveur ; `null` tant qu'ils ne sont pas chargés ou s'ils ont échoué. */
  vocabulary: Vocabulary | null
  /** Distingue l'attente du premier chargement d'un échec ou d'une liste vraiment vide (R4.3). */
  vocabularyStatus: VocabularyStatus
  loadVocabulary: () => Promise<void>

  /**
   * Textures vanilla redéfinies par le resource pack du serveur : clé embarquée → chemin du pack.
   *
   * Vide tant que rien n'est chargé, et vide aussi quand le serveur ne repeint rien — les deux cas
   * donnent le même rendu, celui des copies embarquées, donc ils n'ont pas à être distingués.
   */
  vanillaOverrides: Record<string, string>
  loadVanillaOverrides: () => Promise<void>

  /** Test player for live state evaluation in navigation mode (chantier F). */
  testFacts: Record<string, number>
  testPermissions: string[]
  setTestFact: (key: string, value: number | null) => void
  toggleTestPermission: (permission: string) => void
  patchLayer: (layerId: string, patch: Partial<GuiLayer>, options?: { history?: boolean }) => void
  addLayer: (layer: GuiLayer, parentId?: string | null) => void
  deleteLayer: (layerId: string) => void
  moveLayerTo: (layerId: string, parentId: string | null, index: number | null) => void
  saveDoc: () => Promise<void>
  publish: () => Promise<void>

  // Actions — states
  loadStates: (entryId: string) => Promise<void>
  upsertState: (state: MenuState) => void
  deleteState: (stateId: string) => void
  setLayerOverride: (stateId: string, layerId: string, override: LayerOverride | null) => void
  setActiveState: (stateId: string | null) => void
  setActiveView: (viewId: string | null) => void

  // Actions — view
  selectLayer: (layerId: string | null) => void
  setBrush: (assetId: string | null) => void
  setZoom: (zoom: number) => void
  toggleGrid: () => void
}

export const useEditorStore = create<EditorState>((set, get) => {
  const activeDoc = (): MenuDoc | null => {
    const selection = get().selectedMenu
    if (!selection) return null
    return get().docs[selection.entryId] ?? null
  }

  const setActiveDoc = (doc: MenuDoc) => {
    set((state) => ({ docs: { ...state.docs, [doc.entryId]: doc } }))
  }

  const findMenu = (pageId: string, entryId: string): GuiMenuInfo | null =>
    get()
      .pages.find((p) => p.pageId === pageId)
      ?.entries.find((e) => e.entryId === entryId) ?? null

  /**
   * Un autre client a changé des champs que cette sauvegarde touchait : rien n'a été écrit. La base
   * reprend l'entrée du serveur, la copie de travail garde les seules modifications locales, et la
   * bannière nomme les champs pour que l'auteur choisisse — réenregistrer ou recharger.
   */
  const resyncAfterConflict = async (doc: MenuDoc, conflicts: string[]) => {
    const conflicted = conflicts.map(topLevelField)
    const fields = conflicted.join(', ') || '?'
    try {
      const raw = await wsClient.request('fetchMenu', { pageId: doc.pageId, entryId: doc.entryId })
      const parsed = FetchMenuResponseSchema.parse(raw)
      if (!parsed.success || !parsed.entry) throw new Error(parsed.message ?? ui('fetchMenu a échoué', 'fetchMenu failed'))
      // Le document a pu changer pendant le `await` : on repart de sa version courante.
      const current = get().docs[doc.entryId] ?? doc
      setActiveDoc({
        ...current,
        ...rebaseOnServer(current.baselineRawEntry, current.rawEntry, parsed.entry),
        ...fullRewriteBaselines(conflicted),
        dirty: true,
      })
      set({
        saving: false,
        saveError: ui(
          `Entrée modifiée ailleurs (champs : ${fields}) — rien n'a été enregistré. Base resynchronisée : ` +
            `vos modifications restent à l'écran. « Enregistrer » les imposera sur ces champs, ` +
            `« Recharger » les abandonne pour la version du serveur.`,
          `This entry was changed elsewhere (fields: ${fields}); nothing was saved. The baseline was refreshed: ` +
            `your edits are still on screen. "Save" will overwrite those fields, ` +
            `"Reload" discards your edits for the server version.`,
        ),
      })
    } catch (error) {
      set({
        saving: false,
        saveError: ui(
          `Entrée modifiée ailleurs (champs : ${fields}) et resynchronisation impossible : ${
            error instanceof Error ? error.message : String(error)
          }. « Recharger » avant toute autre modification.`,
          `This entry was changed elsewhere (fields: ${fields}) and could not be refreshed: ${describeError(error)} ` +
            `Reload before editing further.`,
        ),
      })
    }
  }

  return {
    connection: 'disconnected',
    resourcePackStatus: null,
    pages: [],
    menuAliases: {},
    menusLoading: false,
    menusError: null,
    selectedMenu: null,
    entrySchema: null,

    assets: EMPTY_REGISTRY,
    assetsLoaded: false,

    mode: 'edit',
    docs: {},
    selectedLayerId: null,
    brushAssetId: null,
    saving: false,
    saveError: null,
    lastSavedAt: null,
    lastPublishedAt: null,

    activeStateId: null,
    activeViewId: null,

    migrationReport: null,

    liveCompile: null,
    liveViewCompiles: {},
    setLiveCompile: (result, views = {}) => set({ liveCompile: result, liveViewCompiles: views }),

    zoom: 3,
    showGrid: true,

    // ─── Data ────────────────────────────────────────────────────────────

    bootstrap: () => {
      wsClient.onStatusChange((status) => {
        set({ connection: status })
        if (status === 'connected') {
          void get().loadMenus()
          void get().loadAssets()
          void get().loadVocabulary()
          void get().loadVanillaOverrides()
        }
      })
      wsClient.on('guiAssetsUpdate', (data) => {
        const parsed = AssetPayloadSchema.safeParse(data)
        if (parsed.success) {
          set({ assets: buildRegistry(parsed.data), assetsLoaded: true })
        }
        // Also pushed after the pack plugin rebuilt its pack (`/iazip`): the vanilla textures it repaints may have changed.
        void get().loadVanillaOverrides()
      })
      wsClient.on('resourcePackStatus', (data) => {
        if (typeof data !== 'object' || data === null) return
        const event = data as { player?: unknown; status?: unknown }
        if (typeof event.player !== 'string' || typeof event.status !== 'string') return
        set({ resourcePackStatus: { player: event.player, status: event.status } })
      })
      wsClient.connect()
    },

    signOut: async () => {
      await closeSession()
      wsClient.sessionExpired()
      set({
        pages: [],
        menuAliases: {},
        menusError: null,
        selectedMenu: null,
        entrySchema: null,
        docs: {},
        selectedLayerId: null,
        selectedPoolItemId: null,
        selectedLayoutId: null,
        navigationStack: [],
        migrationReport: null,
        liveCompile: null,
        liveViewCompiles: {},
        saveError: null,
        assets: EMPTY_REGISTRY,
        assetsLoaded: false,
        vanillaOverrides: {},
      })
    },

    loadMenus: async () => {
      set({ menusLoading: true, menusError: null })
      try {
        const raw = await wsClient.request('fetchMenuList')
        const parsed = FetchMenuListResponseSchema.parse(raw)
        if (!parsed.success) throw new Error(parsed.message ?? 'Server reported a failure')
        set({ pages: parsed.data, menuAliases: parsed.aliases, menusLoading: false })
      } catch (error) {
        set({
          menusLoading: false,
          menusError: error instanceof Error ? error.message : String(error),
        })
      }
    },

    loadAssets: async () => {
      try {
        const registry = await fetchAssetRegistry()
        set({ assets: registry, assetsLoaded: true })
      } catch (error) {
        console.warn('[assets] Failed to load asset registry:', error)
      }
    },

    selectMenu: (pageId, entryId) => {
      set({
        selectedMenu: { pageId, entryId },
        entrySchema: null,
        selectedLayerId: null,
        selectedPoolItemId: null,
        selectedLayoutId: null,
        activeStateId: null,
    activeViewId: null,
        liveCompile: null,
        liveViewCompiles: {},
        poolPagePreview: {},
        poolScrollPreview: {},
        // Choisir un menu dans la liste ouvre une nouvelle racine : la pile de navigation d'un
        // parcours précédent n'a plus de sens. Les sauts en mode `nav` la reposent juste après.
        navigationStack: [],
        navigationNotice: null,
      })
      if (!get().docs[entryId]) void get().loadDoc(pageId, entryId)
    },

    /**
     * Loads the full entry via `fetchMenu` (raw layoutPool + validation +
     * migration flag). Falls back to the lighter menu-list payload when the
     * route fails, so the editor stays usable.
     */
    loadDoc: async (pageId, entryId) => {
      const buildDoc = (
        rawEntry: Record<string, unknown>,
        rawLayers: unknown[],
        rawPool: unknown,
        mainLayoutId: string | null,
        needsMigration: boolean,
        migrationReason: MigrationReason | null,
        validation: ValidationResult,
        settings: MenuSettings,
        inheritedPool: PoolElement[] = [],
        templates: Record<string, unknown>[] = [],
        inheritedOwners: Record<string, string> = {},
      ): MenuDoc => {
        const layers = parseLayers(rawLayers)
        // Opening writes nothing: the missing editorIds are given here, the baseline stays the staged pool, so the
        // first save writes them with the edit (and its `test` guards match the server).
        const baselinePool = parsePool(rawPool)
        const pool = ensureEditorIds(baselinePool)
        // Ids alone are not a migration to ask for: they are given above, without a click.
        const legacy = migrationReason === 'missingIds' ? null : migrationReason
        return {
          inheritedPool,
          inheritedOwners,
          templates,
          entryId,
          pageId,
          rawEntry: cloneJsonRecord(rawEntry),
          baselineRawEntry: cloneJsonRecord(rawEntry),
          layers,
          baselineLayers: layers,
          pool,
          baselinePool,
          mainLayoutId,
          baselineMainLayoutId: mainLayoutId,
          settings,
          baselineSettings: settings,
          needsMigration: needsMigration && migrationReason !== 'missingIds',
          migrationReason: legacy,
          validation,
          states: {},
          baselineStates: {},
          statesStatus: 'pending',
          hadServerStates: false,
          dirty: false,
          past: [],
          future: [],
        }
      }

      try {
        const raw = await wsClient.request('fetchMenu', { pageId, entryId })
        const parsed = FetchMenuResponseSchema.parse(raw)
        if (!parsed.success || !parsed.entry) throw new Error(parsed.message ?? ui('fetchMenu a échoué', 'fetchMenu failed'))
        const entry = parsed.entry
        const settingsOf = (source: Record<string, unknown>): MenuSettings => ({
          guiType: typeof source.guiType === 'string' ? source.guiType : null,
          containerType: typeof source.containerType === 'string' ? source.containerType : null,
          size:
            typeof source.size === 'string'
              ? source.size
              : typeof source.size === 'number'
                ? String(source.size)
                : null,
          autoRefreshTicks: typeof source.autoRefreshTicks === 'number' ? source.autoRefreshTicks : null,
          baseMenuId:
            typeof source.baseMenuId === 'string' && source.baseMenuId ? source.baseMenuId : null,
        })
        setActiveDoc(
          buildDoc(
            entry,
            Array.isArray(entry._visual_layers) ? entry._visual_layers : [],
            entry.layoutPool,
            typeof entry.mainLayoutId === 'string' ? entry.mainLayoutId : null,
            parsed.needsMigration,
            parsed.migrationReason ?? null,
            parsed.validation ?? EMPTY_VALIDATION,
            settingsOf(entry),
            // La chaîne de templates arrive du plus lointain au plus proche ; les slots du template
            // le plus proche l'emportent, comme au runtime.
            parsed.templates.flatMap((template) => parsePool(template.layoutPool)),
            parsed.templates as unknown as Record<string, unknown>[],
            ownersOf(parsed.templates),
          ),
        )
        void get().loadEntrySchema(typeof entry.type === 'string' ? entry.type : 'open_gui')
        void get().loadStates(entryId)
        void get().loadButtonTypes(pageId, entryId)
      } catch (error) {
        // Aucun repli sur la charge de liste : elle ne porte qu'un extrait de l'entrée, et il
        // deviendrait la baseline. La sauvegarde suivante effacerait tout champ Typewriter absent
        // de cet extrait. Un menu qu'on ne peut pas charger entièrement ne s'ouvre pas.
        set({
          saveError: ui(
            `Menu non chargé, édition refusée pour éviter une perte de champs : ${error instanceof Error ? error.message : String(error)}`,
            `Menu not loaded, editing refused to avoid losing fields: ${error instanceof Error ? error.message : String(error)}`,
          ),
        })
      }
    },

    loadEntrySchema: async (type) => {
      try {
        const raw = await wsClient.request('fetchEntrySchemas', { type })
        const parsed = FetchEntrySchemasResponseSchema.parse(raw)
        const blueprintId = type.substring(type.lastIndexOf(':') + 1)
        set({ entrySchema: parsed.success
          ? parsed.schemas.find((schema) => schema.id === blueprintId) ?? null
          : null })
      } catch (error) {
        console.warn('[schema] Failed to load entry schema:', error)
        set({ entrySchema: null })
      }
    },

    /**
     * Discards the local working copy and reloads the entry from the server —
     * the escape hatch when the entry was modified elsewhere (Typewriter panel)
     * and the local baseline diverged.
     */
    reloadDoc: async () => {
      const selection = get().selectedMenu
      if (!selection) return
      set((state) => {
        const docs = { ...state.docs }
        delete docs[selection.entryId]
        return { docs, saveError: null, liveCompile: null, liveViewCompiles: {} }
      })
      await get().loadMenus()
      await get().loadDoc(selection.pageId, selection.entryId)
    },

    /** Edits a menu-level setting (persisted at the next save). */
    patchSettings: (partial) => {
      const doc = activeDoc()
      if (!doc) return
      setActiveDoc({ ...doc, settings: { ...doc.settings, ...partial }, dirty: true })
    },

    /** Edits a top-level entry field without exposing the serialized JSON. */
    patchRawEntryField: (field, value) => {
      const doc = activeDoc()
      if (!doc || field === 'id' || field === 'type') return
      const rawEntry = cloneJsonRecord(doc.rawEntry)
      if (value === undefined) delete rawEntry[field]
      else rawEntry[field] = cloneJsonValue(value)
      setActiveDoc({ ...doc, rawEntry, dirty: true })
    },

    /**
     * Runs the server-side migration (backfills editorIds, removes matched
     * ghost slot layers) then reloads the doc and the menu list.
     */
    migrateDoc: async () => {
      const selection = get().selectedMenu
      if (!selection) return
      set({ saving: true, saveError: null })
      try {
        const raw = await wsClient.request('migrateMenu', {
          pageId: selection.pageId,
          entryId: selection.entryId,
        })
        const result = MigrateResultSchema.parse(raw)
        if (!result.success) throw new Error(result.message ?? result.error ?? ui('Échec de la migration', 'Migration failed'))
        set((state) => {
          const docs = { ...state.docs }
          delete docs[selection.entryId]
          return { docs, migrationReport: result, saving: false }
        })
        await get().loadMenus()
        await get().loadDoc(selection.pageId, selection.entryId)
      } catch (error) {
        set({
          saving: false,
          saveError: error instanceof Error ? error.message : String(error),
        })
      }
    },

    dismissMigrationReport: () => set({ migrationReport: null }),

    clearSelection: () =>
      set({
        selectedMenu: null,
        selectedLayerId: null,
        activeStateId: null,
        activeViewId: null,
        navigationNotice: null,
      }),

    createMenu: async (name, pageId, containerType) => {
      // The public host takes ids of [a-z0-9_]+ only, unique over every page: a UUID with dashes is refused.
      const entryId = isPublicProfile()
        ? newMenuId(name, new Set(get().pages.flatMap((page) => page.entries.map((entry) => entry.entryId))))
        : crypto.randomUUID()
      try {
        const raw = await wsClient.request('createMenu', {
          pageId,
          menuData: {
            id: entryId,
            name,
            type: 'open_gui',
            containerType,
            _visual_layers: [],
            layoutPool: [],
          },
        })
        const result = BridgeResultSchema.parse(raw)
        if (!result.success) throw failureOf(result, ui('Échec de la création', 'Creation failed'))
        const createdId = result.entryId ?? entryId
        await get().loadMenus()
        get().selectMenu(pageId, createdId)
        return createdId
      } catch (error) {
        set({ saveError: describeError(error) })
        return null
      }
    },

    // ─── Editing ─────────────────────────────────────────────────────────

    setMode: (mode) => set({ mode, selectedLayerId: mode === 'nav' ? null : get().selectedLayerId }),

    ...createLayerSlice({ set, get, activeDoc, setActiveDoc }),

    // ─── Pool editing ────────────────────────────────────────────────────
    ...createPoolSlice({ set, get, activeDoc, setActiveDoc }),

    poolPagePreview: {},
    poolScrollPreview: {},

    buttonTypes: [],
    vocabulary: null,
    vocabularyStatus: 'idle',

    testFacts: {},
    testPermissions: [],

    setTestFact: (key, value) =>
      set((state) => {
        const facts = { ...state.testFacts }
        if (value === null || key.trim() === '') delete facts[key]
        else facts[key] = value
        return { testFacts: facts }
      }),

    toggleTestPermission: (permission) =>
      set((state) => ({
        testPermissions: state.testPermissions.includes(permission)
          ? state.testPermissions.filter((existing) => existing !== permission)
          : [...state.testPermissions, permission],
      })),

    loadButtonTypes: async (pageId, entryId) => {
      try {
        const raw = await wsClient.request('fetchButtonTypes', { pageId, entryId })
        const parsed = FetchButtonTypesResponseSchema.parse(raw)
        // Ignore stale responses after switching menus.
        if (get().selectedMenu?.entryId === entryId) {
          set({ buttonTypes: parsed.success ? parsed.contributions : [] })
        }
      } catch (error) {
        console.warn('[buttonTypes] Failed to load contributions:', error)
        if (get().selectedMenu?.entryId === entryId) set({ buttonTypes: [] })
      }
    },

    /**
     * Charge une fois par session les ensembles fermés du serveur, avec des relances espacées
     * (`VOCABULARY_RETRY_DELAYS_MS`) : juste après un redémarrage, le serveur peut ne pas avoir fini de les
     * préparer. Un échec final laisse `vocabulary` à `null` : les champs concernés se désactivent en le disant,
     * plutôt que de redevenir du texte. Une session fermée interrompt les relances (`idle`) : la reconnexion
     * relance le chargement.
     */
    loadVocabulary: async () => {
      // Une reconnexion pendant le premier chargement ne relance pas une seconde requête.
      if (get().vocabulary || get().vocabularyStatus === 'loading') return
      set({ vocabularyStatus: 'loading' })
      for (let attempt = 0; attempt <= VOCABULARY_RETRY_DELAYS_MS.length; attempt++) {
        if (attempt > 0) await new Promise((resolve) => setTimeout(resolve, VOCABULARY_RETRY_DELAYS_MS[attempt - 1]))
        if (get().connection !== 'connected') {
          set({ vocabularyStatus: 'idle' })
          return
        }
        try {
          const raw = await wsClient.request('fetchVocabulary', {})
          const parsed = FetchVocabularyResponseSchema.parse(raw)
          if (parsed.success) {
            set({ vocabulary: parsed, vocabularyStatus: 'ready' })
            return
          }
        } catch (error) {
          console.warn('[vocabulary] Server lists unavailable:', error)
        }
      }
      set({ vocabulary: null, vocabularyStatus: 'failed' })
    },

    vanillaOverrides: {},

    loadVanillaOverrides: async () => {
      try {
        const raw = await wsClient.request('fetchVanillaOverrides', {})
        const parsed = FetchVanillaOverridesResponseSchema.parse(raw)
        set({ vanillaOverrides: parsed.success ? parsed.overrides : {} })
      } catch (error) {
        console.warn('[textures] Resource pack overrides unavailable:', error)
        set({ vanillaOverrides: {} })
      }
    },

    setPoolPagePreview: (layoutId, page) =>
      set((state) => ({
        poolPagePreview: { ...state.poolPagePreview, [layoutId]: Math.max(0, page) },
      })),

    setPoolScrollPreview: (layoutId, x, y) =>
      set((state) => ({
        poolScrollPreview: {
          ...state.poolScrollPreview,
          [layoutId]: { x: Math.max(0, x), y: Math.max(0, y) },
        },
      })),

    navigationNotice: null,
    setNavigationNotice: (notice) => set({ navigationNotice: notice }),

    navigationStack: [],

    pushNavigationMenu: (entryId, selectItemEditorId) => {
      const current = get().selectedMenu
      const target = get().pages.flatMap((page) => page.entries).find((entry) => entry.entryId === entryId)
      if (!target) return
      const stack = current ? [...get().navigationStack, current] : get().navigationStack
      get().selectMenu(target.pageId, target.entryId)
      set({ navigationStack: stack })
      // `selectMenu` vide la sélection et peut déclencher un chargement : reposer le slot après,
      // sinon la sélection porte sur un document qui n'est pas encore là.
      if (selectItemEditorId) {
        void (async () => {
          if (!get().docs[target.entryId]) await get().loadDoc(target.pageId, target.entryId)
          if (get().selectedMenu?.entryId === target.entryId) get().selectPoolItem(selectItemEditorId)
        })()
      }
    },

    popNavigationMenu: (depth) => {
      const stack = get().navigationStack
      if (stack.length === 0) return
      const index = Math.max(0, stack.length - Math.max(1, depth))
      const target = stack[index]
      get().selectMenu(target.pageId, target.entryId)
      set({ navigationStack: stack.slice(0, index) })
    },


    /**
     * Delta save: diffs layers and states against the server baseline and
     * sends a JSON Patch guarded by one `test` per touched field. When another
     * client changed one of those fields, nothing is written: the baseline is
     * resynced on the server entry and the banner names the fields (R3.7).
     */
    saveDoc: async () => {
      const doc = activeDoc()
      if (!doc) return
      const menu = findMenu(doc.pageId, doc.entryId)
      if (!menu) {
        set({ saveError: ui('Menu introuvable dans la liste chargée', 'Menu not found in the loaded list') })
        return
      }

      // Sans le registre d'assets, chaque image compile en « introuvable » : le titre enregistré serait
      // amputé, voire vidé avec son reçu. Le titre reste alors tel que le serveur le détient.
      const compile = get().assetsLoaded ? get().liveCompile : null
      // Titre que le serveur détient : celui de la liste date du chargement et ignore les sauvegardes
      // de la session — un dernier calque supprimé laissait alors le titre compilé en place (BD-04).
      // Les titres de vue suivent la même règle que le titre du menu, plus celle des vues qui ont perdu
      // tous leurs calques : leur titre n'a plus de source.
      const viewTitles = viewTitleEdits(
        get().assetsLoaded ? get().liveViewCompiles : {},
        releasedViewIds(
          doc.baselineLayers,
          doc.layers,
          new Set(attachableViews(doc.rawEntry).map((view) => view.id)),
        ),
        doc.rawEntry,
      )
      const ops = buildSavePatch(doc, compile, storedTitle(doc.baselineRawEntry), viewTitles)
      if (ops.length === 0) {
        setActiveDoc({ ...doc, dirty: false })
        return
      }

      // `doc` est l'instantané envoyé. L'aller-retour peut durer des secondes : ce qui est édité
      // pendant ce temps vit dans le document courant, qu'une réponse ne doit jamais écraser.
      const latest = (): MenuDoc => get().docs[doc.entryId] ?? doc

      /** Server rejected on validation: surface the issues, no fallback (it would fail identically). */
      const rejectOnValidation = (result: { validation?: ValidationResult; message?: string }): boolean => {
        if (!result.validation || result.validation.errors.length === 0) return false
        setActiveDoc({ ...latest(), validation: result.validation })
        set({
          saving: false,
          saveError: ui(result.message ?? 'Validation échouée', 'The menu has validation errors. Fix them and try again.'),
        })
        return true
      }

      set({ saving: true, saveError: null })
      try {
        // Pas de repli sur `updateMenu` : le patch ne touche que ce qui a changé, l'écriture
        // complète écraserait les modifications qu'un autre client éditeur vient de publier.
        // Un patch refusé — validation comprise — remonte tel quel.
        const raw = await wsClient.request('patchMenu', {
          pageId: doc.pageId,
          entryId: doc.entryId,
          patch: withConcurrencyGuards(doc.baselineRawEntry, ops),
        })
        const result = BridgeResultSchema.parse(raw)
        if (!result.success) {
          if (rejectOnValidation(result)) return
          if (result.error === 'conflict') {
            await resyncAfterConflict(doc, result.conflicts ?? [])
            return
          }
          throw failureOf(result, ui('Patch refusé', 'Patch refused'))
        }
        const current = latest()
        setActiveDoc({
          ...current,
          rawEntry: withViewTitles(
            { ...buildMenuData(menu, current), ...compiledEntryOverride(current, referencedViewports(doc, compile, viewTitles)) },
            viewTitles,
          ),
          // Les bases sont l'instantané envoyé ; le contenu reste le document courant.
          // Ce que le serveur a écrit, exactement : les `test` de la sauvegarde suivante en partent.
          baselineRawEntry: applyPatch(doc.baselineRawEntry, ops),
          baselineLayers: doc.layers,
          baselinePool: doc.pool,
          baselineMainLayoutId: doc.mainLayoutId,
          baselineSettings: doc.settings,
          // Le patch n'a écrit `_gui_states` que si les états étaient chargés à l'envoi. Sinon ils
          // ont pu arriver pendant l'aller-retour : leur base est celle du chargement, pas l'instantané.
          ...(doc.statesStatus === 'loaded' && {
            baselineStates: doc.states,
            hadServerStates: doc.hadServerStates || Object.keys(doc.states).length > 0,
          }),
          validation: EMPTY_VALIDATION,
          dirty: editedSince(doc, current),
        })
        set({ saving: false, lastSavedAt: Date.now() })
      } catch (error) {
        set({
          saving: false,
          saveError: describeError(error),
        })
      }
    },

    /**
     * Pushes the Typewriter staging into production.
     *
     * Publishing is irreversible from the editor, so it refuses to run on a
     * document that is unsaved or invalid: unsaved edits would publish a stale
     * staging (silently discarding what is on screen), and a menu with
     * validation errors would go live broken.
     */
    publish: async () => {
      if (activeDoc()?.dirty) {
        // Save first — saveDoc runs the server-side validation and reports
        // through saveError, so a rejected save also blocks the publish.
        await get().saveDoc()
        if (get().saveError) return
      }

      const errors = activeDoc()?.validation.errors ?? []
      if (errors.length > 0) {
        set({
          saving: false,
          saveError: ui(
            `Publication annulée : ${errors.length} erreur(s) de validation à corriger d'abord.`,
            `Publish cancelled: fix the ${errors.length} validation error(s) first.`,
          ),
        })
        return
      }

      set({ saving: true, saveError: null })
      try {
        const raw = await wsClient.request('publish')
        const result = BridgeResultSchema.parse(raw)
        if (!result.success) throw failureOf(result, ui('Échec de la publication', 'Publish failed'))
        // The public host reloads right after this answer: its socket closes, the client reconnects on its own.
        if (result.reloading) wsClient.expectReload()
        set({ saving: false, lastPublishedAt: Date.now() })
      } catch (error) {
        set({
          saving: false,
          saveError: describeError(error),
        })
      }
    },

    // ─── States ──────────────────────────────────────────────────────────

    ...createStatesSlice({ set, get, activeDoc, setActiveDoc }),

    setActiveView: (viewId) => set({ activeViewId: viewId }),

    // ─── View ────────────────────────────────────────────────────────────

    selectLayer: (layerId) =>
      set({ selectedLayerId: layerId || null, selectedPoolItemId: null }),
    setBrush: (assetId) => set({ brushAssetId: assetId }),
    setZoom: (zoom) => set({ zoom: Math.min(6, Math.max(1, Math.round(zoom))) }),
    toggleGrid: () => set((state) => ({ showGrid: !state.showGrid })),
  }
})

/** The active editable doc (layers shown on the canvas). */
export function useActiveDoc() {
  return useEditorStore((s) => (s.selectedMenu ? s.docs[s.selectedMenu.entryId] ?? null : null))
}

/** Convenience selector: the currently selected menu entry, if any. */
export function findSelectedMenu(
  pages: MenuPage[],
  selection: { pageId: string; entryId: string } | null,
): GuiMenuInfo | null {
  if (!selection) return null
  const page = pages.find((p) => p.pageId === selection.pageId)
  return page?.entries.find((e) => e.entryId === selection.entryId) ?? null
}
